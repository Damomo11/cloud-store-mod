package dev.cloudflight.building;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

/** Sole client-thread writer. Native printer mixins guard external EMT and observe receipts, not this planner. */
final class BuildPlacementExecutor {
    private final GhastBuilder run;
    private final Minecraft mc=Minecraft.getInstance();
    private BlockPos breaking;
    private int miningSince,switchedTick=-1;
    private enum MiningTool { READY, WAIT_SYNC, NO_SAFE_SLOT }
    private static final String LOW_DURABILITY="背包内工具耐久不足，已暂停拆除以防损坏工具";
    boolean dispatching;
    private BlockHitResult dispatchHit;
    private boolean packetSent;

    BuildPlacementExecutor(GhastBuilder run){this.run=run;}
    boolean mining(){return breaking!=null;}
    void stopMining(){if(breaking!=null){breaking=null;if(mc.gameMode!=null)mc.gameMode.stopDestroyBlock();}}

    private boolean inventoryReady(){
        var player=mc.player;
        return !GhastBuilder.mergingInventory() && player.containerMenu==player.inventoryMenu && player.containerMenu.getCarried().isEmpty();
    }
    private int candidateSlot(Item item){
        if(!inventoryReady())return -1;
        var player=mc.player;var inv=player.getInventory();
        if(matches(player.getMainHandItem(),item))return inv.getSelectedSlot();
        if(switchedTick==run.ticks)return -1;
        for(int slot=0;slot<36;slot++)if(matches(inv.getItem(slot),item))return slot;
        return -1;
    }
    boolean selectSlot(Item item){
        int slot=candidateSlot(item);if(slot<0)return false;
        var player=mc.player;
        if(slot!=player.getInventory().getSelectedSlot())switchSlot(slot);
        return matches(player.getMainHandItem(),item);
    }
    private static int targetHotbar(Inventory inv){
        int selected=inv.getSelectedSlot();
        if(!inv.getItem(selected).isDamageableItem())return selected;
        for(int slot=0;slot<9;slot++)if(inv.getItem(slot).isEmpty())return slot;
        for(int slot=0;slot<9;slot++)if(!inv.getItem(slot).isDamageableItem())return slot;
        return selected;
    }
    private void switchSlot(int slot){
        var player=mc.player;var inv=player.getInventory();
        switchedTick=run.ticks;
        int target=slot<9?slot:targetHotbar(inv);
        inv.setSelectedSlot(target);
        if(slot>=9)mc.gameMode.handleContainerInput(player.inventoryMenu.containerId,slot,target,ContainerInput.SWAP,player);
    }
    private MiningTool prepareMiningTool(BlockState actual){
        var player=mc.player;int selected=player.getInventory().getSelectedSlot();
        boolean available=inventoryReady();int best=available?BuildToolSelector.bestSlot(player,actual):-1;
        if(best==selected && switchedTick!=run.ticks && BuildToolSelector.isSafeTool(player.getMainHandItem()))return MiningTool.READY;
        if(breaking!=null){
            if(run.cells.intentTick.remove(breaking,miningSince))run.cells.pendingEvidence.remove(breaking);
            stopMining();
        }
        if(!available)return MiningTool.WAIT_SYNC;
        if(best<0)return MiningTool.NO_SAFE_SLOT;
        if(switchedTick!=run.ticks && best!=selected)switchSlot(best);
        return MiningTool.WAIT_SYNC;
    }
    private static boolean matches(ItemStack stack,Item item){return item==Items.AIR?stack.isEmpty():stack.is(item)
        && (stack.isDamageableItem() || ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()));}

    void tick(){
        if(!mc.isSameThread())throw new IllegalStateException("施工交互必须在客户端主线程执行");
        if(!GhastBuilder.active() || !run.printer.enabled || !GhastBuilder.permits()){stopMining();return;}
        var player=mc.player;var eye=player.getEyePosition();double reach=player.blockInteractionRange()-.15;
        if(breaking!=null){
            var actual=mc.level.hasChunkAt(breaking)?mc.level.getBlockState(breaking):null;
            var protection=actual==null?null:GhastMiningGuard.protectionAt(mc.level,breaking,actual);
            if(protection!=null){
                var wanted=run.cells.current.get(breaking);
                if(wanted!=null && !run.plan.matchesAt(breaking,wanted,actual))run.deferUnchanged(breaking,protection);
            }else if(actual!=null && GhastMiningGuard.safe(breaking)){
                var hit=GhastPlacement.visibleHit(mc.level,player,eye,breaking,null,reach);
                if(hit!=null){
                    if(run.ticks-miningSince<400){
                        var pos=breaking;
                        switch(prepareMiningTool(actual)){
                            case NO_SAFE_SLOT -> run.deferUnchanged(pos,LOW_DURABILITY);
                            case READY -> mc.gameMode.continueDestroyBlock(pos,hit.getDirection());
                            case WAIT_SYNC -> {}
                        }
                        return;
                    }
                    run.deferUnchanged(breaking,"受控挖掘未收到方块更新");
                }
            }
            stopMining();
        }
        var candidates=run.nearby(eye,null,reach).filter(entry->eye.distanceToSqr(Vec3.atCenterOf(entry.getKey()))<reach*reach)
            .sorted(Comparator.comparing(entry->!player.getMainHandItem().is(entry.getValue().getBlock().asItem()))).toList();
        int sent=0;
        for(var entry:candidates){
            var pos=entry.getKey();var wanted=entry.getValue();
            if(!run.cells.current.containsKey(pos) || !mc.level.hasChunkAt(pos) || !run.onPass(pos) || run.freshIntent(pos) || GhastPlacement.secondary(wanted))continue;
            var actual=mc.level.getBlockState(pos);
            if(run.plan.matchesAt(pos,wanted,actual))continue;
            var manual=run.plan.manualPlacementReason(pos,wanted,actual);
            if(manual!=null){run.deferUnchanged(pos,manual);continue;}
            if(run.cells.learnSilentProtocol(pos,wanted,actual,run.ticks,run.mapArt()?3:1)){
                if(run.cells.shouldRejectAirProtocol()){run.motion.rejectAirProtocol(pos,wanted);return;}
                run.faultEvent(BuildFaultLevel.LOCAL_RECOVER,"printer_protocol_silent_cell",Map.of("position",pos.toShortString(),"wanted",wanted.toString(),"attempts",BuildCellLedger.MAX_SILENT_V3));
            }
            var kind=GhastBlockInteraction.difference(wanted,actual);
            if(kind==GhastBlockInteraction.Kind.MATCH)continue;
            if(kind==GhastBlockInteraction.Kind.CONTEXT){run.deferUnchanged(pos,"需要外部环境或生成条件");continue;}
            if(!run.placeable(pos,wanted))continue;
            if(run.cells.placeAttempts.getOrDefault(pos,0)>=8){run.deferUnchanged(pos,"连续8次交互未取得进展");continue;}
            boolean adjust=kind==GhastBlockInteraction.Kind.USE || kind==GhastBlockInteraction.Kind.FLUID;
            if(adjust){
                if(!GhastBuilder.stationaryPrinting() || run.mount().getDeltaMovement().lengthSqr()>.0004)continue;
                var item=GhastBuildTools.adjustmentItem(wanted,actual);
                if(item==Items.FIRE_CHARGE && run.stock.toolHeld(Items.FLINT_AND_STEEL))item=Items.FLINT_AND_STEEL;
                if(item==null){run.deferUnchanged(pos,"没有安全的状态交互");continue;}
                int slot=candidateSlot(item);if(slot<0)continue;
                if(kind==GhastBlockInteraction.Kind.FLUID){
                    var click=GhastWaterlogging.click(player,eye,pos,actual,item);
                    if(click==null){run.deferUnchanged(pos,"水桶未瞄准可交互表面");continue;}
                    if(!selectSlot(item))continue;
                    useAimed(pos,actual,click,item,true);
                }else{
                    var hit=item instanceof BlockItem block && item==actual.getBlock().asItem()
                        ?stackHit(eye,pos,wanted,actual,block,player.getInventory().getItem(slot),reach):GhastPlacement.visibleHit(mc.level,player,eye,pos,null,reach);
                    if(hit==null || !selectSlot(item))continue;
                    use(pos,actual,hit,item,false,false);
                }
                return;
            }
            if(!GhastBuilder.contains(pos))continue;
            if(!actual.canBeReplaced()){
                if(!GhastMiningGuard.safe(pos))continue;
                var hit=GhastPlacement.visibleHit(mc.level,player,eye,pos,null,reach);if(hit==null)continue;
                if(actual.getDestroySpeed(mc.level,pos)<0){run.deferUnchanged(pos,"错误方块不可破坏");continue;}
                switch(prepareMiningTool(actual)){
                    case NO_SAFE_SLOT -> {run.deferUnchanged(pos,LOW_DURABILITY);continue;}
                    case WAIT_SYNC -> {return;}
                    case READY -> {}
                }
                if(mc.gameMode.startDestroyBlock(pos,hit.getDirection())){run.cells.recordIntent(pos,run.ticks,null,false);breaking=pos;miningSince=run.ticks;}
                return;
            }
            var stack=run.stock.requiredItem(pos,wanted);if(stack.isEmpty())continue;
            var item=stack.getItem();if(GhastBuilder.waitingForMaterialSwitch(actual,new Item[]{item}))continue;
            int slot=candidateSlot(item);if(slot<0)continue;
            if(run.mapArt() && !run.mapSession.canAttempt(pos,wanted,actual))continue;
            if(run.usesAirProtocol(pos,wanted)){
                var hit=BuildProtocol.hit(pos,wanted);
                if(!selectSlot(item) || !use(pos,null,hit,item,true,false))continue;
            }else if(item instanceof BlockItem block){
                var click=GhastNativePlacement.click(player,eye,pos,wanted,block,player.getInventory().getItem(slot));
                if(click==null){
                    boolean interactive=GhastPlacement.onlyInteractiveSupports(player,pos);
                    String reason=interactive?"仅有会触发交互的支撑面，不发送右键":"当前工位没有可见且能生成目标状态的支撑面与朝向";
                    run.recordLocal("native_click_unavailable",Map.of("target",pos.toShortString(),"wanted",wanted.toString(),"eye",eye.toString(),"reason",reason));
                    if(interactive)run.deferUnchanged(pos,reason);
                    continue;
                }
                if(!selectSlot(item) || !useAimed(pos,null,click,item,false))continue;
            }else continue;
            if(run.mapArt())run.mapSession.attempted(pos);
            run.lastMaterialTarget=pos;run.lastPrintMaterial=item;
            if(++sent==4)return;
        }
    }
    BlockHitResult stackHit(Vec3 eye,BlockPos pos,BlockState wanted,BlockState actual,BlockItem item,ItemStack stack,double reach){
        var player=mc.player;
        for(var face:Direction.values()){
            var hit=GhastPlacement.placementHit(mc.level,player,eye,pos,face,reach,candidate->{
                var context=item.updatePlacementContext(new net.minecraft.world.item.context.BlockPlaceContext(player,InteractionHand.MAIN_HAND,stack,candidate));
                if(context==null || !pos.equals(context.getClickedPos()) || !context.canPlace())return null;
                var next=((dev.cloudflight.mixin.NativePrinterBlockItemAccessor)item).flightConsole$placementState(context);
                return next!=null && GhastBlockInteraction.advanced(wanted,actual,next)?candidate:null;
            });
            if(hit!=null)return hit;
        }
        return null;
    }
    private void look(float yaw,float pitch){
        var player=mc.player;player.setYRot(yaw);player.setXRot(pitch);
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw,pitch,player.onGround(),player.horizontalCollision));
    }
    private boolean useAimed(BlockPos pos,BlockState before,GhastNativePlacement.Click click,Item item,boolean bucket){
        var player=mc.player;float yaw=player.getYRot(),pitch=player.getXRot();
        try{look(click.yaw(),click.pitch());return use(pos,before,click.hit(),item,false,bucket);}finally{look(yaw,pitch);}
    }
    void sentUse(BlockHitResult hit){if(dispatching && hit==dispatchHit)packetSent=true;}
    private boolean use(BlockPos pos,BlockState before,BlockHitResult hit,Item item,boolean protocol,boolean bucket){
        int slot=mc.player.getInventory().getSelectedSlot();
        dispatchHit=bucket?null:hit;packetSent=false;dispatching=true;
        try{
            if(bucket)mc.gameMode.useItem(mc.player,InteractionHand.MAIN_HAND);
            else mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,hit);
        }finally{dispatching=false;dispatchHit=null;}
        if(!packetSent)return false;
        int attempt=run.cells.recordIntent(pos,run.ticks,before,protocol);
        if(run.mapSession.sampleIntent(attempt)){
            var point=hit.getLocation();
            run.recordLocal("place_intent",Map.of("target",pos.toShortString(),"clicked",hit.getBlockPos().toShortString(),"face",hit.getDirection().name(),
                "hit",List.of(point.x,point.y,point.z),"inside",hit.isInside(),"nativePlacement",!protocol,"slot",slot,
                "item",net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString(),"attempt",attempt,"tick",run.ticks));
        }
        return true;
    }
}
