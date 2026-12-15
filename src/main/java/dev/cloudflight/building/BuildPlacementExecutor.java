package dev.cloudflight.building;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

/** Native executor, or the in-place interaction companion when EMT owns placement and mining. */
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
    boolean canUseEmptyHand(){return candidateSlot(Items.AIR)>=0;}
    private Item switchTool(){
        // Standard switches accept a normal right click. Never substitute a placeable or a usable item.
        for(int slot=0;slot<36;slot++){
            var stack=mc.player.getInventory().getItem(slot);
            if(stack.is(Items.STICK) || stack.is(net.minecraft.tags.ItemTags.PICKAXES) && BuildToolSelector.isSafeTool(stack))
                return stack.getItem();
        }
        return Items.AIR;
    }
    boolean canAdjustMoving(BlockState wanted,BlockState actual){
        // Leave a full-inventory trapdoor to the original parked guide if no safe hand exists.
        return GhastBuildTools.cruiseAdjustment(wanted,actual) && (!(wanted.getBlock() instanceof TrapDoorBlock)
            || GhastInventory.emptySlots()>0 || switchTool()!=Items.AIR);
    }
    boolean reserveSwitchSlot(){
        if(GhastInventory.emptySlots()>1 || switchTool()!=Items.AIR)return false;
        for(var entry:run.cells.current.entrySet()){
            if(!canAdjustMoving(entry.getValue(),mc.level.getBlockState(entry.getKey())))continue;
            if(GhastInventory.emptySlots()==0)throw noSwitchHand();
            return true;
        }
        return false;
    }
    private IllegalStateException noSwitchHand(){
        return new IllegalStateException("调整方块状态需要空手，背包已满且没有木棍或可用镐。请腾出一格后继续");
    }
    boolean ownsAdjustment(BlockState wanted,BlockState actual){
        if(run.mapArt())return false;
        if(canAdjustMoving(wanted,actual))return true;
        var item=GhastBuildTools.adjustmentItem(wanted,actual);
        var block=wanted.getBlock();
        return item!=null && (item==Items.WATER_BUCKET || item==Items.BUCKET || item==Items.AIR && canUseEmptyHand()
            || block instanceof CampfireBlock || block instanceof FenceGateBlock || block instanceof AbstractCauldronBlock
            || block instanceof LeafLitterBlock || block instanceof CandleCakeBlock || GhastBlockInteraction.multiface(wanted));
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
        && (stack.isDamageableItem()?BuildToolSelector.isSafeTool(stack):ItemStack.isSameItemSameComponents(stack,item.getDefaultInstance()));}

    void tick(){tick(false);}
    void tickEmtCompanion(){tick(true);}
    private void skipped(BlockPos pos,String reason){if(run.debug!=null)run.debug.skipped(pos,reason);}
    private void tick(boolean companion){
        if(!mc.isSameThread())throw new IllegalStateException("施工交互必须在客户端主线程执行");
        if(!GhastBuilder.active() || !run.printer.enabled || !GhastBuilder.permits()){if(!companion)stopMining();return;}
        var player=mc.player;var eye=player.getEyePosition();double reach=player.blockInteractionRange()-.15;
        if(!companion && breaking!=null){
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
        boolean parked=GhastBuilder.stationaryPrinting() && run.mount().getDeltaMovement().lengthSqr()<=.0004;
        var candidates=run.nearby(eye,null,reach).filter(entry->eye.distanceToSqr(Vec3.atCenterOf(entry.getKey()))<reach*reach
                && mc.level.hasChunkAt(entry.getKey()) && run.onPass(entry.getKey()) && !run.freshIntent(entry.getKey()))
            .sorted(Comparator.comparingInt(entry->GhastBuildTools.cruiseAdjustment(entry.getValue(),mc.level.getBlockState(entry.getKey()))?0:
                player.getMainHandItem().is(entry.getValue().getBlock().asItem())?1:2)).toList();
        if(run.debug!=null)run.debug.candidates(candidates.size());
        int sent=0;
        for(var entry:candidates){
            var pos=entry.getKey();var wanted=entry.getValue();
            if(!run.cells.current.containsKey(pos) || GhastPlacement.secondary(wanted)){skipped(pos,"not_primary");continue;}
            var actual=mc.level.getBlockState(pos);
            if(run.plan.matchesAt(pos,wanted,actual)){skipped(pos,"matched");continue;}
            var manual=run.plan.manualPlacementReason(pos,wanted,actual);
            if(manual!=null){if(!companion)run.deferUnchanged(pos,manual);continue;}
            if(run.cells.learnSilentProtocol(pos,wanted,actual,run.ticks)){
                if(run.cells.shouldRejectAirProtocol()){run.motion.rejectAirProtocol(pos,wanted);return;}
                run.faultEvent(BuildFaultLevel.LOCAL_RECOVER,"printer_protocol_silent_cell",Map.of("position",pos.toShortString(),"wanted",wanted.toString(),"attempts",BuildCellLedger.MAX_SILENT_V3));
            }
            var kind=GhastBlockInteraction.difference(wanted,actual);
            // A neighbouring block can itself become a safe alternative face once it is placed.
            if(actual.canBeReplaced() && GhastPlacement.interactiveLanternSupport(player,pos,wanted)
                    && run.placeable(pos,wanted) && !run.canClickFrom(pos,wanted,eye)){
                run.deferPlacement(pos,"灯笼支撑面会触发交互，当前没有安全侧面，留待补放");continue;
            }
            if(companion && !ownsAdjustment(wanted,actual)){skipped(pos,"handled_by_printer");continue;}
            if(kind==GhastBlockInteraction.Kind.MATCH)continue;
            if(kind==GhastBlockInteraction.Kind.CONTEXT){run.deferUnchanged(pos,"需要外部环境或生成条件");continue;}
            if(!run.placeable(pos,wanted)){skipped(pos,"not_placeable");continue;}
            if(run.cells.placeAttempts.getOrDefault(pos,0)>=8){run.deferUnchanged(pos,"连续8次交互未取得进展");continue;}
            boolean adjust=kind==GhastBlockInteraction.Kind.USE || kind==GhastBlockInteraction.Kind.FLUID;
            if(adjust){
                boolean movingClick=!run.mapArt() && canAdjustMoving(wanted,actual);
                if(!parked && !movingClick){skipped(pos,"needs_stop");continue;}
                if(!parked && wanted.getBlock() instanceof TrapDoorBlock){
                    var mount=run.mount();
                    if(!run.motion.placementClears(pos,wanted,mount.position())
                            || !run.motion.placementClears(pos,wanted,mount.position().add(mount.getDeltaMovement()))){
                        skipped(pos,"trapdoor_clearance");continue;
                    }
                }
                var item=run.stock.interactionItem(wanted,actual);
                if(item==null){run.deferUnchanged(pos,"没有安全的状态交互");continue;}
                if(item==Items.AIR && !canUseEmptyHand() && movingClick){
                    if(!inventoryReady() || switchedTick==run.ticks || mc.player.isSecondaryUseActive())continue;
                    item=switchTool();if(item==Items.AIR)throw noSwitchHand();
                }
                int slot=candidateSlot(item);if(slot<0){skipped(pos,"no_adjustment_slot");continue;}
                if(kind==GhastBlockInteraction.Kind.FLUID){
                    var click=GhastWaterlogging.click(player,eye,pos,actual,item);
                    if(click==null){run.deferUnchanged(pos,"水桶未瞄准可交互表面");continue;}
                    if(!selectSlot(item))continue;
                    useAimed(pos,actual,click,item,true);
                }else if(GhastBlockInteraction.multiface(wanted) && item instanceof BlockItem faceItem){
                    var click=GhastNativePlacement.click(player,eye,pos,wanted,faceItem,player.getInventory().getItem(slot));
                    if(click==null || !selectSlot(item))continue;
                    useAimed(pos,actual,click,item,false);
                }else{
                    var hit=item instanceof BlockItem block && item==actual.getBlock().asItem()
                        ?stackHit(eye,pos,wanted,actual,block,player.getInventory().getItem(slot),reach):adjustmentHit(eye,pos,wanted,actual,reach);
                    if(hit==null || !selectSlot(item))continue;
                    if(actual.getBlock() instanceof FenceGateBlock && !actual.getValue(FenceGateBlock.OPEN))
                        useAimed(pos,actual,new GhastNativePlacement.Click(hit,wanted.getValue(FenceGateBlock.FACING).toYRot(),player.getXRot()),item,false);
                    else use(pos,actual,hit,item,false,false);
                }
                return;
            }
            if(!GhastBuilder.contains(pos)){skipped(pos,"outside_batch");continue;}
            if(!actual.canBeReplaced()){
                if(!GhastMiningGuard.safe(pos)){skipped(pos,"protected");continue;}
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
            var stack=run.stock.requiredItem(pos,wanted);if(stack.isEmpty()){skipped(pos,"missing_item");continue;}
            var item=stack.getItem();if(GhastBuilder.waitingForMaterialSwitch(actual,new Item[]{item})){skipped(pos,"material_switch");continue;}
            int slot=candidateSlot(item);if(slot<0){skipped(pos,"no_slot");continue;}
            if(run.mapArt() && !run.mapSession.canAttempt(pos,wanted,actual))continue;
            if(run.usesAirProtocol(pos,wanted)){
                var hit=BuildProtocol.hit(pos,wanted);
                if(!selectSlot(item) || !use(pos,null,hit,item,true,false))continue;
            }else if(item instanceof BlockItem block){
                var click=GhastNativePlacement.click(player,eye,pos,wanted,block,player.getInventory().getItem(slot));
                if(click==null){
                    skipped(pos,"no_click");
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
    BlockHitResult adjustmentHit(Vec3 eye,BlockPos pos,BlockState wanted,BlockState actual,double reach){
        // Hitting the cake instead of its candle would eat a slice. Shovels on older versions cannot douse from below.
        boolean candle=actual.is(wanted.getBlock()) && actual.getBlock() instanceof CandleCakeBlock;
        boolean shovel=actual.is(wanted.getBlock()) && actual.getBlock() instanceof CampfireBlock && !wanted.getValue(CampfireBlock.LIT);
        var hit=GhastPlacement.visibleHit(mc.level,mc.player,eye,pos,null,reach);
        if(hit!=null && (!candle || hit.getLocation().y>pos.getY()+.5) && (!shovel || hit.getDirection()!=Direction.DOWN))return hit;
        if(candle || shovel || GhastBuildTools.cruiseAdjustment(wanted,actual))for(var face:Direction.values()){
            if(shovel && face==Direction.DOWN)continue;
            var edge=GhastPlacement.placementHit(mc.level,mc.player,eye,pos,face,reach,
                candidate->!candle || candidate.getLocation().y>pos.getY()+.5?candidate:null);
            if(edge!=null)return edge;
        }
        return null;
    }
    BlockHitResult stackHit(Vec3 eye,BlockPos pos,BlockState wanted,BlockState actual,BlockItem item,ItemStack stack,double reach){
        var player=mc.player;
        for(var face:Direction.values()){
            var hit=GhastPlacement.placementHit(mc.level,player,eye,pos,face,reach,candidate->{
                var context=item.updatePlacementContext(new net.minecraft.world.item.context.BlockPlaceContext(player,InteractionHand.MAIN_HAND,stack,candidate));
                if(context==null || !pos.equals(context.getClickedPos()) || !context.canPlace())return null;
                var next=((dev.cloudflight.mixin.NativePrinterBlockItemAccessor)item).flightConsole$placementState(context);
                return next!=null && GhastBlockInteraction.difference(wanted,next)!=GhastBlockInteraction.Kind.REBUILD
                    && GhastBlockInteraction.advanced(wanted,actual,next)?candidate:null;
            });
            if(hit!=null)return hit;
        }
        return null;
    }
    private boolean useAimed(BlockPos pos,BlockState before,GhastNativePlacement.Click click,Item item,boolean bucket){
        return GhastNativePlacement.useAimed(mc.player,click.yaw(),click.pitch(),()->use(pos,before,click.hit(),item,false,bucket));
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
        run.recordClick(pos,before,protocol,item,hit,slot);
        return true;
    }
}
