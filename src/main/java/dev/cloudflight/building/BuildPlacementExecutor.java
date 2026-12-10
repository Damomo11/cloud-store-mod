package dev.cloudflight.building;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

/** Sole client-thread writer. Native printer mixins guard external EMT and observe receipts, not this planner. */
final class BuildPlacementExecutor {
    private final GhastBuilder run;
    private final Minecraft mc=Minecraft.getInstance();
    private BlockPos breaking;
    private int miningSince;
    boolean dispatching;

    BuildPlacementExecutor(GhastBuilder run){this.run=run;}
    boolean mining(){return breaking!=null;}
    void stopMining(){if(breaking!=null){breaking=null;if(mc.gameMode!=null)mc.gameMode.stopDestroyBlock();}}

    static boolean selectSlot(Minecraft mc,Item item){
        if(GhastBuilder.mergingInventory())return false;
        var player=mc.player;var inv=player.getInventory();
        if(player.containerMenu!=player.inventoryMenu || !player.containerMenu.getCarried().isEmpty())return false;
        if(matches(player.getMainHandItem(),item))return true;
        for(int slot=0;slot<36;slot++)if(matches(inv.getItem(slot),item)){
            if(slot<9)inv.setSelectedSlot(slot);
            else mc.gameMode.handleContainerInput(player.inventoryMenu.containerId,slot,inv.getSelectedSlot(),ContainerInput.SWAP,player);
            return matches(player.getMainHandItem(),item);
        }
        return false;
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
                    if(run.ticks-miningSince<400){mc.gameMode.continueDestroyBlock(breaking,hit.getDirection());return;}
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
            if(run.cells.learnSilentProtocol(pos,wanted,actual,run.ticks,run.mapArt()?3:1)){
                if(run.cells.shouldRejectAirProtocol()){run.motion.rejectAirProtocol(pos,wanted);return;}
                run.faultEvent(BuildFaultLevel.LOCAL_RECOVER,"printer_protocol_silent_cell",Map.of("position",pos.toShortString(),"wanted",wanted.toString(),"attempts",BuildCellLedger.MAX_SILENT_V3));
            }
            var kind=GhastBlockInteraction.difference(wanted,actual);
            if(kind==GhastBlockInteraction.Kind.MATCH)continue;
            var manual=run.plan.manualPlacementReason(pos,wanted,actual);
            if(manual!=null){run.deferUnchanged(pos,manual);continue;}
            if(kind==GhastBlockInteraction.Kind.CONTEXT){run.deferUnchanged(pos,"需要外部环境或生成条件");continue;}
            if(!run.placeable(pos,wanted))continue;
            if(run.cells.placeAttempts.getOrDefault(pos,0)>=8){run.deferUnchanged(pos,"连续8次交互未取得进展");continue;}
            boolean adjust=kind==GhastBlockInteraction.Kind.USE || kind==GhastBlockInteraction.Kind.FLUID;
            if(adjust){
                if(!GhastBuilder.stationaryPrinting() || run.mount().getDeltaMovement().lengthSqr()>.0004)continue;
                var item=GhastBuildTools.adjustmentItem(wanted,actual);
                if(item==Items.FIRE_CHARGE && run.stock.toolHeld(Items.FLINT_AND_STEEL))item=Items.FLINT_AND_STEEL;
                if(item==null){run.deferUnchanged(pos,"没有安全的状态交互");continue;}
                if(!selectSlot(mc,item))continue;
                if(kind==GhastBlockInteraction.Kind.FLUID){
                    var result=GhastWaterlogging.use(mc,pos,actual,item);
                    if(result==GhastWaterlogging.Result.SENT)intent(pos,actual);
                    else if(result==GhastWaterlogging.Result.BLOCKED)run.deferUnchanged(pos,"水桶未瞄准可交互表面");
                }else{
                    var hit=item instanceof BlockItem block && item==actual.getBlock().asItem()
                        ?stackHit(pos,wanted,actual,block,reach):GhastPlacement.visibleHit(mc.level,player,eye,pos,null,reach);
                    if(hit==null)continue;
                    use(pos,actual,hit);
                }
                return;
            }
            if(!GhastBuilder.contains(pos))continue;
            if(!actual.canBeReplaced()){
                if(!GhastMiningGuard.safe(pos))continue;
                var hit=GhastPlacement.visibleHit(mc.level,player,eye,pos,null,reach);if(hit==null)continue;
                if(actual.getDestroySpeed(mc.level,pos)<0){run.deferUnchanged(pos,"错误方块不可破坏");continue;}
                intent(pos,null);if(mc.gameMode.startDestroyBlock(pos,hit.getDirection())){breaking=pos;miningSince=run.ticks;}
                return;
            }
            var stack=run.stock.requiredItem(pos,wanted);if(stack.isEmpty())continue;
            var item=stack.getItem();if(GhastBuilder.waitingForMaterialSwitch(actual,new Item[]{item}) || !selectSlot(mc,item))continue;
            if(run.mapArt() && !run.mapSession.allowAttempt(pos,wanted,actual))continue;
            if(run.motion.continuous && !GhastBuilder.nativePlacement(pos,wanted) && GhastBuilder.mapSupport(pos)==null){
                use(pos,null,new BlockHitResult(BuildProtocol.encode(pos,wanted),Direction.UP,pos,false),true);
            }else if(item instanceof BlockItem block){
                var click=GhastNativePlacement.click(player,pos,wanted,block);
                if(click==null){
                    if(GhastPlacement.onlyInteractiveSupports(player,pos))run.deferUnchanged(pos,"仅有会触发交互的支撑面，不发送右键");
                    continue;
                }
                float yaw=player.getYRot(),pitch=player.getXRot();
                try{look(click.yaw(),click.pitch());use(pos,null,click.hit());}finally{look(yaw,pitch);}
            }else continue;
            run.lastMaterialTarget=pos;run.lastPrintMaterial=item;
            if(++sent==4)return;
        }
    }
    private BlockHitResult stackHit(BlockPos pos,BlockState wanted,BlockState actual,BlockItem item,double reach){
        var player=mc.player;
        for(var face:Direction.values()){
            var hit=GhastPlacement.placementHit(mc.level,player,player.getEyePosition(),pos,face,reach,candidate->{
                var context=item.updatePlacementContext(new net.minecraft.world.item.context.BlockPlaceContext(player,InteractionHand.MAIN_HAND,player.getMainHandItem(),candidate));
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
    private void intent(BlockPos pos,BlockState before){run.cells.recordIntent(pos,run.ticks,before,false);}
    private void use(BlockPos pos,BlockState before,BlockHitResult hit){
        use(pos,before,hit,false);
    }
    private void use(BlockPos pos,BlockState before,BlockHitResult hit,boolean protocol){
        run.cells.recordIntent(pos,run.ticks,before,protocol);dispatching=true;
        try{mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,hit);}finally{dispatching=false;}
    }
}
