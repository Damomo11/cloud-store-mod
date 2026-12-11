package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;
import static dev.cloudflight.building.BuildFaultLevel.*;
import static dev.cloudflight.building.GhastBuilder.MC;

import dev.cloudflight.FlightClient;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import dev.cloudflight.building.GhastProjectionPlan.ZonePass;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;

final class BuildReconciler {
    private final GhastBuilder session;
    BuildReconciler(GhastBuilder session){this.session=session;}

    void tick() {
        try {
            session.beginClickTick();
            decide();
            if(session.emtBackend())session.executor.tickEmtCompanion();else session.executor.tick();
        }catch(Throwable failure) {
            boolean pending=session.stock.supply!=null && session.stock.supply.pending();
            try{
                if(GhastRecovery.level(failure,pending)==LOCAL_RECOVER){
                    session.checkPersistence();session.checkMountHealth();
                    if(GhastRecovery.flight(failure,0) && session.motion.recoverFlight(failure,GhastEquipment.read(MC.player)))return;
                }
            }catch(Throwable recoveryFailure){failure=recoveryFailure;}
            var level=GhastRecovery.level(failure,pending);
            session.faultEvent(level,"failure",Map.of("exception",failure.getClass().getName(),"reason",FlightClient.message(failure),"trace",Arrays.toString(failure.getStackTrace())));
            GhastBuilder.pause(FlightClient.message(failure),level==LOCAL_RECOVER);
        }
    }
    private void decide() throws Exception {
        session.ticks++;session.age++;
        dev.cloudflight.compat.AutomationCameraGuard.requireBody();
        if(MC.player==null || MC.level==null || MC.getConnection()!=session.connection)throw new IllegalStateException("客户端连接变化");
        session.checkPersistence();
        if(session.stock.supply!=null && session.stock.supply.pending() && !session.machine.holdsOriginalOrder())throw new IllegalStateException("原单未结清，禁止在当前阶段继续施工");
        var equipment=GhastEquipment.read(MC.player);
        if(equipment.mount()!=null){
            if(!session.mountId.equals(equipment.mount()) || !equipment.harness())throw new IllegalStateException("失去绑定乐魂或专用挽具");
        }else if(!session.phase().equals("back") || MC.player.isPassenger() || !GhastEquipment.harness(session.mount()))throw new IllegalStateException("失去绑定乐魂或专用挽具");
        if(equipment.driver())session.motion.seatOffset=MC.player.getEyePosition().subtract(session.mount().position());
        if(!equipment.chest())throw new IllegalStateException("延展 IV 装备被更换");
        if(MC.player.getHealth()<10)throw new IllegalStateException("角色生命值过低");
        if(MC.player.getFoodData().getFoodLevel()<=6)throw new IllegalStateException("角色需要补充食物");
        GhastPacketTrace.drain();
        session.checkMountHealth();
        if(session.stock.inventory.merging()){
            session.printer.pause();session.stock.inventory.tickMerge();return;
        }
        var screen=MinecraftCompat.screen(MC);
        if(screen!=null && !(session.stock.inventory.active() && screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container
                && container.getMenu()==MC.player.containerMenu && MC.player.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu))
            throw new IllegalStateException("玩家打开界面，施工交还手动操作");
        if(!session.plan.boundScene()){repairProjection();return;}
        if(session.phase().equals("projection")){finishProjectionRepair();return;}
        if(session.ticks%20==0) {
            session.cells.expireReversals(session.ticks);
            session.recordLocal("sample",Map.of("phase",session.phase(),"layer",session.layer,"remaining",session.cells.current.size(),"confirmed",session.mapSession.confirmed(session.confirmed),"position",GhastBuilder.position(),
                "mountPosition",session.mount().position().toString(),"pose",equipment.pose(),"health",MC.player.getHealth(),"inventory",GhastInventory.snapshot(),
                "flight",Map.of("velocity",session.mount().getDeltaMovement().toString(),"mountYaw",session.mount().getYRot(),"playerYaw",MC.player.getYRot(),
                    "playerPitch",MC.player.getXRot(),"target",String.valueOf(session.flight.goal()),
                    "selectedSlot",MC.player.getInventory().getSelectedSlot(),"heldItem",MC.player.getMainHandItem().toString(),
                    "mountEntityId",session.mount().getId(),"playerEntityId",MC.player.getId(),"mountState",session.mountState())));
            GhastBuilder.checkpoint();session.checkPersistence();
        }
        if(equipment.onBack() && Set.of("cruise","fly","settle","recover_flight","print","strip").contains(session.phase())){
            session.printer.pause();session.flight.coast();session.motion.discardApproach();session.routeRound=0;
            session.transition("arm","已回到绑定乐魂背顶，从当前位置重新骑乘");return;
        }
        if(session.chunkWait.equals("route")){
            if(!equipment.driver())throw new IllegalStateException("等待区块时失去绑定乐魂驾驶位");
            session.motion.nextStop();return;
        }
        switch(session.phase()) {
            case "scan" -> scan();
            case "strip" -> session.mapSession.strip();
            case "back" -> session.stock.standOnBack(equipment);
            case "preflight" -> session.stock.checkMaterials();
            case "supply" -> session.stock.service(equipment);
            case "choose" -> choose();
            case "zone_transit" -> zoneTransit(equipment);
            case "arm" -> {
                if(!session.mapArt() && !session.stock.hasLayerMaterial(GhastInventory.counts(false))){
                    session.printer.pause();session.flight.coast();session.transition("choose","骑乘前重新核对本批材料和放置回执");return;
                }
                if(equipment.driver() && session.mountId.equals(equipment.mount())) {
                    session.flight.release();
                    if(!session.stock.supplyCycle.isEmpty()){
                        var cycle=new LinkedHashMap<String,Object>(session.stock.supplyCycle);cycle.put("elapsedMs",session.stock.supplyStarted==0?0:Math.min(1_000_000_000L,Math.max(0,BuildTime.now()-session.stock.supplyStarted)));
                        session.recordLocal("supply_cycle_finished_v1",cycle);session.stock.supplyCycle=Map.of();
                    }
                    if(session.mapArt()){session.transition("strip","沿地图画条带施工");return;}
                    session.motion.beginRoute();
                    return;
                }
                // Mount prediction can report a passenger before the server confirms the driving seat.
                if(MC.player.getVehicle() instanceof HappyGhast g && g.getUUID().equals(session.mountId)) {
                    session.flight.release();
                    session.localTimeout(160,"重新骑乘未获服务端驾驶位确认",false);
                    if(session.age%20==0)session.recordLocal("mount_confirmation_wait",Map.of("ticks",session.age,"mount",session.mountId.toString(),"pose",equipment.pose()));
                    return;
                }
                if(!GhastBuilder.onBack())throw new IllegalStateException("请站在绑定乐魂背顶");
                if(session.age<140 && session.age%15==1)session.flight.mount(session.mount());
                session.localTimeout(160,"重新骑乘未获服务端确认",true);
            }
            case "fly" -> session.motion.fly(equipment);
            case "cruise" -> session.motion.cruise(equipment);
            case "settle" -> session.motion.settleAtSite(equipment);
            case "recover_flight" -> session.motion.waitForRest(equipment);
            case "confirm" -> confirm();
            case "print" -> session.motion.print(equipment);
            case "unpack","packing" -> {
                session.printer.pause();session.stock.inventory.tick();session.status="结清先前物品操作 · "+session.stock.inventory.status();
                if(!session.stock.inventory.active())session.transition("choose","先前物品操作已结清，重新核对施工材料");
            }
            case "verify" -> verify();
            default -> throw new IllegalStateException("未知施工阶段 "+session.phase());
        }

    }
    void scan()throws Exception {
        session.plan.tick();session.status=session.plan.progress();
        if(!session.plan.done())return;
        if(!session.plan.zoned() && (session.plan.unknown()>0 || session.plan.unknownCost()>0))throw new IllegalStateException("投影仍有待勘测或用料未知格 "+session.plan.omissions());
        BuildProjects.recordMaterials(session.plan);
        if(!session.reconciling)BuildProjects.requireCapacity(session.plan);
        var blockers=BuildProjects.blockers(GhastBuilder.onBack());if(!blockers.isEmpty())throw new IllegalStateException(String.join("；",blockers));
        if(session.mapArt()){session.totalTargets=session.mapSession.total(session.totalTargets);session.mapSession.scanned(session.explicitRepair);session.explicitRepair=false;return;}
        selectScannedWork();
        if((session.plan.zoned()?session.totalTargets==0:session.cells.targets.isEmpty()) && !session.reconciling){session.complete();return;}
        session.printer.layer(session.layer);
        session.stock.back(session.reconciling?"supply":"preflight");
    }
    private void loadScannedTargets(){
        session.plan.reconcileReceipts(session.cells.echoed,session.cells.pendingEvidence);
        session.cells.loadTargets(session.plan.targets());
        for(var pos:session.plan.manualTargets){
            var row=session.cells.targets.get(pos.getY());
            if(row==null || !row.containsKey(pos) || session.cells.deferred.recorded(pos) || session.cells.pendingEvidence.contains(pos) || !MC.level.hasChunkAt(pos))continue;
            var wanted=row.get(pos);var actual=MC.level.getBlockState(pos);
            if(session.plan.matchesAt(pos,wanted,actual))continue;
            var reason=session.plan.manualPlacementReason(pos,wanted,actual);
            if(reason!=null){
                session.cells.deferred.defer(pos,wanted.toString(),reason,true);
                session.faultEvent(CELL_DEFER,"placement_deferred",Map.of("position",pos.toShortString(),"layer",pos.getY(),"reason",reason,"final",true));
            }
        }
    }
    void selectScannedWork(){
        if(session.plan.zoned()){startZones();return;}
        loadScannedTargets();session.routeRound=0;
        session.totalTargets=session.plan.totalTargets();
        if(!session.cells.targets.isEmpty() && !session.reconciling && !session.cells.deferred.retrying() && !session.explicitRepair){
            int previous=session.resumeLayer;
            session.resumeLayer=GhastProjectionPlan.startingLayer(session.cells.targets,session.plan.highestPlaced()).orElse(session.plan.highestPlaced());
            if(session.resumeLayer!=previous)session.resumeHeight=Double.NaN;
            session.recordLocal("starting_layer_selected",Map.of("layer",session.resumeLayer,"highestPlaced",session.plan.highestPlaced(),"reason","按投影内已有方块的最高层接续，无已建方块则从最低未建层开始"));
        }
        if(!session.reconciling && !session.explicitRepair){
            int first=session.cells.deferred.resumeRouteLayer(e->{var row=session.cells.targets.get(e.pos().getY());return row!=null && row.containsKey(e.pos());});
            if(first!=Integer.MAX_VALUE){
                session.resumeLayer=session.resumeLayer==Integer.MIN_VALUE?first:Math.min(first,session.resumeLayer);session.resumeHeight=Double.NaN;
                session.recordLocal("route_work_restored",Map.of("layer",session.resumeLayer,"reason","按现场缺格恢复先前通道受阻的楼层"));
            }
        }
        session.reconcileDeferred();
        session.seedNativeRepairs();
        session.recordLocal("projection_scanned",Map.of("targets",session.cells.targets.values().stream().mapToLong(Map::size).sum(),"materials",GhastSupply.ids(session.stock.allDemand())));
        session.retryingLayer=session.finishingLayer=session.stock.routeRefill=session.stock.layerMaterialsChecked=false;session.layerStarted=false;session.workHeightKnown=false;
        session.layer=session.reconciling && session.stock.supplyPosition!=null?session.stock.supplyLayer:session.resumeLayer!=Integer.MIN_VALUE?session.resumeLayer:session.cells.targets.isEmpty()?0:session.cells.targets.firstKey();
        if(session.cells.deferred.retrying()){
            session.retryingLayer=true;session.cells.beginRetry(session.cells.deferred.beginRetry());
            session.layer=session.cells.deferred.completedThrough();session.motion.workY=session.cells.deferred.retryHeight();session.workHeightKnown=true;
        }
    }
    void repairProjection()throws Exception {
        session.printer.pause();session.flight.release();
        if(!session.projectionRepair){session.projectionRepair=true;session.projectionFrom=session.phase();session.projectionAttempts=0;session.transition("projection","投影被关闭或改变，停止打印并恢复工程投影");}
        if(session.stock.inventory.active()){session.stock.inventory.tick();session.status="先完成当前物品操作，再恢复工程投影";return;}
        if(++session.projectionAttempts>3)throw new IllegalStateException("工程投影连续恢复仍不稳定，请关闭干扰投影的操作后继续");
        BuildProjects.restoreBoundProjection();session.rescan();
        session.faultEvent(LOCAL_RECOVER,"projection_restore_started",Map.of("from",session.projectionFrom,"attempt",session.projectionAttempts));
    }
    void finishProjectionRepair()throws Exception {
        session.printer.pause();session.flight.release();session.plan.tick();session.status="恢复工程投影并重新核对现场 · "+session.plan.progress();if(!session.plan.done())return;
        if(!session.plan.zoned() && (session.plan.unknown()>0 || session.plan.unknownCost()>0))throw new IllegalStateException("投影恢复后仍有未加载区域、重叠或未知用料 · "+session.plan.omissions());
        BuildProjects.recordMaterials(session.plan);
        if(BuildProjects.data().firstStart(BuildProjects.running().id()))BuildProjects.requireCapacity(session.plan);
        boolean materialOperation=session.stock.supply!=null;
        if(session.plan.zoned())startZones();
        else{
            loadScannedTargets();session.totalTargets=session.plan.totalTargets();
            session.seedNativeRepairs();session.reconcileDeferred();
            if(session.retryingLayer)session.cells.beginRetry(session.cells.deferred.beginRetry());else session.cells.advanceLayer(session.layer);
        }
        session.motion.discardApproach();session.routeRound=0;session.projectionRepair=session.stock.layerMaterialsChecked=false;
        session.recordLocal("projection_restored",Map.of("from",session.projectionFrom,"remaining",session.cells.targets.values().stream().mapToLong(Map::size).sum(),"pendingOrder",session.stock.supply!=null&&session.stock.supply.pending()));
        var p=BuildProjects.running();if(p!=null)BuildProjects.log(p,"projection_restored","已恢复绑定投影并重新核对现场",Map.of("from",session.projectionFrom));
        if(session.projectionFrom.equals("scan")||session.projectionFrom.equals("preflight")||session.projectionFrom.equals("back")&&session.stock.supply!=null && session.stock.supply.preflight())session.stock.back("preflight");
        else if(materialOperation){session.reconciling=true;if(session.stock.supplyPosition==null){session.stock.supplyPosition=session.mount().position();session.stock.supplyLayer=session.layer;}session.stock.back("supply");}
        else {session.stock.supply=null;session.transition("choose","工程投影已恢复，重新规划当前层");}
    }
    void choose() {
        if(session.mapArt()){session.transition("arm","准备地图画条带工位");return;}
        if(session.plan.zoned() && session.activeZone!=null && !session.plan.chunksReady(session.activeZone)){waitForZone();return;}
        if(session.motion.continuous)session.flight.coast();session.prune();
        if(session.hasSelectedBatch() && session.stock.layerMaterialsChecked){
            var have=GhastInventory.counts(false);
            session.stock.checkBatchStock(have);
            for(var e:List.copyOf(session.cells.current.entrySet()))if(!session.freshIntent(e.getKey()) && session.stock.inspectWork(e,have)==GhastBuilder.Work.NEEDS_MATERIAL)session.stock.deferMissingStock(e.getKey());
            session.stock.routeRefill=false;
            if(!session.cells.current.isEmpty())session.stock.shortageReviewSince=-1;
            else if(!session.cells.batchShortages.isEmpty()){
                if(session.stock.shortageReviewSince<0)session.stock.shortageReviewSince=session.ticks;
                if(session.ticks-session.stock.shortageReviewSince<12){session.status="换批前核对本批剩余材料";return;}
            }
            if(!session.cells.missingSince.isEmpty() && !session.stock.hasLayerMaterial(have)){session.status="核对本批背包与切换中的快捷栏";return;}
        }
        for(var e:session.cells.deferred.entries())if(session.cells.deferred.excluded(e.pos()) && MC.level.hasChunkAt(e.pos())){
            var row=session.cells.targets.get(e.pos().getY());
            if(!session.cells.pendingEvidence.contains(e.pos()) && row!=null && row.containsKey(e.pos())
                && (!session.cells.deferred.failed(e.pos()) || session.cells.echoed.containsKey(e.pos()) && session.plan.matchesAt(e.pos(),row.get(e.pos()),session.cells.echoed.get(e.pos())))
                && session.plan.matchesAt(e.pos(),row.get(e.pos()),MC.level.getBlockState(e.pos()))){if(session.cells.confirmCell(e.pos()))session.confirmProgress(1);}
        }
        session.motion.revisitBlockedDepartures();
        if(session.cells.current.isEmpty() && session.hasSelectedBatch() && session.pauseAtBatchEnd())return;
        if(session.cells.current.isEmpty() && !session.cells.nextBatch.isEmpty()){
            int leg=Math.max(0,session.motion.stop-1);
            boolean follow=session.motion.workRoute!=null && !session.retryingLayer && !session.finishingLayer
                && session.cells.nextBatch.keySet().stream().allMatch(p->session.motion.workRoute.owner(p)>=leg);
            session.cells.beginNextBatch();
            boolean restored=session.newBatch();session.motion.resetBatchRoute(follow && !restored);session.finishingLayer=false;
            // External placements in the queued portion can already have a server echo.
            session.prune();
        }
        if(session.cells.current.isEmpty() && session.plan.zoned()){
            if(!chooseZone())return;
        }else if(session.cells.current.isEmpty()){
            session.finishingLayer=session.stock.layerMaterialsChecked=false;
            if(session.retryingLayer){session.cells.deferred.finishRetry();session.retryingLayer=false;session.motion.retryTarget=null;}
            else if(session.layerStarted && session.layer>session.cells.deferred.completedThrough()){
                session.cells.deferred.completed(session.layer);session.recordLocal("layer_processed",Map.of("layer",session.layer,"deferred",session.cells.deferred.entries().size()));
            }
            session.layerStarted=false;
            var due=session.cells.deferred.beginRetry();
            if(!due.isEmpty()){
                session.retryingLayer=true;session.cells.beginRetry(due);session.newBatch();session.motion.resetWorkRoute();
                if(!Double.isFinite(session.cells.deferred.retryHeight()))session.cells.deferred.retryHeight(session.mount().getY());
                session.motion.workY=session.cells.deferred.retryHeight();session.workHeightKnown=true;
                session.recordLocal("deferred_retry_started",Map.of("afterLayer",session.layer,"count",session.cells.current.size(),"height",session.motion.workY));
                if(session.cells.current.isEmpty()){session.transition("choose","缓存已在现场完成，继续向上施工");return;}
            }else{
                var next=session.cells.targets.entrySet().stream().filter(e->e.getKey()>session.cells.deferred.completedThrough()
                    && e.getValue().keySet().stream().anyMatch(p->!session.cells.deferred.excluded(p))).findFirst();
                if(next.isEmpty()){session.cells.deferred.finishTop();session.transition("verify","正常施工结束，核对已放置与遗留清单");return;}
                // Empty physical layers also complete the preceding cache's Y+1 dependency.
                if(next.get().getKey()>session.cells.deferred.completedThrough()+1L && session.cells.deferred.completedThrough()!=Integer.MIN_VALUE){
                    session.cells.deferred.completed(next.get().getKey()-1);session.transition("choose","跨过无施工目标的高度，检查到期补放");return;
                }
                session.advanceLayer(next.get().getKey());
            }
        }
        var layerTargets=session.cells.targets.get(session.layer);
        for(var entry:List.copyOf(session.cells.current.entrySet())){
            var pos=entry.getKey();var wanted=entry.getValue();
            if(!MC.level.hasChunkAt(pos) || session.freshIntent(pos))continue;
            var actual=MC.level.getBlockState(pos);
            if(session.plan.matchesAt(pos,wanted,actual))continue;
            var manual=session.plan.manualPlacementReason(pos,wanted,actual);
            if(manual!=null)session.deferUnchanged(pos,manual);
            else if(GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.CONTEXT)
                session.deferUnchanged(pos,"需方块实体数据、邻接条件或人工设置 · "+GhastBlockInteraction.outstanding(wanted,actual));
            else if(session.retryingLayer && !session.placeable(pos,wanted))session.deferPlacement(pos,"上层完成后仍不满足支撑或放置条件");
            else if(!session.retryingLayer && !GhastPlacement.secondary(wanted) && !GhastProjectionPlan.requiresRepair(wanted,actual)
                && Direction.stream().allMatch(direction->MC.level.hasChunkAt(pos.relative(direction)))
                && !GhastProjectionPlan.canWork(MC.level,pos,wanted)
                && !GhastProjectionPlan.hasSupport(new LayerProjectedView(MC.level,session.layer,layerTargets,session.cells.deferred::failed,pos,
                    session.plan.zoned()?session.plan::zoneNeighbor:null),pos,wanted))
                session.deferPlacement(pos,"当前层施工期间无有效支撑，待相关层完成后补放");
        }
        if(session.cells.current.isEmpty()){session.transition("choose","本批无法放置位置已记录，继续向上");return;}
        if(session.stock.awaitingConfirmation()){session.printer.pause();session.flight.coast();session.transition("confirm","本层已放置，等待服务端确认");return;}
        if(!session.stock.hasPlaceableTarget()){
            if(session.cells.current.keySet().stream().anyMatch(p->!MC.level.hasChunkAt(p))){
                session.waitForChunk("work","等待当前工位区块加载");return;
            }
            for(var e:List.copyOf(session.cells.current.entrySet()))if(!session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                session.deferPlacement(e.getKey(),session.plan.obstructed(e.getKey())?"外部方块遮挡草方块，请清理上方遮挡后修补":"本层施工后仍不满足支撑或放置条件");
            session.transition("choose","本层仅剩暂不可放置位置，已记录后继续");return;
        }
        if(!session.stock.layerMaterialsChecked){
            session.stock.inventory.requireClosed();
            if(GhastInventory.autoMergeEnabled() && session.stock.inventory.mergeOneStack())return;
        }
        var loose=GhastInventory.counts(false);
        if(!session.stock.layerMaterialsChecked){
            var window=session.stock.windowDemand();session.stock.layerMaterialsChecked=true;
            if(session.stock.currentWindow.entrySet().stream().anyMatch(e->loose.getOrDefault(e.getKey(),0L)<e.getValue())){
                session.stock.routeRefill=false;session.stock.supply=null;session.stock.back("supply");session.supplyWindow=window;return;
            }
        }
        if(session.stock.routeRefill || !session.stock.hasLayerMaterial(loose)) {
            var window=session.supplyWindow;session.stock.routeRefill=false;session.stock.supply=null;session.stock.back("supply");session.supplyWindow=window;return;
        }
        session.transition("arm",session.retryingLayer?"保持当前高度，准备补试缓存位置":"准备前往施工工位");
    }
    private void startZones(){
        session.cells.loadTargets(Map.of());session.cells.deferred.restartZonedFrontier();
        session.totalTargets=session.plan.totalTargets();session.confirmed=0;session.routeRound=0;
        session.resumeLayer=Integer.MIN_VALUE;session.resumeHeight=Double.NaN;
        session.activeZone=null;session.zoneScanned=false;session.zonePass=ZonePass.WORK;
        session.completedZones=new HashSet<>();session.seamZones=new LinkedHashSet<>();
        session.layer=session.plan.minY();session.layerZones=zoneOrder(session.plan.zonesAt(session.layer));
        session.retryingLayer=session.layerStarted=session.finishingLayer=session.workHeightKnown=session.stock.layerMaterialsChecked=false;
        session.newBatch();session.motion.resetWorkRoute();
        session.recordLocal("projection_scanned",Map.of("targets",session.totalTargets,"unverifiedZones",session.plan.unverifiedZones(),"layer",session.layer,"materials",GhastSupply.ids(session.stock.allDemand())));
    }
    private List<ZoneId> zoneOrder(Collection<ZoneId> zones){return BuildZoneGrid.orderForLayer(ZoneId.of(MC.player.blockPosition()),zones);}
    private void endZone(){
        if(session.cells.targets.values().stream().flatMap(row->row.keySet().stream()).anyMatch(pos->!session.cells.deferred.excluded(pos)))
            throw new IllegalStateException("当前分区仍有未确认的施工目标，不能切区");
        if(session.zonePass==ZonePass.WORK && session.plan.zoneSeam())session.seamZones.add(session.activeZone);
        else if(session.zonePass!=ZonePass.RETRY){
            session.completedZones.add(session.activeZone);session.plan.zoneVerified();
            session.recordLocal("zone_completed",Map.of("layer",session.layer,"zone",session.activeZone.toString(),"confirmed",session.confirmed));
        }
        session.activeZone=null;session.zoneScanned=session.layerStarted=false;
        session.plan.clearZone();session.cells.loadTargets(Map.of());session.newBatch();session.motion.resetWorkRoute();
    }
    private boolean chooseZone(){
        if(session.zoneScanned)endZone();
        if(session.activeZone==null){
            var pending=session.layerZones.stream().filter(zone->switch(session.zonePass){
                case WORK -> !session.completedZones.contains(zone) && !session.seamZones.contains(zone);
                case SEAM -> session.seamZones.contains(zone) && !session.completedZones.contains(zone);
                case RETRY -> true;
                default -> false;
            }).toList();
            if(!pending.isEmpty())session.activeZone=pending.stream().filter(session.plan::chunksReady).findFirst().orElse(pending.getFirst());
            else if(session.zonePass==ZonePass.WORK && !session.seamZones.isEmpty()){
                session.zonePass=ZonePass.SEAM;session.layerZones=zoneOrder(session.seamZones);return false;
            }else{
                if(session.zonePass!=ZonePass.RETRY){
                    session.cells.deferred.completed(session.layer);
                    session.recordLocal("layer_processed",Map.of("layer",session.layer,"deferred",session.cells.deferred.size()));
                    var due=session.cells.deferred.beginRetry(session.layer-1);
                    if(!due.isEmpty()){
                        session.zonePass=ZonePass.RETRY;session.retryingLayer=true;
                        session.layerZones=zoneOrder(due.stream().map(ZoneId::of).toList());
                        session.recordLocal("deferred_retry_started",Map.of("afterLayer",session.layer,"count",due.size()));return false;
                    }
                }else session.cells.deferred.finishRetry();
                if(session.layer>=session.plan.maxY()){session.transition("verify","各层分区已核对，结算实收和遗留");return false;}
                session.layer++;session.printer.layer(session.layer);session.zonePass=ZonePass.WORK;session.retryingLayer=false;
                session.completedZones.clear();session.seamZones.clear();session.layerZones=zoneOrder(session.plan.zonesAt(session.layer));return false;
            }
        }
        int height=session.retryingLayer?session.layer-1:session.layer;
        if(session.plan.scanZone(height,session.activeZone,session.zonePass,session.cells.deferred::retryScheduled)==GhastProjectionPlan.ZoneScan.WAITING_CHUNKS){waitForZone();return false;}
        session.cells.deferred.entries().forEach(entry->{
            var pos=entry.pos();
            if(session.plan.zoneObserved(pos) && !session.plan.targets().getOrDefault(height,Map.of()).containsKey(pos))session.cells.deferred.resolved(pos);
        });
        loadScannedTargets();session.seedNativeRepairs();session.confirmProgress(session.plan.zoneMatched());
        session.advanceLayer(session.layer);session.zoneScanned=true;
        if(session.retryingLayer){
            session.cells.beginRetry(session.plan.targets().getOrDefault(height,Map.of()).keySet());
            session.motion.workY=session.layer+1.3;session.cells.deferred.retryHeight(session.motion.workY);
            session.workHeightKnown=true;
            var done=session.activeZone;session.layerZones=session.layerZones.stream().filter(zone->!zone.equals(done)).toList();
        }
        session.status="分区现场已核对 · Y"+height+" · "+session.activeZone;
        return !session.cells.current.isEmpty();
    }
    private void waitForZone(){
        session.printer.pause();session.zoneWaitSince=-1;
        var zone=session.activeZone;var mount=session.mount();
        double entryX=Math.clamp(mount.getX(),zone.minX()+24.5,zone.maxX()-23.5);
        double entryZ=Math.clamp(mount.getZ(),zone.minZ()+24.5,zone.maxZ()-23.5);
        session.flight.target(new Vec3(entryX,Math.max(mount.getY(),session.layer+2.3),entryZ));
        session.transition("zone_transit","等待分区区块加载 · "+session.activeZone);
    }
    private void zoneTransit(GhastEquipment equipment){
        var zone=session.activeZone;
        if(session.plan.chunksReady(zone)){
            session.flight.release();session.transition("choose","分区及相邻区块已加载 · "+zone);return;
        }
        if(!equipment.driver()){
            if(equipment.onBack() && session.age%15==1)session.flight.mount(session.mount());
            session.localTimeout(160,"分区转场骑乘未获服务端确认",true);return;
        }
        if(session.zoneWaitSince>=0){
            session.flight.coast();
            if(session.ticks-session.zoneWaitSince>160)throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"等待分区区块加载超时 · "+zone);
            return;
        }
        if(session.flight.glide(session.mount(),.45,true))session.zoneWaitSince=session.ticks;
    }
    void confirm(){
        session.printer.pause();session.flight.coast();
        if(session.plan.zoned() && !session.plan.chunksReady(session.activeZone)){waitForZone();return;}
        session.prune();
        if((session.retryingLayer||session.finishingLayer)&&session.motion.retryTarget!=null&&!session.cells.current.containsKey(session.motion.retryTarget)){
            session.motion.retryTarget=null;session.transition("choose","当前目标已获确认，继续处理本层剩余");return;
        }
        if(session.cells.current.isEmpty())session.transition("choose","本层服务端确认完成");
        else if(session.age>=12 && !session.stock.awaitingConfirmation() && (session.motion.retryTarget==null || !session.cells.current.containsKey(session.motion.retryTarget)
                || !session.plan.matchesAt(session.motion.retryTarget,session.cells.current.get(session.motion.retryTarget),MC.level.getBlockState(session.motion.retryTarget)))){
            session.transition("choose","回执等待窗口已过，重新规划仍然缺失的方块");
        }
        else if(session.age>80){
            session.faultEvent(LOCAL_RECOVER,"continuous_confirmation_timeout",Map.of("layer",session.layer,"remaining",session.cells.current.size(),"attempt",++session.confirmationWaits));
            if(session.confirmationWaits>=3){
                for(var p:List.copyOf(session.cells.current.keySet()))if(session.plan.matchesAt(p,session.cells.current.get(p),MC.level.getBlockState(p))){
                    session.cells.pendingEvidence.add(p);session.deferPlacement(p,"等待服务端方块或区块确认");
                }
            }
            session.transition("choose","确认超时，重新核对未确认部分");
        }
    }
    void verify() {
        session.printer.pause();session.flight.coast();
        if(session.plan.zoned()){
            session.cells.deferred.finishTop();long remaining=session.cells.deferred.failures();
            if(session.plan.unverifiedZones()!=0 || session.confirmed+remaining!=session.totalTargets)
                throw new IllegalStateException("分区核对未闭合，请保留现场与遗留清单");
            session.recordLocal("final_audit",Map.of("confirmed",session.confirmed,"remaining",remaining,"retained",remaining));session.complete();return;
        }
        if(session.age==1)session.rescan();session.plan.tick();session.status="核对施工结果与遗留清单 · "+session.plan.progress();
        if(!session.plan.done())return;
        if(session.plan.unknown()>0)throw new IllegalStateException("最终核对仍有未加载区域，保留现场等待核对");
        loadScannedTargets();session.reconcileDeferred();
        session.cells.targets.values().forEach(row->row.forEach((pos,state)->{if(!session.cells.deferred.excluded(pos))session.cells.deferred.defer(pos,state.toString(),"最终核对仍未确认，保留记录不自动返工",true);}));
        session.cells.deferred.finishTop();session.totalTargets=session.plan.totalTargets();
        long remaining=session.cells.targets.values().stream().mapToLong(Map::size).sum();session.confirmed=session.totalTargets-remaining;
        session.recordLocal("final_audit",Map.of("confirmed",session.confirmed,"remaining",remaining,"retained",session.cells.deferred.failures()));session.complete();
    }
}
