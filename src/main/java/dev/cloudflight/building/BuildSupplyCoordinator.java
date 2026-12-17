package dev.cloudflight.building;

import static dev.cloudflight.building.BuildFaultLevel.*;
import static dev.cloudflight.building.GhastBuilder.MC;

import dev.cloudflight.FlightClient;
import fi.dy.masa.litematica.materials.MaterialCache;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class BuildSupplyCoordinator {
    interface Worksite {
        LayerWorkRoute sweep();
        LayerWorkRoute planSweep(boolean rebuild);
        int nextStopIndex();
        int activeLegIndex();
        BlockPos approachTarget();
        boolean stationaryPlacement(BlockPos pos);
        void discardApproach();
    }
    private final Worksite site;
    private final GhastBuilder session;
    BuildSupplyCoordinator(GhastBuilder session,Worksite site){this.session=session;this.site=site;}
    int refillLeg=-1;

    int supplyPlanRetries;
    final GhastInventory inventory=new GhastInventory();
    BuildReturns returns;
    private boolean closing;
    private final Set<Item> blockedAtAnchor=new HashSet<>();
    void resetClosing(){closing=false;}
    Map<Item,Long> returnPlan(boolean finish){
        if(returns==null||!returns.enabled())return Map.of();
        returns.observe(GhastInventory.counts(false),BuildTime.now());
        if(returns.mergeable().isEmpty())return Map.of();
        var future=finish?Set.<Item>of():session.plan.remainingMaterials(session.layer);
        if(!finish)for(var e:session.cells.deferred.entries())if(!session.cells.deferred.failed(e.pos())){
            var layer=session.cells.targets.get(e.pos().getY());
            if(layer!=null&&layer.get(e.pos())!=null)future.add(layer.get(e.pos()).getBlock().asItem());
        }
        return returns.surplus(future,finish?Map.of():session.supplyWindow,finish);
    }
    boolean tryMerge(){
        if(GhastInventory.autoMergeEnabled())return inventory.mergeOneStack();
        return returns!=null&&returns.enabled()&&!returns.mergeable().isEmpty()&&inventory.mergeOneStack(returns.mergeable());
    }
    boolean returnBeforeFinish(){
        if(closing||returns==null||session.reconciling||supply!=null&&supply.pending())return false;
        var outgoing=returnPlan(true);if(outgoing.isEmpty())return false;
        closing=true;supply=GhastSupply.deposit(returns,outgoing);back("supply");return true;
    }
    boolean freeSpace(){
        if(returns==null||session.reconciling||closing||supply!=null&&supply.pending())return false;
        var outgoing=returnPlan(false);
        // At capacity keep the active route, not every material that appears anywhere above it.
        if(outgoing.isEmpty() && returns.enabled() && !session.mapArt()){
            var keep=new HashSet<>(remainingDemand(GhastInventory.counts(false)).keySet());
            keep.addAll(layerDemand(session.cells.nextBatch).keySet());
            outgoing=returns.surplus(keep,session.supplyWindow,false);
        }
        if(outgoing.isEmpty())return false;
        supply=GhastSupply.deposit(returns,outgoing);
        if(!session.phase().equals("supply"))back("supply");
        return true;
    }
    GhastSupply supply;
    int supplyBatches;
    long supplyStarted;
    Map<String,Object> supplyCycle=Map.of();
    int shortageReviewSince=-1;
    Vec3 supplyPosition;
    int supplyLayer;
    boolean routeRefill;
    boolean layerMaterialsChecked;
    private GhastWorkMaterials.Requirement workAt(BlockPos pos,BlockState wanted) {
        var actual=MC.level.getBlockState(pos);var work=session.cells.workMaterials.get(pos);
        if(actual.canBeReplaced() && !actual.is(wanted.getBlock()))return null;
        return work!=null && work.current(actual)?work:null;
    }
    boolean toolHeld(Item item) {
        for(int slot=0;slot<36;slot++){
            var stack=MC.player.getInventory().getItem(slot);
            if(stack.is(item) && BuildToolSelector.isSafeTool(stack))return true;
        }
        return false;
    }
    private Item shovel(){
        for(int slot=0;slot<36;slot++){
            var stack=MC.player.getInventory().getItem(slot);
            if(stack.is(net.minecraft.tags.ItemTags.SHOVELS) && BuildToolSelector.isSafeTool(stack))return stack.getItem();
        }
        return Items.IRON_SHOVEL;
    }
    Item interactionItem(BlockState wanted,BlockState actual){
        var item=GhastBuildTools.adjustmentItem(wanted,actual);
        if(item==Items.FIRE_CHARGE && toolHeld(Items.FLINT_AND_STEEL))return Items.FLINT_AND_STEEL;
        return item==Items.IRON_SHOVEL?shovel():item;
    }
    boolean repairFunded(BlockPos p,BlockState wanted){
        var have=GhastInventory.counts(false);var use=useAt(p,wanted,have);
        if(use.isEmpty())return true;
        var reserved=remainingDemand(have);
        for(var e:use.entrySet()){
            long n=reserved.getOrDefault(e.getKey(),0L);
            if(!session.cells.current.containsKey(p))n=e.getKey().getDefaultInstance().isDamageableItem()?Math.max(n,e.getValue()):n+e.getValue();
            if(n>have.getOrDefault(e.getKey(),0L))return false;
        }
        return true;
    }
    void checkBatchStock(Map<Item,Long> have){
        session.cells.missingSince.keySet().removeIf(pos->!session.cells.current.containsKey(pos) || inspectWork(Map.entry(pos,session.cells.current.get(pos)),have)!=GhastBuilder.Work.NEEDS_MATERIAL);
        Map<Item,Long> reserved=null;
        for(var p:List.copyOf(session.cells.batchShortages)){
            var state=session.cells.nextBatch.get(p);
            if(state==null){session.cells.batchShortages.remove(p);continue;}
            if(inspectWork(Map.entry(p,state),have)!=GhastBuilder.Work.READY)continue;
            var cost=useAt(p,state,have);
            if(reserved==null)reserved=remainingDemand(have);
            boolean funded=true;
            for(var e:cost.entrySet()){
                long held=reserved.getOrDefault(e.getKey(),0L);
                long need=e.getKey().getDefaultInstance().isDamageableItem()?Math.max(held,e.getValue()):held+e.getValue();
                if(need>have.getOrDefault(e.getKey(),0L)){funded=false;break;}
            }
            if(!funded)continue;
            for(var e:cost.entrySet())reserved.merge(e.getKey(),e.getValue(),e.getKey().getDefaultInstance().isDamageableItem()?Math::max:Long::sum);
            session.cells.reopenCell(p,state,true);
            if(site.sweep()!=null && site.sweep().owner(p)<site.nextStopIndex()){session.cells.missed.add(p);session.cells.localTried.remove(p);}
            session.printer.refreshProjection(p);
        }
    }
    void deferMissingStock(BlockPos p){
        if(!session.cells.replacements.contains(p) && session.ticks-session.cells.missingSince.computeIfAbsent(p,k->session.ticks)<16)return;
        queueShortage(p);
    }
    void queueShortage(BlockPos p){
        var wanted=session.cells.current.get(p);
        var outcome=session.cells.queueShortage(p);if(outcome==BuildCellLedger.Shortage.ABSENT)return;
        if(outcome==BuildCellLedger.Shortage.EXHAUSTED){session.deferUnchanged(p,"单格补料已重试 "+BuildCellLedger.MAX_SHORTAGE_RETRIES+" 次仍未确认");return;}
        session.printer.refreshProjection(p);
        session.recordLocal(session.cells.replacements.contains(p)?"replacement_next_batch":"shortage_next_batch",Map.of("layer",session.layer,"position",p.toShortString(),"wanted",wanted.toString()));
    }
    void back(String next) {
        if(next.equals("preflight") && supply==null)supply=GhastSupply.direct(allDemand(),true);
        if(next.equals("supply") && !session.phase().equals("paused") && !session.reconciling) {
            blockedAtAnchor.clear();supplyPosition=null;supplyLayer=session.layer;
            session.supplyWindow=Map.of();supplyBatches=0;supplyStarted=BuildTime.now();supplyCycle=Map.of();
        }
        session.printer.pause();session.flight.release();session.transition("back","下鞍并在乐魂背顶站稳");
    }
    void checkSupplyPosition() {
        if(supplyPosition==null)throw new IllegalStateException("缺少背顶站稳后的补货工位记录");
        var position=session.mount().position();
        if(session.layer==supplyLayer && position.distanceToSqr(supplyPosition)<=.04)return;
        session.faultEvent(LOCAL_RECOVER,"supply_anchor_drifted",Map.of("from",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"to",List.of(position.x,position.y,position.z),
            "fromLayer",supplyLayer,"layer",session.layer,"pendingOrder",supply!=null && supply.pending()));
        supplyPosition=position;supplyLayer=session.layer;
        site.discardApproach();
    }
    Map<Item,Long> allDemand() {
        if(session.mapArt())return session.mapSession.demand();
        if(session.plan.zoned() && session.zonePolicy.materialByLayers())
            return session.plan.materialSlice(session.zonePolicy.materialZoneCount(),session.startLayer,session.zoning(),true).demand();
        if(session.plan.zoned())return session.plan.previewDemand();
        var blocks=new LinkedHashMap<BlockPos,BlockState>();
        session.cells.targets.values().forEach(row->row.forEach((p,state)->{if(!session.cells.deferred.failed(p))blocks.put(p,state);}));
        return layerDemand(blocks);
    }
    Map<Item,Long> currentWindow=Map.of();
    Map<Item,Long> windowDemand(){
        if(session.mapArt())return currentWindow=session.mapSession.windowDemand();
        var have=GhastInventory.counts(false);
        if(!session.hasSelectedBatch())return selectBatch(have,false);
        return currentWindow=remainingDemand(have);
    }
    Map<Item,Long> useAt(BlockPos pos,BlockState wanted,Map<Item,Long> have){
        if(session.freshIntent(pos) || session.plan.matchesAt(pos,wanted,MC.level.getBlockState(pos)))return Map.of();
        var primary=new LinkedHashMap<Item,Long>();var auxiliary=new LinkedHashMap<Item,Long>();
        accumulate(pos,wanted,have,primary,auxiliary);
        auxiliary.forEach((item,n)->primary.merge(item,n,Math::max));
        return primary;
    }
    Map<Item,Long> remainingDemand(Map<Item,Long> have){
        var result=new LinkedHashMap<Item,Long>();
        session.cells.current.forEach((p,state)->useAt(p,state,have).forEach((item,n)->result.merge(item,n,
            item.getDefaultInstance().isDamageableItem()?Math::max:Long::sum)));
        return result;
    }
    /** Cut only between actions. All three consumers use these same physical positions. */
    Map<Item,Long> selectBatch(Map<Item,Long> have,boolean received){
        var work=site.planSweep(false);
        var cellsInOrder=new ArrayList<BlockPos>(session.cells.current.size());
        for(var leg:work.batches)for(var p:leg)if(session.cells.current.containsKey(p))cellsInOrder.add(p);
        var priority=new HashSet<BlockPos>();
        if(!received && !session.hasSelectedBatch()){
            for(var p:session.cells.materialShortages)if(session.cells.current.containsKey(p))priority.add(p);
            for(var p:session.cells.replacements)if(session.cells.current.containsKey(p) && MC.level.hasChunkAt(p) && MC.level.getBlockState(p).isAir())priority.add(p);
        }
        // Reserve shortages and mined cellsInOrder on the next load, then fill it with the next ordinary
        // route prefix. Keep the physical order within both groups.
        if(!priority.isEmpty())cellsInOrder.sort(Comparator.comparing(p->!priority.contains(p)));
        var uses=cellsInOrder.stream().map(p->useAt(p,session.cells.current.get(p),have)).toList();
        int slots=received || session.executor.reserveSwitchSlot()?0:GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
        ToIntFunction<Item> mergeRoom=received?i->0:GhastInventory::mergeRoom;
        ToIntFunction<Item> size=i->i.getDefaultInstance().getMaxStackSize();
        Predicate<Item> reusable=i->i.getDefaultInstance().isDamageableItem();
        int first=0;
        var batch=LayerSupplyRoute.prefix(uses,first,have,slots,mergeRoom,size,reusable);
        // A partial delivery may leave holes throughout the route. Reserve complete actions
        // once across the whole batch and keep the unfunded positions in the same layer.
        boolean regrouped=false;
        if(slots==0 && batch.end()<uses.size()){
            var ready=new ArrayList<BlockPos>();var later=new ArrayList<BlockPos>();
            var reserved=new LinkedHashMap<Item,Long>();
            for(int i=0;i<uses.size();i++){
                var cost=uses.get(i);
                boolean fits=cost.entrySet().stream().allMatch(e->{
                    long n=reserved.getOrDefault(e.getKey(),0L);
                    return (reusable.test(e.getKey())?Math.max(n,e.getValue()):n+e.getValue())<=have.getOrDefault(e.getKey(),0L);
                });
                if(!fits){later.add(cellsInOrder.get(i));continue;}
                ready.add(cellsInOrder.get(i));
                cost.forEach((item,n)->reserved.merge(item,n,reusable.test(item)?Math::max:Long::sum));
            }
            if(ready.size()>batch.end()){
                cellsInOrder.clear();cellsInOrder.addAll(ready);cellsInOrder.addAll(later);
                batch=new LayerSupplyRoute.Prefix<>(ready.size(),reserved);regrouped=true;
            }
        }
        while(first<cellsInOrder.size() && batch.end()==first){
            first++;
            batch=LayerSupplyRoute.prefix(uses,first,have,slots,mergeRoom,size,reusable);
        }
        if(first==cellsInOrder.size()){
            for(int index=0;index<uses.size();index++){
                var pos=cellsInOrder.get(index);var state=session.cells.current.get(pos);var block=state.getBlock().asItem();
                if(!MC.level.getBlockState(pos).canBeReplaced() || !(block instanceof BlockItem)
                        || !state.hasProperty(BlockStateProperties.WATERLOGGED) || !state.getValue(BlockStateProperties.WATERLOGGED)
                        || !uses.get(index).equals(Map.of(block,1L,Items.WATER_BUCKET,1L)))continue;
                var primary=LayerSupplyRoute.prefix(List.of(Map.of(block,1L)),0,have,slots,mergeRoom,size,reusable);
                if(primary.end()==1){first=index;batch=new LayerSupplyRoute.Prefix<>(index+1,primary.demand());break;}
            }
        }
        if(first==cellsInOrder.size() || batch.end()==first){
            var missing=uses.isEmpty()?Map.of():GhastSupply.ids(uses.get(0));
            throw new GhastBuilder.NoSupplySpace("背包无法完成路线首个位置 "+(cellsInOrder.isEmpty()?"":cellsInOrder.get(0).toShortString())+"，所需 "+missing+"，收货空格 "+slots+"。请手动整理背包，腾出收货空位后继续");
        }
        if(!session.hasSelectedBatch() || batch.end()-first!=session.cells.current.size()){
            session.printer.layer(session.layer);session.showBatch(session.cells.fund(cellsInOrder,first,batch.end()));
        }
        if((regrouped || first>0 || !priority.isEmpty()) && session.cells.current.size()<cellsInOrder.size()){
            // A hole or a reserved repair can put this set outside the ordinary prefix.
            site.planSweep(true);
        }
        currentWindow=batch.demand();
        session.recordLocal("direct_supply_route_planned",Map.of("layer",session.layer,"fromStop",site.nextStopIndex(),"blocks",session.cells.current.size(),
            "nextBatch",session.cells.nextBatch.size(),"pickupSlots",slots,"afterReceipt",received,"demand",GhastSupply.ids(currentWindow)));
        return currentWindow;
    }
    ItemStack requiredItem(BlockPos pos,BlockState wanted){
        var adjust=interactionItem(wanted,MC.level.getBlockState(pos));
        if(adjust!=null)return new ItemStack(adjust);
        var work=workAt(pos,wanted);if(work!=null)return new ItemStack(work.preferred(MC.player.getMainHandItem().getItem()));
        if(GhastBuildTools.toggleOnly(wanted,MC.level.getBlockState(pos)))return ItemStack.EMPTY;
        var costs=session.plan.placementCosts(wanted);
        return costs.isEmpty()?ItemStack.EMPTY:costs.getFirst();
    }
    Map<Item,Long> targetSupply(BlockPos pos,BlockState wanted){
        var result=new LinkedHashMap<>(windowDemand());
        useAt(pos,wanted,GhastInventory.counts(false)).forEach((item,n)->result.merge(item,n,Math::max));
        currentWindow=result;return result;
    }
    void supply()throws Exception {
        checkSupplyPosition();
        if(inventory.active())throw new IllegalStateException("补货前盒子操作尚未对账，请保留现场");
        if(session.reconciling && supply==null)throw new IllegalStateException("缺少待核对的原单，禁止重新取货");
        try{supplyAtAnchor();}
        catch(GhastBuilder.NoSupplySpace failure){
            if(freeSpace())return;
            if(session.reconciling || supply!=null && supply.pending() || !reviewSupplyTargets(GhastInventory.counts(false)))throw failure;
        }
    }
    boolean reviewSupplyTargets(Map<Item,Long> have){
        session.prune();
        for(var entry:List.copyOf(session.cells.current.entrySet()))if(!session.freshIntent(entry.getKey()) && inspectWork(entry,have)==GhastBuilder.Work.BLOCKED){
            var pos=entry.getKey();var manual=session.plan.manualPlacementReason(pos,entry.getValue(),MC.level.getBlockState(pos));
            if(manual!=null)session.deferUnchanged(pos,manual);else session.deferPlacement(pos,"补料前现场复核：当前不满足放置条件");
        }
        boolean funded=hasLayerMaterial(have);
        if(!funded && hasPlaceableTarget() && !awaitingConfirmation())return false;
        String next=awaitingConfirmation()?"confirm":funded?"arm":"choose";
        session.refillTarget=null;session.supplyWindow=Map.of();
        session.faultEvent(LOCAL_RECOVER,"supply_targets_reviewed",Map.of("layer",session.layer,"remaining",session.cells.current.size(),"next",next));
        session.transition(next,"核对现场和回执后，不再重复空补货");return true;
    }
    // A one-slot prefix can contain only an unavailable item. Look at the rest of this
    // layer before waiting. Each change excludes a new material until we leave the anchor.
    private boolean tryQueuedBatch(){
        if(session.mapArt() || session.reconciling || closing || supply.pending() || supply.returnOnly()
                || !session.hasSelectedBatch() || session.cells.nextBatch.isEmpty()
                || session.cells.current.keySet().stream().anyMatch(p->session.cells.pendingEvidence.contains(p) || session.freshIntent(p)))return false;
        if(!blockedAtAnchor.addAll(supply.unavailableBatch))return false;
        var have=GhastInventory.counts(false);
        int free=session.executor.reserveSwitchSlot()?0:GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
        var ready=new ArrayList<BlockPos>();
        for(var entry:session.cells.nextBatch.entrySet()){
            var pos=entry.getKey();
            if(session.cells.pendingEvidence.contains(pos) || session.freshIntent(pos) || inspectWork(entry,null)!=GhastBuilder.Work.READY)continue;
            var cost=useAt(pos,entry.getValue(),have);
            if(!Collections.disjoint(cost.keySet(),blockedAtAnchor))continue;
            if(LayerSupplyRoute.prefix(List.of(cost),0,have,free,GhastInventory::mergeRoom,
                    item->item.getDefaultInstance().getMaxStackSize(),item->item.getDefaultInstance().isDamageableItem()).end()>0)
                ready.add(pos);
        }
        if(ready.isEmpty())return false;
        session.recordLocal("supply_alternate_batch",Map.of("layer",session.layer,"blocked",GhastSupply.ids(currentWindow),"candidates",ready.size()));
        site.discardApproach();session.refillTarget=null;session.supplyWindow=currentWindow=Map.of();
        session.showBatch(session.cells.selectQueued(ready));supply=null;
        session.status="本批缺料，先核对同层其他位置";return true;
    }
    private void includeNearbyRetries(){
        // Only fill the stack already needed for this zone. A recorded retry is not a world read.
        var window=new LinkedHashMap<>(session.supplyWindow);
        var pending=new HashSet<>(session.reconciler.pendingZones().stream()
            .sorted(Comparator.comparingDouble(session.motion.zoneTransit::distanceToZone))
            .limit(session.zonePolicy.supplyLookahead()).toList());
        if(pending.isEmpty())return;
        for(var entry:session.cells.deferred.entries()){
            var pos=entry.pos();
            if(pos.getY()!=session.layer-1 || session.cells.pendingEvidence.contains(pos) || !session.cells.deferred.retryScheduled(pos)
                    || !pending.contains(BuildZoneGrid.ZoneId.of(pos)))continue;
            var wanted=session.plan.indexedState(pos);
            var item=wanted.getBlock().asItem();
            if(!window.containsKey(item) || window.get(item)>=item.getDefaultInstance().getMaxStackSize()
                    || GhastPlacement.secondary(wanted))continue;
            if(MC.level.hasChunkAt(pos) && (!MC.level.getBlockState(pos).canBeReplaced()
                    || !GhastProjectionPlan.canWork(MC.level,pos,wanted)
                    || session.plan.matchesAt(pos,wanted,MC.level.getBlockState(pos))))continue;
            var cost=session.plan.placementCosts(wanted);
            if(cost.size()==1 && cost.getFirst().is(item) && cost.getFirst().getCount()==1)
                window.merge(item,1L,Long::sum);
        }
        if(!window.equals(session.supplyWindow)){
            session.recordLocal("retry_supply_window",Map.of("essential",GhastSupply.ids(currentWindow),"window",GhastSupply.ids(window)));
            session.supplyWindow=window;
        }
    }
    void supplyAtAnchor()throws Exception {
        if(inventory.merging())return;
        if(supply==null){
            if(!session.reconciling){inventory.requireClosed();if(tryMerge())return;}
            if(!session.reconciling && !session.mapArt()){
                session.prune();
                if(session.cells.current.isEmpty() || awaitingConfirmation()){
                    session.refillTarget=null;session.supplyWindow=Map.of();
                    session.transition(session.cells.current.isEmpty()?"choose":"confirm","补料前已完成当前层放置，先核对服务端确认");return;
                }
                if(!hasPlaceableTarget()){
                    session.refillTarget=null;session.supplyWindow=Map.of();
                    session.transition("choose","剩余位置当前不可施工，先核对放置条件而非重复补货");return;
                }
                if(session.hasSelectedBatch()){
                    var have=GhastInventory.counts(false);
                    session.supplyWindow=selectBatch(have,false);
                    if(hasLayerMaterial(have) && session.supplyWindow.entrySet().stream().allMatch(e->have.getOrDefault(e.getKey(),0L)>=e.getValue())){
                        session.refillTarget=null;session.supplyWindow=Map.of();
                        session.transition("arm","现场和背包复核后本段用料已齐，继续施工");return;
                    }
                }
            }
            if(!session.reconciling && session.refillTarget!=null){
                var wanted=session.cells.current.get(session.refillTarget);
                if(wanted==null || inspectWork(Map.entry(session.refillTarget,wanted),GhastInventory.counts(false))!=GhastBuilder.Work.NEEDS_MATERIAL){
                    session.refillTarget=null;
                    if(!session.hasSelectedBatch()){session.supplyWindow=currentWindow=Map.of();session.transition("arm","当前方块已完成或背包已有材料，回到原工位");return;}
                }else if(!session.hasSelectedBatch())session.supplyWindow=targetSupply(session.refillTarget,wanted);
            }
            if(session.supplyWindow.isEmpty())session.supplyWindow=windowDemand();
            if(session.supplyWindow.isEmpty()){
                if(++supplyPlanRetries<=2){
                    site.discardApproach();routeRefill=layerMaterialsChecked=false;
                    session.faultEvent(LOCAL_RECOVER,"supply_plan_retry",Map.of("attempt",supplyPlanRetries,"layer",session.layer,"remaining",session.cells.current.size()));
                    session.transition("choose","备料计划为空，重新核对当前目标与施工路线（"+supplyPlanRetries+"/2）");return;
                }
                var have=GhastInventory.counts(false);if(reviewSupplyTargets(have))return;
                var target=session.cells.current.entrySet().stream().filter(entry->inspectWork(entry,have)==GhastBuilder.Work.NEEDS_MATERIAL).findFirst();
                String example=target.map(e->" · 首个待建方块 "+net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock())+" "+e.getKey().toShortString()).orElse("");
                throw new IllegalStateException("路线备料重算 2 次仍为空，当前有 "+session.cells.current.size()+" 个待核对目标"+example);
            }
            if(session.plan.zoned() && !session.retryingLayer && !session.reconciling && blockedAtAnchor.isEmpty() && GhastInventory.emptySlots()>3){
                var zoning=session.zoning();int normal=session.zonePolicy.supplyLookahead();
                boolean shared=FlightClient.instance().warehouse().privateMode();
                int lookahead=shared && !session.zonePolicy.scopedMaterials()?8:normal;
                int layerLimit=session.zonePolicy.materialByLayers()?session.zonePolicy.materialZoneCount():0;
                if(shared && session.zoneRunQuota>0){
                    int remaining=Math.max(1,session.zoneRunQuota-session.completedUnits());
                    if(session.zonePolicy.buildByLayers())layerLimit=layerLimit==0?remaining:Math.min(layerLimit,remaining);
                    else lookahead=Math.min(lookahead,remaining-1);
                }
                var upcoming=session.zonePolicy.scopedMaterials()
                    ?session.plan.upcomingZones(lookahead,session.layer,session.activeZone,zoning,false,layerLimit)
                    :session.reconciler.pendingZones().stream().limit(lookahead).map(zone->new GhastProjectionPlan.LayerZone(session.layer,zone)).toList();
                if(!upcoming.isEmpty()){
                    var window=new LinkedHashMap<>(session.supplyWindow);
                    int included=0;
                    var have=GhastInventory.counts(false);
                    int room=GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
                    for(var next:upcoming){
                        var extra=new LinkedHashMap<Item,Long>();
                        session.plan.addZoneDemand(extra,next.layer(),next.zone(),
                            next.layer()==session.layer && zoning.seams().contains(next.zone())?GhastProjectionPlan.ZonePass.SEAM:GhastProjectionPlan.ZonePass.ALL);
                        // Extend only by whole zones that fit. The current route still gets first use of the bag.
                        if(included>=normal && GhastMaterialWindow.plan(List.of(window,extra),have,room,
                                item->item.getDefaultInstance().getMaxStackSize()).layers()<2)break;
                        extra.forEach((item,n)->window.merge(item,n,Long::sum));
                        included++;
                    }
                    session.supplyWindow=window;
                    session.recordLocal("zone_supply_window",Map.of("layer",session.layer,"zone",session.activeZone.toString(),
                        "nextZones",upcoming.stream().limit(included).map(next->"Y"+next.layer()+" · "+next.zone()).toList(),"essential",GhastSupply.ids(currentWindow),"window",GhastSupply.ids(window)));
                }
            }
            if(session.retryingLayer && session.plan.zoned() && !session.reconciling && blockedAtAnchor.isEmpty())includeNearbyRetries();
            supply=GhastSupply.direct(session.supplyWindow,false);supply.essential(currentWindow);
            supply.returns=returns;
            if(returns!=null&&!session.reconciling){
                var outgoing=returnPlan(false);
                if(!outgoing.isEmpty()){
                    if(GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots())==0 || session.executor.reserveSwitchSlot()){
                        supply=GhastSupply.deposit(returns,outgoing);return;
                    }
                    supply.transfer=new BuildReturnTransfer(outgoing,false);
                }
            }
            if(!session.mapArt())supply.reserveHand=session.executor.reserveSwitchSlot();
        }
        supply.tick();session.status=(session.reconciling?"背顶核对原单":"背顶云仓批量补货")+" · "+supply.status();
        if(supply.unavailableBatch!=null && tryQueuedBatch())return;
        if(!supply.ready())return;
        if(supply.pending())throw new IllegalStateException("原单仍未结清，禁止离开补货或重新取货");
        if(supply.transfer!=null&&!supply.returnIssue.isEmpty()){
            var reason=supply.returnIssue+" · 单号 "+supply.checkpoint().get("requestId").getAsString();
            boolean uncertain=!supply.transfer.sent.isEmpty();
            if(returns!=null)returns.failed(uncertain);
            GhastBuilder.report(reason);session.recordLocal("build_return_stopped",Map.of("reason",reason));
            if(uncertain){supply=null;closing=false;session.reconciling=false;GhastBuilder.checkpoint();throw new IllegalStateException(reason);}
        }
        if(supply.returnOnly()&&!session.reconciling){
            supply=null;session.supplyWindow=currentWindow=Map.of();layerMaterialsChecked=false;
            if(closing){
                var left=returnPlan(true);
                if(left.isEmpty())session.complete();else supply=GhastSupply.deposit(returns,left);
            }
            return;
        }
        if(supply.stopAfterReview()){
            supply=null;session.reconciling=false;session.refillTarget=null;
            GhastBuilder.pause("连续三次无实物到账，原单已核对结束，未自动补单。请核对库存后再继续");return;
        }
        var project=BuildProjects.running();
        if(project!=null&&dev.cloudflight.HubCloudApi.flag(BuildProjects.data().shared(project.id()),"deleted")){
            supply=null;session.refillTarget=null;session.recordLocal("deleted_project_order_reconciled",Map.of("projectId",project.id()));
            GhastBuilder.pause("共享建筑已删除，原取货单已核对完成；历史记录保留");return;
        }

        var requestedTarget=session.refillTarget;int withdrawals=supply.submissions();supply=null;session.refillTarget=null;
        if(withdrawals>0)session.layerSupplyCycles++;
        supplyBatches++;
        var have=GhastInventory.counts(false);
        boolean targetMissing=requestedTarget!=null && session.cells.current.containsKey(requestedTarget) && inspectWork(Map.entry(requestedTarget,session.cells.current.get(requestedTarget)),have)==GhastBuilder.Work.NEEDS_MATERIAL;
        if(!session.reconciling && withdrawals==0 && (targetMissing || !hasLayerMaterial(have))){
            if(reviewSupplyTargets(have))return;
            if(targetMissing)throw new IllegalStateException("工位补货结束后仍缺少 "+requestedTarget.toShortString()+" 所需材料，请核对散装库存和背包余位");
            throw new IllegalStateException("核料结果与当前可施工目标不一致，已停止空补货循环；请重新核对材料与背包空位");
        }
        long missing=session.supplyWindow.entrySet().stream().mapToLong(e->Math.max(0,e.getValue()-have.getOrDefault(e.getKey(),0L))).sum();
        if(!session.reconciling && !session.mapArt() && session.hasSelectedBatch() && !session.cells.current.isEmpty()){
            selectBatch(have,true);
        }
        var cycle=Map.<String,Object>of("retry",supplyBatches,"elapsedMs",supplyStarted==0?0:Math.max(0,BuildTime.now()-supplyStarted),
            "count",1,"withdrawals",withdrawals,"remaining",missing,"itemTypes",session.supplyWindow.size(),"outcome",session.reconciling?"original_reconciled":missing==0?"window_ready":"capacity_reached");
        session.recordLocal("supply_materials_ready_v1",cycle);
        session.supplyWindow=Map.of();
        // Recovered orders retain their delivery anchor, but not the old route or work height.
        if(session.reconciling){session.reconciling=false;supplyPosition=null;session.rescan();session.transition("scan","原单已结清，重新核对全局材料与施工路线");}
        else{site.discardApproach();session.routeRound=0;session.reconciling=false;supplyCycle=cycle;if(!session.mapArt()){planRefills(have);session.etaTick=session.ticks-20;}session.transition("arm","本批散装用料已核对，回到驾驶位施工");}
    }
    void accumulate(BlockPos p,BlockState state,Map<Item,Long> loose,Map<Item,Long> result,Map<Item,Long> auxiliary){
        if(GhastPlacement.secondary(state))return;
        var actual=MC.level.getBlockState(p);
        if(session.plan.manualPlacementReason(p,state,actual)!=null)return;
        var adjustment=GhastBuildTools.adjustmentItem(state,actual);
        if(adjustment==null && GhastBlockInteraction.difference(state,actual)==GhastBlockInteraction.Kind.USE)return;
        var costs=GhastWorkMaterials.remaining(session.plan.placementCosts(state),actual.isAir()?List.of():MaterialCache.getInstance().getItems(actual));
        if(adjustment!=null && state.getBlock() instanceof net.minecraft.world.level.block.AbstractCauldronBlock)costs.remove(Items.CAULDRON);
        if(state.getBlock() instanceof net.minecraft.world.level.block.CampfireBlock && !state.getValue(BlockStateProperties.LIT)
                && !state.getValue(BlockStateProperties.WATERLOGGED) && (!actual.is(state.getBlock()) || actual.getValue(BlockStateProperties.LIT))
                && !toolHeld(shovel()))auxiliary.merge(Items.IRON_SHOVEL,1L,Math::max);
        if(adjustment!=null && adjustment!=Items.AIR && adjustment!=Items.IRON_SHOVEL && !(adjustment==Items.FIRE_CHARGE && toolHeld(Items.FLINT_AND_STEEL)))
            costs.merge(adjustment,1L,Math::max);
        GhastBuildTools.consumables(state,actual,(item,n)->{
            if(item!=Items.FIRE_CHARGE || !toolHeld(Items.FLINT_AND_STEEL))costs.merge(item,n,Math::max);
        });
        costs.forEach((item,n)->result.merge(item,n,Long::sum));
        if(adjustment!=null)return;
        var work=workAt(p,state);
        if(work!=null && !work.items().isEmpty()){
            var item=work.items().stream().filter(i->loose.getOrDefault(i,0L)>0 || i.getDefaultInstance().isDamageableItem() && toolHeld(i))
                .findFirst().orElse(work.items().getFirst());
            if(item.getDefaultInstance().isDamageableItem() && toolHeld(item))return;
            auxiliary.merge(item,1L,item.getDefaultInstance().isDamageableItem()?Math::max:Long::sum);
        }
    }
    Map<Item,Long> layerDemand(Map<BlockPos,BlockState> blocks){
        var result=new LinkedHashMap<Item,Long>();var aux=new LinkedHashMap<Item,Long>();
        var loose=GhastInventory.counts(false);
        blocks.forEach((p,state)->accumulate(p,state,loose,result,aux));
        aux.forEach((item,n)->result.merge(item,n,Math::max));return result;
    }
    /** Project depletion in execution order, then look for an existing stop just before that disk. */
    void planRefills(Map<Item,Long> have){
        session.plannedShortage=null;refillLeg=-1;session.refillStops=List.of();
        if(site.sweep()==null||site.sweep().batches.isEmpty())return;
        int first=Math.max(0,site.nextStopIndex()-1),slots=Math.max(1,GhastMaterialWindow.receiptSlots(GhastInventory.workingSlots(session.plan.buildItems())));
        var positions=new ArrayList<BlockPos>();var uses=new ArrayList<Map<Item,Long>>();var palette=new HashSet<>(session.plan.buildItems());
        for(int i=first;i<site.sweep().batches.size();i++)for(var p:site.sweep().batches.get(i)){
            var state=session.cells.current.getOrDefault(p,session.cells.nextBatch.get(p));
            if(state==null)continue;
            var use=useAt(p,state,have);
            if(!use.isEmpty()){positions.add(p);uses.add(use);palette.addAll(use.keySet());}
        }
        var carried=new HashMap<>(have);carried.keySet().retainAll(palette);
        var handoffs=LayerSupplyRoute.stops(uses,carried,slots,i->i.getDefaultInstance().getMaxStackSize(),i->i.getDefaultInstance().isDamageableItem());
        var stops=new ArrayList<Map<String,Object>>();
        var points=site.sweep().route().stops();
        for(int index:handoffs){
            var p=positions.get(index);int leg=site.sweep().owner(p);
            int anchor=refillAnchor(leg,first,p);
            var from=leg==0?site.sweep().start:points.get(leg-1);var end=points.get(leg);
            var window=LayerSweep.window(from,end,LayerWorkRoute.point(p),site.sweep().radiusAt(leg));
            var pos=anchor>=0?points.get(anchor):window==null?end:LayerSweep.at(from,end,window.enter());
            stops.add(Map.of("leg",leg,"position",List.of(pos.x(),pos.z()),"target",p.toShortString(),"atTurnOrStand",anchor>=0));
            if(session.plannedShortage==null){session.plannedShortage=p;refillLeg=anchor;}
        }
        session.refillStops=List.copyOf(stops);
    }
    int refillAnchor(int leg,int first,BlockPos target){
        var points=site.sweep().route().stops();
        if(leg<=first||leg>=points.size())return -1;
        var a=leg<2?site.sweep().start:points.get(leg-2);var b=points.get(leg-1);
        boolean natural=LayerSweep.turn(a,b,points.get(leg))>1 || site.sweep().batches.get(leg-1).stream()
            .anyMatch(q->session.cells.current.containsKey(q)&&site.stationaryPlacement(q));
        return natural && b.distance(LayerWorkRoute.point(target))<=site.sweep().radiusAt(leg)+3 ? leg-1 : -1;
    }
    boolean refillAtStop(Map<Item,Long> loose){
        if(session.hasSelectedBatch()||site.activeLegIndex()!=refillLeg||refillLeg<0||session.plannedShortage==null||session.liveTarget!=null)return false;
        refillLeg=-1;
        if(!session.cells.current.containsKey(session.plannedShortage))return false;
        windowDemand();
        if(currentWindow.entrySet().stream().noneMatch(e->e.getValue()>loose.getOrDefault(e.getKey(),0L)
                && (GhastInventory.emptySlots()>0 || GhastInventory.mergeRoom(e.getKey())>0)))return false;
        back("supply");return true;
    }
    boolean dueRefill(Vec3 eye,double reach,Map<Item,Long> loose){
        checkBatchStock(loose);
        var candidates=new LinkedHashSet<BlockPos>();
        if(site.sweep()==null)candidates.addAll(session.cells.replacements);
        else{
            for(var p:site.sweep().near(eye.x,eye.z,reach))
                if(session.cells.replacements.contains(p) || site.activeLegIndex()>=0 && site.sweep().owner(p)==site.activeLegIndex())candidates.add(p);
            for(var p:session.cells.missed)if(session.cells.replacements.contains(p))candidates.add(p);
        }
        if(session.plannedShortage!=null)candidates.add(session.plannedShortage);
        if(session.liveTarget!=null)candidates.add(session.liveTarget);
        for(var p:candidates){
            var state=session.cells.current.get(p);
            if(state==null || session.freshIntent(p) || eye.distanceToSqr(Vec3.atCenterOf(p))>=reach*reach ||
                    inspectWork(Map.entry(p,state),loose)!=GhastBuilder.Work.NEEDS_MATERIAL)continue;
            boolean due=site.sweep()==null || site.sweep().owner(p)<site.nextStopIndex() || p.equals(session.liveTarget) || p.equals(site.approachTarget());
            if(session.hasSelectedBatch() && (due || session.cells.replacements.contains(p))){
                deferMissingStock(p);
                if(session.cells.current.isEmpty()){session.printer.pause();session.flight.coast();session.transition("choose","缺料位置已并入下一批，核对同层路线");return true;}
                continue;
            }
            if(!due)continue;
            if(!session.canClickFrom(p,state,eye))continue;
            session.refillTarget=p;
            session.recordLocal("in_range_refill",Map.of("position",p.toShortString(),"layer",session.layer,"replacement",session.cells.replacements.contains(p)));
            back("supply");
            return true;
        }
        return false;
    }
    GhastBuilder.Work inspectWork(Map.Entry<BlockPos,BlockState> e,Map<Item,Long> inventory){
        var pos=e.getKey();var state=e.getValue();
        if(!MC.level.hasChunkAt(pos))return GhastBuilder.Work.UNLOADED;
        if(session.plan.matchesAt(pos,state,MC.level.getBlockState(pos)))return GhastBuilder.Work.AWAITING_ECHO;
        if(!session.placeable(pos,state))return GhastBuilder.Work.BLOCKED;
        if(inventory!=null&&!hasWorkMaterial(e,inventory))return GhastBuilder.Work.NEEDS_MATERIAL;
        return GhastBuilder.Work.READY;
    }
    boolean hasLayerMaterial(Map<Item,Long> loose){
        var cached=session.stockedTarget==null?null:session.cells.current.get(session.stockedTarget);
        if(cached!=null && inspectWork(Map.entry(session.stockedTarget,cached),loose)==GhastBuilder.Work.READY)return true;
        for(var entry:session.cells.current.entrySet())if(inspectWork(entry,loose)==GhastBuilder.Work.READY){session.stockedTarget=entry.getKey();return true;}
        session.stockedTarget=null;return false;
    }
    boolean hasPlaceableTarget(){
        return session.cells.current.entrySet().stream().anyMatch(e->inspectWork(e,null)==GhastBuilder.Work.READY);
    }
    boolean awaitingConfirmation(){
        return !session.cells.current.isEmpty() && session.cells.current.entrySet().stream().allMatch(e->session.freshIntent(e.getKey()) || inspectWork(e,null)==GhastBuilder.Work.AWAITING_ECHO);
    }
    boolean hasWorkMaterial(Map.Entry<BlockPos,BlockState> target,Map<Item,Long> loose){
        var adjust=interactionItem(target.getValue(),MC.level.getBlockState(target.getKey()));
        if(adjust==Items.AIR)return true;
        if(adjust!=null){
            if(adjust.getDefaultInstance().isDamageableItem())return toolHeld(adjust);
            return loose.getOrDefault(adjust,0L)>0;
        }
        if(GhastBlockInteraction.difference(target.getValue(),MC.level.getBlockState(target.getKey()))==GhastBlockInteraction.Kind.USE)return true;
        var work=workAt(target.getKey(),target.getValue());
        if(session.cells.replacements.contains(target.getKey()) && GhastProjectionPlan.requiresRepair(target.getValue(),MC.level.getBlockState(target.getKey()))
                && (work==null || work.items().stream().noneMatch(i->i.getDefaultInstance().isDamageableItem())))return true;
        if(work!=null)return work.ready(loose,this::toolHeld);
        if(GhastBuildTools.toggleOnly(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        if(GhastProjectionPlan.requiresRepair(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        var item=requiredItem(target.getKey(),target.getValue());
        return !item.isEmpty() && loose.getOrDefault(item.getItem(),0L)>0;
    }
    void standOnBack(GhastEquipment equipment) throws Exception {
        var ghast=session.mount();
        if(equipment.driver()) {
            if(ghast.getDeltaMovement().lengthSqr()>1e-8) {
                session.flight.coast();session.status="补货前先停止移动，再下鞍站稳";
                session.localTimeout(200,"补货前乐魂未能停稳",false);
                return;
            }
            if(!MC.level.noCollision(MC.player,session.flight.riderSpace(ghast)))throw new IllegalStateException("乐魂背顶头顶空间不足，无法安全下鞍，请先移至开阔位置");
            session.localTimeout(160,"下鞍后未能站在乐魂背顶",false);session.flight.dismount();return;
        }
        if(GhastBuilder.onBack()) {
            if(!session.flight.steadyOnBack(ghast))session.flight.release();
            if(++session.stable<8)return;
            boolean preflight=supply!=null && supply.preflight();
            if(!preflight && supplyPosition==null) {
                supplyPosition=ghast.position();supplyLayer=session.layer;
                session.recordLocal("supply_anchor",Map.of("layer",session.layer,"position",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"stop",site.nextStopIndex()));
            }
            if(preflight)session.flight.coast();
            session.transition(preflight?"preflight":"supply","背顶站稳，核对当前用料");
        }
        else { session.flight.release();session.stable=0;session.localTimeout(160,"下鞍后未能站在乐魂背顶",false); }
    }
    void checkMaterials() throws Exception {
        if(waitForMaterialWork())return;
        if(supply==null)supply=GhastSupply.direct(allDemand(),true);
        supply.tick();session.status="核料与合成 · "+supply.status();
        if(supply.ready()){supply=null;session.transition("choose","全部用料已核实，规划当前层");}
    }
    void service(GhastEquipment equipment) throws Exception {
        if(!equipment.onBack() || !session.mountId.equals(equipment.mount()))throw new IllegalStateException("补货必须站在本任务乐魂背顶");
        if(waitForMaterialWork())return;
        boolean sneaking=session.flight.steadyOnBack(session.mount());
        supply();
        if(sneaking && !session.phase().equals("supply"))session.flight.coast();
    }
    private boolean waitForMaterialWork(){
        if(!BuildProjects.materialOwnsRobot()||supply!=null&&supply.pending())return false;
        session.printer.pause();session.flight.coast();session.status="等待其他工程的材料合成核对，当前施工进度保留";return true;
    }
}
