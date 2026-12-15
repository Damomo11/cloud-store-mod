package dev.cloudflight.building;

import static dev.cloudflight.building.BuildFaultLevel.*;
import static dev.cloudflight.building.GhastBuilder.MC;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class BuildMotionCoordinator implements BuildSupplyCoordinator.Worksite {
    private final GhastBuilder session;
    final BuildZoneTransit zoneTransit;
    private final BuildPassBypass bypass;
    private boolean checkingStops;
    BuildMotionCoordinator(GhastBuilder session){this.session=session;zoneTransit=new BuildZoneTransit(session);bypass=new BuildPassBypass(session);}

    LayerWorkRoute workRoute;
    List<LayerRoute.Point> route=List.of();
    int stop,clearanceRaises;
    double workY;
    BlockPos retryTarget;
    private BlockPos missedFaceTarget;
    private Vec3 missedFaceStand;
    final Map<BlockPos,Vec3> blockedStarts=new LinkedHashMap<>();
    Vec3 blockedDeparture;
    final List<Vec3> rejectedHeadings=new ArrayList<>();
    private final List<Vec3> failedEntryColumns=new ArrayList<>();
    private boolean entryUnloaded;
    BlockPos liftedDepartureTarget;
    boolean liftingDeparture;
    boolean continuous;
    boolean stationaryFallback,fallbackProgress,retriedLocal;
    double baseWorkY=Double.NaN,upperWorkY;
    Vec3 seatOffset;
    final Set<BlockPos> tallCells=new HashSet<>();
    int activeLeg=-1;
    double cruiseLimit=GhastFlight.CRUISE_SPEED;
    int cruiseLimitTick=-1;
    BlockPos repairTarget;
    GhastHorizontalRoute.Search repairSearch;
    private GhastHorizontalRoute.Search retryRegion;
    private Vec3 retryOffset;
    void sceneChanged(int x,int z){
        var zone=session.activeZone;
        if(zone==null || !session.retryingLayer || x<zone.minChunkX()-1 || x>zone.maxChunkX()+1
                || z<zone.minChunkZ()-1 || z>zone.maxChunkZ()+1)return;
        retryRegion=null;
        if(session.retryingLayer && repairSearch!=null)repairSearch.invalidate();
    }
    boolean repairUnloaded;
    public LayerWorkRoute sweep(){return workRoute;}
    public LayerWorkRoute planSweep(boolean rebuild){
        if(rebuild)workRoute=null;
        prepareLayerHeight();return routeFor(radiusAt(baseWorkY));
    }
    public int nextStopIndex(){return stop;}
    public int activeLegIndex(){return activeLeg;}
    public BlockPos approachTarget(){return retryTarget;}
    boolean effectiveContinuous(){return continuous && !stationaryFallback;}
    void degradeCruise(String reason){
        if(!effectiveContinuous())return;
        stationaryFallback=true;fallbackProgress=false;discardApproach();
        session.faultEvent(LOCAL_RECOVER,"cruise_degraded_to_stationary",Map.of("reason",reason,"layer",session.layer,"confirmed",session.confirmed));
    }
    void rejectAirProtocol(BlockPos pos,BlockState wanted){
        session.recordLocal("printer_protocol_silent",Map.of("position",pos.toShortString(),"wanted",wanted.toString(),"attempts",BuildCellLedger.MAX_SILENT_V3));
        degradeCruise("v3_air_no_progress");continuous=false;session.printer.disableProtocol();session.printer.pause();session.flight.coast();
        if(!session.mapArt())session.transition("choose","V3 多次无进展，改用原生点击与定点施工");
    }
    public void discardApproach(){
        checkingStops=false;missedFaceTarget=null;retryRegion=null;
        workRoute=null;route=List.of();stop=clearanceRaises=0;activeLeg=-1;baseWorkY=Double.NaN;
        session.liveTarget=retryTarget=repairTarget=null;repairSearch=null;
        session.cells.missed.clear();session.cells.localTried.clear();
    }
    void resetWorkRoute(){
        session.cells.nextBatch.clear();
        resetBatchRoute(false);
        session.layerSupplyCycles=0;
    }
    void resetBatchRoute(boolean continueSweep){
        bypass.reset();checkingStops=false;missedFaceTarget=null;retryRegion=null;
        session.heightCalibrationTried=false;failedEntryColumns.clear();
        if(session.visibleBatch!=null)session.showBatch(GhastBuilder.WAITING_FOR_BATCH);
        blockedStarts.clear();session.cells.resetBatch();session.stock.shortageReviewSince=-1;
        if(continueSweep){
            route=workRoute.route().stops();stop=Math.max(0,stop-1);
        }else{
            workRoute=null;route=List.of();stop=0;baseWorkY=Double.NaN;tallCells.clear();
        }
        session.routeRound=session.stock.supplyPlanRetries=0;
        session.stock.routeRefill=session.stock.layerMaterialsChecked=false;retryTarget=repairTarget=null;repairSearch=null;
        activeLeg=session.stock.refillLeg=-1;
        session.liveTarget=session.refillTarget=session.plannedShortage=null;session.refillStops=List.of();session.etaSeconds=0;session.etaTick=-20;
        session.supplyWindow=session.stock.currentWindow=Map.of();session.materialDisplayTick=Long.MIN_VALUE;
    }
    double remainingSeconds(){
        int first=Math.max(0,Math.min(stop-1,workRoute.batches.size()));
        var pending=new HashSet<>(session.cells.current.keySet());pending.addAll(session.cells.nextBatch.keySet());
        double travel=workRoute.remainingSeconds(eyePoint(),first,pending,session.mount().getY()-baseWorkY);
        if(session.liveTarget!=null)travel+=.20412*Math.max(0,eyePoint().distance(LayerWorkRoute.point(session.liveTarget))-workRoute.radius);
        return travel+LayerSweep.receiptSeconds(session.refillStops.size(),session.layerSupplyCycles==0);
    }
    void estimateLater(){
        // Future inventory and the actual seat height will be known on layer entry. Extrapolate
        // the active plan per remaining cell; replace the projection as each real plan is built.
        long future=session.cells.targets.tailMap(session.layer,false).values().stream().mapToLong(Map::size).sum();
        int pending=session.cells.current.size()+session.cells.nextBatch.size();
        session.laterSeconds=pending==0?0:remainingSeconds()*future/pending;
    }
    boolean recoverFlight(Throwable failure,GhastEquipment gear){
        if(!gear.driver() || !gear.harness() || !gear.chest() || !session.mountId.equals(gear.mount()))throw new IllegalStateException("飞行恢复时失去绑定乐魂或装备");
        if(session.phase().equals("zone_transit"))return zoneTransit.recover(failure);
        if(session.phase().equals("strip")){
            session.mapSession.blocked(failure);return true;
        }
        session.prune();
        boolean entry=session.enteringLayer&&session.phase().equals("fly");
        if(entry){
            if(!GhastRecovery.flight(failure,failedEntryColumns.size()))return false;
            failedEntryColumns.add(session.flight.goal());session.enteringLayer=false;session.heightCalibrationTried=false;
        }else if(liftingDeparture){
            liftingDeparture=false;
            if(session.cells.current.containsKey(repairTarget))parkBlockedDeparture(repairTarget);
            else{repairTarget=null;repairSearch=null;nextStop();}
            return true;
        }else if(retryTarget!=null && session.cells.current.containsKey(retryTarget)){
            if(!retryDeparture(retryTarget,session.flight.goal()) && !liftDeparture(retryTarget))parkBlockedDeparture(retryTarget);
            return true;
        }else if(session.liveTarget!=null){session.faultEvent(LOCAL_RECOVER,"local_approach_blocked",Map.of("target",session.liveTarget.toShortString()));
            finishLiveRepair();session.printer.pause();session.flight.coast();nextStop();return true;}
        else if(!(session.phase().equals("fly") || session.phase().equals("cruise")) || !GhastRecovery.flight(failure,session.routeRound))return false;
        if(!entry && activeLeg>=0 && session.flight.goal()!=null)bypass.reject(session.mount().position(),session.flight.goal());
        session.flight.release();session.printer.pause();
        session.faultEvent(LOCAL_RECOVER,"flight_recovery_wait",Map.of("attempt",session.routeRound+1,"reason",failure.getMessage(),"layer",session.layer,"consecutive",++session.flightRecoveryWaits));
        if(!entry && session.flightRecoveryWaits>=2)degradeCruise("flight_recovery_wait");
        session.transition("recover_flight","通道受阻或移动停滞，停稳后重规划当前层");return true;
    }
    Vec3 driverOffset(){
        var ghast=session.mount();
        if(MC.player.getVehicle()==ghast)return seatOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(seatOffset!=null)return seatOffset;
        return ghast.getPassengerRidingPosition(MC.player).subtract(MC.player.getVehicleAttachmentPoint(ghast))
            .add(0,MC.player.getEyeHeight(),0).subtract(ghast.position());
    }
    double radiusAt(double height){
        return LayerSweep.radius(MC.player.blockInteractionRange()-.25,height+driverOffset().y-session.layer-.5,effectiveContinuous()?.2:.65);
    }
    void prepareLayerHeight(){
        if(Double.isFinite(baseWorkY))return;
        double low=session.layer+1.3,high=low;
        tallCells.clear();
        if(!session.retryingLayer){
            var candidates=new LinkedHashSet<>(session.plan.tallAt(session.layer));candidates.addAll(session.cells.current.keySet());
            for(var p:candidates){
                double top=GhastProjectionPlan.blockTop(MC.level,p,MC.level.getBlockState(p));
                var wanted=session.cells.current.get(p);
                if(wanted!=null)top=Math.max(top,GhastProjectionPlan.blockTop(session.plan.projectedWorld(),p,wanted));
                if(top>1){tallCells.add(p);high=Math.max(high,session.layer+top+.3);}
            }
        }
        if(session.retryingLayer)low=workY;
        else if(!effectiveContinuous())low=high;
        // A saved height is a safe entry level. Resume ordinary low passes once descent is clear.
        if(session.resumeLayer==session.layer && Double.isFinite(session.resumeHeight) && !effectiveContinuous())low=Math.max(low,session.resumeHeight);
        baseWorkY=low;upperWorkY=Math.max(high,low);
        if(upperWorkY<=low)tallCells.clear();
    }
    LayerWorkRoute routeFor(double radius){
        if(!Double.isFinite(radius)||radius<=0)throw new IllegalStateException("骑乘眼位超出本层有效打印距离");
        if(workRoute==null||!workRoute.covers(session.cells.current.keySet())||Math.abs(workRoute.radius-radius)>.05){
            prepareLayerHeight();
            var ghast=session.mount();var offset=driverOffset();
            var from=new LayerRoute.Point(ghast.getX()+offset.x,ghast.getZ()+offset.z);
            var parked=new HashSet<BlockPos>();
            if(effectiveContinuous())for(var pos:session.cells.current.keySet())if(!session.freshIntent(pos) && stationaryPlacement(pos))parked.add(pos);
            var body=ghast.getBoundingBox();
            double clearance=Math.hypot(body.getXsize()/2+.8,body.getZsize()/2+.8)+offset.horizontalDistance();
            double upper=tallCells.isEmpty()?radius:Math.min(radius,radiusAt(upperWorkY));
            workRoute=new LayerWorkRoute(session.cells.current.keySet(),from,radius,effectiveContinuous()&&!session.retryingLayer,parked,
                tallCells,clearance,upper,upperWorkY-baseWorkY,ghast.getY()-baseWorkY);
            route=workRoute.route().stops();stop=0;activeLeg=session.stock.refillLeg=-1;
            session.stock.planRefills(GhastInventory.counts(false));estimateLater();session.etaTick=session.ticks-20;
        }
        return workRoute;
    }
    private AABB zoneBounds(double margin){
        var zone=session.activeZone;var building=session.plan.enclosingBox();
        return new AABB(zone.minX()-margin,building.minY,zone.minZ()-margin,zone.maxX()+1+margin,building.maxY,zone.maxZ()+1+margin);
    }
    private List<Vec3> layerEntryPath(Vec3 height,LayerRoute.Point next){
        var ghast=session.mount();var from=ghast.position();var offset=driverOffset();
        var toward=next==null?from:new Vec3(next.x()-offset.x,from.y,next.z()-offset.z);
        entryUnloaded=false;
        var zone=session.activeZone;
        var bounds=zone==null?session.plan.enclosingBox():zoneBounds(4);
        var halo=zone==null?null:zoneBounds(12);
        return GhastRepairRoute.layerEntry(from,height,toward,bounds,failedEntryColumns,(start,end)->{
            if(halo!=null && (end.x<halo.minX || end.x>halo.maxX || end.z<halo.minZ || end.z>halo.maxZ))return false;
            boolean clear=session.flight.clearPath(ghast,start,end);
            if(!clear && session.flight.pathLoaded() && start.equals(from) && end.y>=from.y)clear=session.flight.clearEntry(ghast,end);
            if(!session.flight.pathLoaded())entryUnloaded=true;return clear;
        });
    }
    private void enterLayer(List<Vec3> path,String detail){
        session.enteringLayer=true;session.printer.pause();session.flight.route(path);
        if(path.size()>1)session.recordLocal("layer_entry_detour",Map.of("layer",session.layer,"escape",path.getFirst().toString(),"entry",path.getLast().toString()));
        session.transition("fly",detail);
    }
    void beginRoute() {
        checkingStops=false;repairTarget=null;repairSearch=null;session.enteringLayer=false;liftingDeparture=false;
        session.printer.layer(session.layer);
        var ghast=session.mount();
        if(session.retryingLayer||session.finishingLayer){
            if(session.retryingLayer){workY=session.cells.deferred.retryHeight();session.workHeightKnown=true;}
            route=List.of();stop=0;
            if(session.activeZone!=null){
                var height=GhastFlight.heightTarget(ghast.position(),workY);
                if(height!=null){
                    var target=session.cells.current.keySet().stream().findFirst().map(LayerWorkRoute::point).orElse(null);
                    var entry=layerEntryPath(height,target);
                    if(entry.isEmpty()){
                        if(entryUnloaded){session.waitForChunk("layer_entry","等待分区补放降高通道区块加载");return;}
                        throw new IllegalStateException("未找到净空足够的分区补放通道 · "+session.activeZone+"，请清理工作高度附近净空");
                    }
                    session.recordLocal("zone_retry_layer_entry",Map.of("zone",session.activeZone.toString(),"fromY",ghast.getY(),"workY",workY));
                    enterLayer(entry,"先对齐分区补放工作高度，再规划局部工位");return;
                }
            }
            nextStop();return;
        }
        prepareLayerHeight();workY=baseWorkY;session.workHeightKnown=true;session.resumeHeight=Double.NaN;
        double radius=radiusAt(workY);
        var loose=GhastInventory.counts(false);
        if(!session.stock.hasLayerMaterial(loose)){session.transition("choose","本批可用材料已用完，重新核对补料");return;}
        if(workRoute!=null && stop>=route.size()){workRoute=null;stop=0;}
        var work=routeFor(radius);
        var planned=session.cells.nextBatch.isEmpty()?work.route():work.prefixRoute(session.cells.current.keySet());
        route=planned.stops();session.stock.planRefills(loose);estimateLater();session.etaTick=session.ticks-20;
        if(stop<route.size()){workY=legHeight(stop);radius=work.radiusAt(stop);}
        session.lastProgress=session.ticks;session.localVisibleSince=0;
        var heightTarget=GhastFlight.heightTarget(ghast.position(),workY);
        var entry=heightTarget==null?List.<Vec3>of():layerEntryPath(heightTarget,stop<route.size()?route.get(stop):null);
        if(heightTarget!=null && work.sweeping && ghast.getY()>workY+1 && stop<route.size()){
            var next=route.get(stop);var offset=driverOffset();
            var dest=new Vec3(next.x()-offset.x,workY,next.z()-offset.z);
            if(!session.flight.clearPath(ghast,heightTarget,dest)){
                var across=new Vec3(dest.x,ghast.getY(),dest.z);
                if(ghast.position().distanceTo(across)<=24 && session.flight.clearPath(ghast,ghast.position(),across)
                        && session.flight.clearPath(ghast,across,dest))entry=List.of(across,dest);
            }
        }
        if(heightTarget!=null&&entry.isEmpty()){
            if(entryUnloaded){session.waitForChunk("layer_entry","等待切层通道区块加载");return;}
            throw new IllegalStateException("未找到净空足够的切层通道，保留本层，不能跳层");
        }
        if(++session.routeRound>3) {
            if(heightTarget==null){session.finishingLayer=true;route=List.of();stop=0;nextStop();return;}
            if(session.heightCalibrationTried)
                throw new IllegalStateException("尚未到达本层工作高度，垂直校准未能安全完成，保留本层，不能跳层");
            session.heightCalibrationTried=true;
            session.faultEvent(LOCAL_RECOVER,"layer_height_calibration",Map.of("layer",session.layer,"fromY",ghast.getY(),"workY",workY));
        }
        session.recordLocal("route_planned",Map.of("layer",session.layer,"remaining",session.cells.current.size(),"stops",route,"distance",planned.distance(),"radius",radius,"mountY",workY,
            "secondsWithoutCraft",remainingSeconds(),"plannedRefills",session.refillStops));
        if(heightTarget!=null){
            session.recordLocal("layer_entry_started",Map.of("layer",session.layer,"fromY",ghast.getY(),"workY",workY));
            enterLayer(entry,"先到达 Y"+session.layer+" 的工作高度，再沿本层铺放");return;
        }
        nextStop();
    }
    LayerRoute.Point eyePoint(){
        var eye=MC.player.getEyePosition();return new LayerRoute.Point(eye.x,eye.z);
    }
    void finishPass(){
        if(activeLeg<0||workRoute==null)return;
        for(var p:workRoute.batches.get(activeLeg))if(session.cells.current.containsKey(p))session.cells.missed.add(p);
        activeLeg=-1;
    }
    void finishLiveRepair(){
        session.cells.localTried.add(session.liveTarget);session.cells.missed.remove(session.liveTarget);
        session.liveTarget=repairTarget=retryTarget=null;repairSearch=null;
        activeLeg=-1;
    }
    boolean continueLocalRepair(){
        var eye=MC.player.getEyePosition();double reach=MC.player.blockInteractionRange()-.35;
        var have=GhastInventory.counts(false);
        var neighbor=session.nearby(eye,null,reach).filter(e->session.cells.missed.contains(e.getKey()) && !session.cells.localTried.contains(e.getKey())
            && !session.freshIntent(e.getKey()) && session.stock.inspectWork(e,have)==GhastBuilder.Work.READY
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
            && !preserveClick(e.getKey(),MC.level.getBlockState(e.getKey()))
            && placementClears(e.getKey(),e.getValue(),session.mount().position())
            && session.canClickFrom(e.getKey(),e.getValue(),eye))
            .min(Comparator.comparingDouble(e->eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))));
        if(neighbor.isEmpty())return false;
        session.liveTarget=retryTarget=neighbor.get().getKey();session.priorityTarget=null;return true;
    }
    boolean planMissed(boolean duringLeg){
        if(session.retryingLayer||session.finishingLayer||session.liveTarget!=null||workRoute==null||session.cells.missed.isEmpty())return false;
        var from=eyePoint();var offset=driverOffset();
        var next=duringLeg && session.flight.goal()!=null
            ?new LayerRoute.Point(session.flight.goal().x+offset.x,session.flight.goal().z+offset.z)
            :stop<route.size()?route.get(stop):null;
        double radius=radiusAt(session.mount().getY());
        if(radius<=0)return false;
        var candidates=new ArrayList<BlockPos>();
        var have=GhastInventory.counts(false);
        for(var p:session.cells.missed){
            var wanted=session.cells.current.get(p);
            if(wanted==null || session.cells.localTried.contains(p) || session.freshIntent(p) || session.stock.inspectWork(Map.entry(p,wanted),have)!=GhastBuilder.Work.READY)continue;
            // A newly mined block with a future pass keeps its original turn.
            if(workRoute.owner(p)>=stop || preserveClick(p,MC.level.getBlockState(p)))continue;
            // A placement echo can turn a passed cell into a one-click adjustment before this tick's printer runs.
            if(duringLeg && session.onPass(p) && session.executor.canAdjustMoving(wanted,MC.level.getBlockState(p))
                    && session.canClickFrom(p,wanted,MC.player.getEyePosition()))continue;
            var center=LayerWorkRoute.point(p);
            if(next!=null){
                var window=LayerSweep.window(from,next,center,radius);
                if(window!=null && (from.distance(center)>radius || duringLeg && !stationaryPlacement(p)
                        && window.leave()*from.distance(next)>session.mount().getDeltaMovement().horizontalDistance()*10+.5))continue;
            }
            candidates.add(p);
        }
        if(candidates.isEmpty())return false;
        // Only the closest candidates can improve a local diversion; include reachable ones first.
        candidates.sort(Comparator.comparingDouble(p->from.distance(LayerWorkRoute.point(p))));
        var nearest=candidates.subList(0,Math.min(24,candidates.size()));
        BlockPos best=nearest.getFirst();double cost=0,bestScore=Double.POSITIVE_INFINITY;
        for(var p:nearest){
            var stand=LayerSweep.detour(from,next,LayerWorkRoute.point(p),radius);
            double distance=Math.max(0,from.distance(stand)+(next==null?0:stand.distance(next)-from.distance(next)));
            long covered=nearest.stream().filter(q->stand.distance(LayerWorkRoute.point(q))<=radius+1e-6).count();
            double score=(distance+.25)/Math.max(1,covered);
            if(score<bestScore){bestScore=score;cost=distance;best=p;}
        }
        session.liveTarget=repairTarget=best;retryTarget=null;repairSearch=null;if(duringLeg && activeLeg>=0)stop=activeLeg;
        workY=session.mount().getY();session.printer.pause();session.flight.coast();
        session.recordLocal("live_repair_planned",Map.of("position",best.toShortString(),"stop",stop,"extraDistance",Math.max(0,cost)));
        var eye=MC.player.getEyePosition();var ghast=session.mount();var wanted=session.cells.current.get(best);
        var stopEye=eye.add(ghast.getDeltaMovement().scale(10));double reach=MC.player.blockInteractionRange()-.4;
        if(session.phase().equals("cruise") && eye.distanceTo(Vec3.atCenterOf(best))<reach && stopEye.distanceTo(Vec3.atCenterOf(best))<reach
                && session.usesAirProtocol(best,wanted)
                && placementClears(best,wanted,ghast.position())){
            repairTarget=null;retryTarget=best;session.lastProgress=session.ticks;
            session.transition("print","滑停时补齐交互范围内的普通方块");session.printer.print();
        }else session.transition("fly","沿可交互边缘补放周围缺口，再接回本层路线");
        return true;
    }
    void nextStop(){nextStop(null);}
    void nextStop(Vec3 turnPoint) {
        if(!effectiveContinuous())session.printer.pause();session.prune();
        revisitBlockedDepartures();
        if(session.liveTarget!=null){
            if(retryTarget!=null && session.cells.current.containsKey(session.liveTarget) && !session.phase().equals("print")){
                var wanted=session.cells.current.get(session.liveTarget);
                if(session.stock.inspectWork(Map.entry(session.liveTarget,wanted),null)==GhastBuilder.Work.READY){
                    session.lastProgress=session.ticks;session.transition("print","在补放交互范围内处理当前方块");session.printer.print();return;
                }
            }
            finishLiveRepair();
        }else finishPass();
        if(session.cells.current.isEmpty()){session.printer.pause();session.flight.coast();session.transition("choose","本层核对完成");return;}
        if(session.stock.awaitingConfirmation()){session.printer.pause();session.flight.coast();session.transition("confirm","本批已放置，等待服务端确认");return;}
        if(effectiveContinuous() && planMissed(false))return;
        if(session.retryingLayer||session.finishingLayer){
            if(retryTarget!=null && session.cells.current.containsKey(retryTarget)){
                var wanted=session.cells.current.get(retryTarget);
                if(session.freshIntent(retryTarget)){session.printer.pause();session.flight.coast();session.status="等待当前目标放置回执";return;}
                if(session.plan.matchesAt(retryTarget,wanted,MC.level.getBlockState(retryTarget))){
                    session.printer.pause();session.flight.coast();session.transition("confirm","当前目标已放置，等待服务端确认");return;
                }
                if(!session.stock.hasWorkMaterial(Map.entry(retryTarget,wanted),GhastInventory.counts(false))){
                    if(session.hasSelectedBatch()){
                        session.stock.deferMissingStock(retryTarget);retryTarget=null;session.printer.pause();session.flight.coast();
                        session.transition("choose","待补位置并入下一批，继续核对当前工位");return;
                    }
                    if(!session.stock.hasLayerMaterial(GhastInventory.counts(false)) || !session.cells.replacements.contains(retryTarget) || MC.player.getEyePosition().distanceTo(Vec3.atCenterOf(retryTarget))<MC.player.blockInteractionRange()-.25){
                        session.refillTarget=retryTarget;retryTarget=null;session.stock.routeRefill=true;session.printer.pause();session.flight.coast();session.transition("choose","当前目标需要补料，保留后核对材料");return;
                    }
                    repairTarget=retryTarget;retryTarget=null;repairSearch=null;session.transition("fly","重新进入待补方块的交互范围");return;
                }
                if(!session.phase().equals("print") && MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(retryTarget))<Math.pow(MC.player.blockInteractionRange()-.25,2)){
                    session.lastProgress=session.ticks;session.transition("print","缓存工位已可交互，进行本轮补放确认");session.printer.print();return;
                }
                session.deferPlacement(retryTarget,session.retryingLayer?"上一层补放路线完成后仍未确认":"同层换位施工后仍未获确认，延后一层补试");
            }
            retryTarget=null;
            var loose=GhastInventory.counts(false);
            if(!session.stock.hasLayerMaterial(loose)){
                session.printer.pause();session.flight.coast();session.transition("choose","缓存补放可用材料已用完，先核对补料");return;
            }
            var origin=session.mount().position();
            if(session.finishingLayer && !session.retryingLayer && effectiveContinuous()){
                var end=bypass.group(driverOffset(),radiusAt(origin.y)-.25,loose);
                if(end!=null){
                    workY=origin.y;session.flight.followPass(origin,end);session.lastProgress=session.ticks;
                    session.recordLocal("grouped_remainder_pass",Map.of("layer",session.layer,"goal",end.toString()));
                    session.transition("cruise","沿安全通道连续铺放本层余项");session.printer.print();return;
                }
            }
            var next=session.cells.current.entrySet().stream().filter(e->!sameBlockedStart(e.getKey(),origin)&&session.placeable(e.getKey(),e.getValue())
                    && !preserveClick(e.getKey(),MC.level.getBlockState(e.getKey()))
                    && session.stock.hasWorkMaterial(e,loose)
                    && !session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                .min(Comparator.comparingDouble(e->Vec3.atCenterOf(e.getKey()).distanceToSqr(origin)));
            if(next.isEmpty()){
                for(var pos:List.copyOf(blockedStarts.keySet())){
                    var wanted=session.cells.current.get(pos);
                    if(wanted!=null&&sameBlockedStart(pos,origin)&&MC.level.hasChunkAt(pos)&&!session.plan.matchesAt(pos,wanted,MC.level.getBlockState(pos))){
                        session.cells.unverified(pos,"本轮未到达其他可复查的起点，目标可达性待核实");
                        blockedStarts.remove(pos);
                    }
                }
                session.transition("choose","本轮缓存补放已结束");return;
            }
            repairTarget=next.get().getKey();repairSearch=null;session.printer.pause();session.flight.coast();
            session.transition("fly",session.retryingLayer?"检查上层完成后的缓存补放位置":"检查本层剩余位置，继续正常铺放");return;
        }
        var loose=GhastInventory.counts(false);
        if(!session.stock.hasLayerMaterial(loose)){
            session.printer.pause();session.flight.coast();session.transition("choose","本批可用材料已用完，核对同层补料后继续");return;
        }
        int nextLeg=stop,probes=0;
        while(stop<route.size()) {
            int leg=stop++;var point=route.get(leg);
            boolean sweep=workRoute!=null&&workRoute.sweeping;
            if(!sweep && session.cells.current.entrySet().stream().noneMatch(e->session.placeable(e.getKey(),e.getValue())
                && session.stock.hasWorkMaterial(e,loose)
                && LayerWorkRoute.point(e.getKey()).distance(point)<=MC.player.blockInteractionRange()-1))continue;
            var ghast=session.mount();var offset=driverOffset();
            double level=legHeight(leg);
            if(sweep && Math.abs(ghast.getY()-level)>.2){
                var vertical=new Vec3(ghast.getX(),level,ghast.getZ());
                var entry=layerEntryPath(vertical,point);
                if(!entry.isEmpty()){
                    workY=level;stop--;enterLayer(entry,"调整本段工作高度，按新的交互半径铺放");return;
                }
                if(entryUnloaded){stop--;session.waitForChunk("route","等待切层通道区块加载");return;}
                level=ghast.getY();
            }
            workY=level;
            Vec3 dest=new Vec3(point.x()-offset.x,workY,point.z()-offset.z);
            clearanceRaises=0;
            activeLeg=leg;
            if(sweep && bypass.rejected(ghast.position(),dest)){activeLeg=-1;continue;}
            boolean standClear=session.flight.clearPath(ghast,dest,dest);
            boolean direct=standClear && session.flight.clearPath(ghast,ghast.position(),dest);
            if(standClear && !direct && session.flight.pathLoaded()){
                var bend=session.flight.corner(ghast,dest);
                if(bend!=null){session.flight.route(List.of(bend,dest));session.transition(effectiveContinuous()?"cruise":"fly","绕过当前工位前的障碍");if(effectiveContinuous())session.printer.print();return;}
            }
            if(!direct && sweep && session.flight.pathLoaded()){
                if(++probes>2){
                    stop--;activeLeg=-1;checkingStops=true;
                    session.printer.pause();session.flight.coast();
                    if(!session.phase().equals("fly"))session.transition("fly","检查前方可通行的本层路线");
                    return;
                }
                Vec3 original=dest;
                var shifted=bypass.alternative(dest,offset,workRoute.batches.get(leg),radiusAt(workY));
                if(shifted!=null){
                    if(!shifted.equals(dest)){
                        route=new ArrayList<>(route);
                        route.set(leg,new LayerRoute.Point(shifted.x+offset.x,shifted.z+offset.z));
                        dest=shifted;
                        direct=session.flight.clearPath(ghast,ghast.position(),dest);
                    }
                    if(!direct){
                        var crossing=bypass.over(dest);
                        if(!crossing.isEmpty()){
                            bypass.reject(ghast.position(),original);
                            activeLeg=-1;stop--;
                            session.recordLocal("sweep_over_obstacle",Map.of("layer",session.layer,"height",crossing.getFirst().y,"returnY",workY));
                            enterLayer(crossing,"越过已有建筑后恢复本层铺放高度");return;
                        }
                    }
                }
                // A speculative offset can touch an unloaded neighbor. Only the original leg
                // determines whether this is a chunk wait or a confirmed obstruction.
                if(!direct){
                    if(!session.flight.pathLoaded())session.flight.clearPath(ghast,ghast.position(),original);
                    if(session.flight.pathLoaded())bypass.reject(ghast.position(),original);
                }
            }
            if(!direct) {
                if(workRoute!=null && !session.flight.pathLoaded()){stop--;activeLeg=-1;session.waitForChunk("route","等待路线区块加载");return;}
                // An unflown leg is pending work, not a failed placement at every cell.
                activeLeg=-1;
                session.faultEvent(LOCAL_RECOVER,"route_point_blocked",Map.of("layer",session.layer,"stop",stop,"goal",dest.toString(),"reason","保留目标，继续尝试其他本层工位"));
                continue;
            }
            if(effectiveContinuous()){session.flight.followPass(turnPoint!=null && leg==nextLeg?turnPoint:ghast.position(),dest);session.transition("cruise","沿本层路线连续打印 · "+stop+"/"+route.size());session.printer.print();}
            else {session.flight.target(dest);session.transition("fly","前往 Y"+session.layer+" 工位 "+stop+"/"+route.size());}
            return;
        }
        session.printer.pause();session.flight.release();
        boolean predicted=effectiveContinuous() && session.cells.current.entrySet().stream().allMatch(e->session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
        if(!predicted && session.cells.current.entrySet().stream().anyMatch(e->session.placeable(e.getKey(),e.getValue())
                && !session.cells.replacements.contains(e.getKey()) && !session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && !session.stock.hasWorkMaterial(e,loose))){
            session.stock.routeRefill=true;session.transition("choose","本层仍有缺料目标，先核对补料再继续铺放");return;
        }
        boolean blockedSweep=workRoute!=null && workRoute.sweeping && nextLeg<route.size();
        if(!predicted && !blockedSweep && session.stock.hasLayerMaterial(loose) && session.routeRound<3){
            session.recordLocal("normal_layer_remaining",Map.of("layer",session.layer,"remaining",session.cells.current.size(),"round",session.routeRound));
            session.transition("choose","本层尚未铺完，继续规划剩余正常施工位置");return;
        }
        // Individual same-layer stands retain their own bounded stationary printing opportunity.
        if(!predicted){session.finishingLayer=true;session.transition("choose","重新组合本层余项，核实可通行路线");return;}
        session.transition("confirm","等待本层最后一批服务端确认");
    }
    boolean sameBlockedStart(BlockPos pos,Vec3 from){
        var previous=blockedStarts.get(pos);
        return previous!=null&&previous.distanceToSqr(from)<.75*.75;
    }
    boolean rejectedExit(Vec3 from,Vec3 to){
        if(blockedDeparture==null || from.distanceToSqr(blockedDeparture)>=.75*.75)return false;
        var direction=to.subtract(from).normalize();
        return rejectedHeadings.stream().anyMatch(v->direction.dot(v)>.97);
    }
    String blockedDepartureReason(){
        return "当前乐魂起点没有可执行的出口，已保留 Y"+session.layer+" 本批 "+session.cells.current.size()+" 格。请移至旁边开阔处后继续";
    }
    void parkBlockedDeparture(BlockPos target){
        var origin=session.mount().position();var previous=blockedStarts.put(target,origin);
        if(session.retryingLayer)session.faultEvent(CELL_DEFER,"retry_start_blocked",Map.of("target",target.toShortString(),"origin",origin.toString(),"secondOrigin",previous!=null));
        session.cells.unverified(target,"当前起点无安全出口，目标可达性待核实");
        if(session.hasSelectedBatch())session.printer.refreshProjection(target);
        session.faultEvent(CELL_DEFER,"repair_departure_deferred",Map.of("target",target.toShortString(),"layer",session.layer,"remaining",session.cells.current.size()));
        repairTarget=retryTarget=null;repairSearch=null;liftingDeparture=false;
        nextStop();
    }
    void revisitBlockedDepartures(){
        if(blockedStarts.isEmpty())return;
        var origin=session.mount().position();var held=new LinkedHashMap<BlockPos,BlockState>();
        for(var pos:List.copyOf(blockedStarts.keySet())){
            if(session.cells.current.containsKey(pos) || !session.cells.deferred.failed(pos))continue;
            var row=session.cells.targets.get(pos.getY());var wanted=row==null?null:row.get(pos);
            if(wanted==null){blockedStarts.remove(pos);continue;}
            if(sameBlockedStart(pos,origin) && MC.level.hasChunkAt(pos) && !session.plan.matchesAt(pos,wanted,MC.level.getBlockState(pos)))held.put(pos,wanted);
            else{
                session.cells.keepOnLayer(pos,wanted);blockedStarts.remove(pos);
                session.faultEvent(LOCAL_RECOVER,"repair_departure_recheck",Map.of("position",pos.toShortString(),"origin",origin.toString()));
            }
        }
        if(session.cells.current.isEmpty() && !held.isEmpty()){
            if(session.retryingLayer){blockedStarts.keySet().removeAll(held.keySet());return;}
            held.forEach(session.cells::keepOnLayer);
            throw new IllegalStateException(blockedDepartureReason());
        }
    }
    boolean retryDeparture(BlockPos target,Vec3 goal){
        var from=session.mount().position();
        // Keep the block scheduled when its approach fails.
        session.cells.deferred.keepOnLayer(target,session.cells.current.get(target).toString());
        if(blockedDeparture==null || from.distanceToSqr(blockedDeparture)>=.75*.75){
            blockedDeparture=from;rejectedHeadings.clear();
        }
        if(goal==null || rejectedHeadings.size()>=3 || rejectedExit(from,goal))return false;
        rejectedHeadings.add(goal.subtract(from).normalize());
        session.faultEvent(LOCAL_RECOVER,"repair_exit_blocked",Map.of("position",target.toShortString(),"origin",from.toString(),"goal",goal.toString(),"attempt",rejectedHeadings.size()));
        repairTarget=target;retryTarget=null;repairSearch=null;session.printer.pause();session.flight.coast();
        session.transition("fly","当前出口受阻，从其他方向前往同一个待放位置");return true;
    }
    boolean liftDeparture(BlockPos target){
        if(session.retryingLayer || target.equals(liftedDepartureTarget))return false;
        var ghast=session.mount();var lift=ghast.position().add(0,.75,0);
        if(Math.abs(lift.y+driverOffset().y-target.getY()-.5)>=MC.player.blockInteractionRange()-.4 || !session.flight.clearEntry(ghast,lift))return false;
        liftedDepartureTarget=repairTarget=target;liftingDeparture=true;repairSearch=null;retryTarget=null;
        session.faultEvent(LOCAL_RECOVER,"repair_exit_lift",Map.of("target",target.toShortString(),"fromY",ghast.getY(),"toY",lift.y));
        session.printer.pause();session.flight.target(lift);session.transition("fly","从原地安全抬高后，继续补放同一个位置");return true;
    }
    double legHeight(int leg){
        double height=workRoute!=null && workRoute.raised.get(leg)?upperWorkY:baseWorkY;
        return Double.isFinite(height)?height:workY;
    }
    boolean placementClears(BlockPos pos,BlockState wanted,Vec3 stand){
        var ghast=session.mount();var shift=stand.subtract(ghast.position());
        var body=ghast.getBoundingBox().move(shift);var rider=session.flight.riderSpace(ghast).move(shift);
        var shape=wanted.getCollisionShape(session.plan.projectedWorld(),pos).move(pos.getX(),pos.getY(),pos.getZ());
        if(shape.toAabbs().stream().anyMatch(b->body.intersects(b)||rider.intersects(b)))return false;
        if(wanted.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                && wanted.getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER){
            var upper=new net.minecraft.world.phys.AABB(pos.above());return !body.intersects(upper)&&!rider.intersects(upper);
        }
        return true;
    }
    private boolean lowerRetryView(BlockPos target,double eyeHeight){
        var from=session.mount().position();
        double lower=Vec3.atCenterOf(target).y-eyeHeight;
        if(workY<=lower+GhastFlight.ARRIVAL_RADIUS)return false;
        var entry=layerEntryPath(new Vec3(from.x,lower,from.z),LayerWorkRoute.point(target));
        if(entry.isEmpty()){
            if(!entryUnloaded)return false;
            repairTarget=target;session.waitForChunk("repair_area","等待补放换位通道区块加载");return true;
        }
        workY=lower;
        session.recordLocal("retry_view_descent",Map.of("position",target.toShortString(),"fromY",from.y,"workY",workY));
        enterLayer(entry,"当前高度没有可见交互面，安全下降后重新核对");return true;
    }
    // Try one common stand before committing to a separate native approach per cell.
    private Vec3 sharedRetryStand(Vec3 target,Vec3 offset,double radius){
        if(session.cells.current.size()<2 || radius<=0)return null;
        var pair=session.cells.current.entrySet().stream()
            .filter(e->!e.getKey().equals(repairTarget) && !session.freshIntent(e.getKey())
                && e.getKey().getY()==repairTarget.getY() && Vec3.atCenterOf(e.getKey()).distanceToSqr(target)<=4*radius*radius)
            .min(Comparator.comparingDouble(e->Vec3.atCenterOf(e.getKey()).distanceToSqr(target))).orElse(null);
        if(pair==null || !session.placeable(pair.getKey(),pair.getValue())
                || !session.stock.hasWorkMaterial(pair,GhastInventory.counts(false)))return null;
        var mid=Vec3.atCenterOf(pair.getKey()).add(target).scale(.5);
        var stand=new Vec3(mid.x-offset.x,workY,mid.z-offset.z);
        return placementClears(pair.getKey(),pair.getValue(),stand)
            && session.canClickFrom(pair.getKey(),pair.getValue(),stand.add(offset))?stand:null;
    }
    boolean prepareRepairRoute(){
        if(repairTarget==null)return false;
        if(!repairTarget.equals(missedFaceTarget))missedFaceTarget=null;
        session.printer.pause();var ghast=session.mount();
        if(liftingDeparture){
            if(session.flight.move(ghast)){liftingDeparture=false;workY=ghast.getY();blockedDeparture=null;rejectedHeadings.clear();}
            return true;
        }
        session.flight.coast();
        if(!MC.level.hasChunkAt(repairTarget)){session.waitForChunk("repair_cell","等待补放位置区块加载");return true;}
        var wanted=session.cells.current.get(repairTarget);
        if(wanted==null){repairTarget=null;repairSearch=null;nextStop();return true;}
        var target=Vec3.atCenterOf(repairTarget);var eyeOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(repairSearch==null && Math.abs(ghast.getY()-workY)<=.2)workY=ghast.getY();
        double reach=MC.player.blockInteractionRange()-.4,vertical=workY+eyeOffset.y-target.y;
        if(Math.abs(vertical)>=reach){
            var outOfReach=repairTarget;repairTarget=null;repairSearch=null;
            if(session.retryingLayer && vertical>0 && lowerRetryView(outOfReach,eyeOffset.y))return true;
            if(session.liveTarget!=null){nextStop();return true;}
            session.deferPlacement(outOfReach,"当前固定高度无法覆盖交互距离");nextStop();return true;
        }
        if(repairSearch==null){
            repairUnloaded=false;
            double interaction=MC.player.blockInteractionRange();
            var bounds=session.activeZone==null?session.plan.approachBox(interaction):zoneBounds(Math.min(12,interaction+3));
            repairSearch=new GhastHorizontalRoute.Search(new Vec3(ghast.getX(),workY,ghast.getZ()),target.subtract(eyeOffset),
                bounds,Math.sqrt(reach*reach-vertical*vertical));
            if(session.retryingLayer && session.activeZone!=null && rejectedHeadings.isEmpty() && eyeOffset.equals(retryOffset))
                repairSearch.resumeFrom(retryRegion);
            retryRegion=null;retryOffset=eyeOffset;
            var next=stop<route.size()?route.get(stop):null;
            double safe=Math.max(0,Math.sqrt(reach*reach-vertical*vertical)-.22);
            var point=LayerSweep.detour(eyePoint(),session.liveTarget!=null?next:null,LayerWorkRoute.point(repairTarget),safe);
            if(session.retryingLayer && missedFaceTarget==null)repairSearch.shared(sharedRetryStand(target,eyeOffset,safe));
            if(missedFaceTarget==null)repairSearch.prefer(new Vec3(point.x()-eyeOffset.x,workY,point.z()-eyeOffset.z));
        }
        boolean rangeOnly=session.usesAirProtocol(repairTarget,wanted);
        var click=session.clickTest(repairTarget,wanted);
        repairSearch.tick((from,to)->{
            if(rejectedExit(from,to))return false;
            boolean clear=session.flight.clearPath(ghast,from,to);if(!session.flight.pathLoaded())repairUnloaded=true;return clear;
        },stand->{
            if(!MC.level.hasChunkAt(BlockPos.containing(stand))){repairUnloaded=true;return false;}
            if(missedFaceTarget!=null && stand.distanceToSqr(missedFaceStand)<.4*.4)return false;
            var eye=stand.add(eyeOffset);if(eye.distanceToSqr(target)>reach*reach)return false;
            if(!placementClears(repairTarget,wanted,stand) || !click.test(eye))return false;
            double margin=GhastFlight.ARRIVAL_RADIUS;
            return missedFaceTarget==null || rangeOnly || click.test(eye.add(margin,0,0)) && click.test(eye.add(-margin,0,0))
                && click.test(eye.add(0,0,margin)) && click.test(eye.add(0,0,-margin));
        },(from,to)->{
            if(rejectedExit(from,to))return false;
            boolean clear=session.flight.clearEntry(ghast,to);if(!session.flight.pathLoaded())repairUnloaded=true;return clear;
        });
        session.status=(repairSearch.routing()?(session.retryingLayer?"规划补放路线":"规划同层余项路线"):"检查目标附近可交互位置")+" · 剩余 "+session.cells.current.size()+" 处";
        if(!repairSearch.done())return true;
        if(repairSearch.reused())session.recordLocal("retry_region_reused",Map.of("position",repairTarget.toShortString(),"nodes",repairSearch.visited()));
        session.recordLocal("horizontal_retry_checked",Map.of("position",repairTarget.toShortString(),"height",workY,
            "outcome",repairSearch.outcome().name(),"ticks",repairSearch.ticks(),"visited",repairSearch.visited(),
            "candidates",repairSearch.candidates(),"interactionMode",rangeOnly?"range_printer":"native_click","stands",repairSearch.stands(),"unloaded",repairUnloaded,"afterLayerRetry",session.retryingLayer));
        if(repairSearch.result().isEmpty()&&repairUnloaded){
            repairSearch=null;session.waitForChunk("repair_area","等待补放区域区块加载");return true;
        }
        if(repairSearch.outcome()==GhastHorizontalRoute.Outcome.SCENE_CHANGED){
            repairSearch=null;session.status="目标附近发生变化，重新核对可放位置";
            if(session.age>200){var repaired=repairTarget;repairTarget=null;session.deferPlacement(repaired,"目标附近持续变化，延后复查");nextStop();}
            else session.faultEvent(LOCAL_RECOVER,"repair_scene_retry",Map.of("position",repairTarget.toShortString(),"ticks",session.age));
            return true;
        }
        var outcome=repairSearch.outcome();
        String reason=switch(outcome){
            case NO_VIEW->rangeOnly?"当前高度与距离内没有快速打印交互落点":"当前高度与距离内没有可见交互落点";
            case NO_CLEAR_STAND->"可见交互位置未通过乐魂与骑乘者净空检查";
            case START_BLOCKED->"当前位置无法连接到水平通道";
            case NODE_LIMIT,TIME_LIMIT->"补放搜索预算耗尽，未证实目标不可达";
            default->"可见交互落点与当前位置之间没有已核实的水平通道";
        };
        boolean noPath=outcome==GhastHorizontalRoute.Outcome.NO_PATH;
        boolean budget=outcome==GhastHorizontalRoute.Outcome.NODE_LIMIT||outcome==GhastHorizontalRoute.Outcome.TIME_LIMIT;
        boolean blocked=outcome==GhastHorizontalRoute.Outcome.START_BLOCKED;
        if(session.retryingLayer && !repairUnloaded && rejectedHeadings.isEmpty() && (noPath || budget))retryRegion=repairSearch;
        if((noPath || budget && session.retryingLayer) && session.liveTarget==null && !repairTarget.equals(liftedDepartureTarget)){
            for(var stand:repairSearch.nearestStands(ghast.position(),p->session.flight.clearLanding(ghast,p))){
                if(!click.test(stand.add(eyeOffset)) || !placementClears(repairTarget,wanted,stand))continue;
                var crossing=bypass.over(stand);
                if(crossing.isEmpty())continue;
                retryRegion=null;liftedDepartureTarget=repairTarget;liftingDeparture=true;repairSearch=null;retryTarget=null;
                session.recordLocal("repair_over_obstacle",Map.of("position",repairTarget.toShortString(),"height",crossing.getFirst().y));
                session.flight.route(crossing);return true;
            }
        }
        var points=repairSearch.result();var repaired=repairTarget;repairTarget=null;repairSearch=null;
        if(points.isEmpty()){
            if(session.retryingLayer && !rangeOnly && outcome==GhastHorizontalRoute.Outcome.NO_VIEW && lowerRetryView(repaired,eyeOffset.y))return true;
            if(blocked || (budget || noPath)
                    && blockedDeparture!=null && ghast.position().distanceToSqr(blockedDeparture)<.75*.75){
                if(liftDeparture(repaired))return true;
                parkBlockedDeparture(repaired);return true;
            }
            if(session.liveTarget!=null){nextStop();return true;}
            if(budget&&session.retryingLayer){session.cells.unverified(repaired,reason);
                session.faultEvent(CELL_DEFER,"repair_unverified",Map.of("target",repaired.toShortString(),"reason",reason));nextStop();return true;}
            session.deferPlacement(repaired,reason);nextStop();return true;
        }
        var first=points.getFirst();
        if(!session.flight.clearPath(ghast,ghast.position(),first) && !session.flight.clearEntry(ghast,first)){
            if(!session.flight.pathLoaded()){repairTarget=repaired;session.waitForChunk("repair_start","等待补放路线起点区块加载");return true;}
            if(!retryDeparture(repaired,first) && !liftDeparture(repaired))parkBlockedDeparture(repaired);
            return true;
        }
        session.flight.route(points);retryTarget=repaired;session.lastProgress=session.ticks;
        session.recordLocal("horizontal_retry_route",Map.of("position",repaired.toShortString(),"height",workY,"points",points.stream().map(Vec3::toString).toList(),"afterLayerRetry",session.retryingLayer));
        session.transition(effectiveContinuous()?"cruise":"fly",session.retryingLayer?"固定高度补放上一层缓存":"沿本层水平路线处理剩余正常铺放");if(effectiveContinuous())session.printer.print();return true;
    }
    void settle(String next,String reason) {
        session.printer.pause();session.flight.release();session.recordLocal("continuous_special_stop",Map.of("reason",reason,"next",next,"layer",session.layer,"stop",stop));
        if(next.equals("supply")){session.stock.back("supply");return;}
        session.transition("settle",reason+" · 先停稳");
    }
    boolean stationaryPlacement(Map.Entry<BlockPos,BlockState> target){
        return stationaryPlacement(target.getKey());
    }
    public boolean stationaryPlacement(BlockPos pos){
        return stationaryPlacement(pos,MC.level.getBlockState(pos));
    }
    private boolean stationaryPlacement(BlockPos pos,BlockState actual){
        var wanted=session.targetAt(pos);
        if(!session.mapArt() && wanted!=null && actual.is(wanted.getBlock())){
            if(session.executor.canAdjustMoving(wanted,actual))return false;
            // Loose layers and vines are replaceable, but topping them up still needs a precise click.
            if(GhastBuildTools.adjustmentItem(wanted,actual)!=null)return true;
        }
        return GhastPlacement.stationary(actual) || session.cells.placeAttempts.getOrDefault(pos,0)>0
            || session.retryingLayer || ((session.cells.missed.contains(pos) || session.finishingLayer)
                && (wanted==null || !session.usesAirProtocol(pos,wanted)));
    }
    // A ranged placement beside a support click can seal the only line of sight to that face.
    private boolean preserveClick(BlockPos pos,BlockState actual){
        if(session.mapArt() || session.retryingLayer || !effectiveContinuous() || !actual.canBeReplaced())return false;
        var wanted=session.targetAt(pos);
        if(wanted==null || !session.usesAirProtocol(pos,wanted))return false;
        for(var side:net.minecraft.core.Direction.Plane.HORIZONTAL){
            var p=pos.relative(side);var other=session.targetAt(p);
            if(other==null || GhastPlacement.support(other)==null || !session.onPass(p)
                    || session.freshIntent(p) || session.cells.placeAttempts.containsKey(p)
                    || !session.placeable(p,other) || session.usesAirProtocol(p,other)
                    || !MC.level.getBlockState(p).canBeReplaced()
                    || GhastPlacement.interactiveLanternSupport(MC.player,p,other) && !session.canClickFrom(p,other,MC.player.getEyePosition()))continue;
            if(session.stock.hasWorkMaterial(Map.entry(p,other),GhastInventory.counts(false)))return true;
        }
        return false;
    }
    boolean allowsPlacementMotion(BlockPos pos,BlockState actual){
        if(session.trapdoorCooling(session.targetAt(pos),actual) || preserveClick(pos,actual))return false;
        return !stationaryPlacement(pos,actual) || !(continuous && session.phase().equals("cruise")
            || session.phase().equals("print") && session.mount().getDeltaMovement().lengthSqr()>.0004);
    }
    double recoverCruiseSpeed(double wanted){
        if(cruiseLimitTick<0)cruiseLimit=wanted;
        else cruiseLimit=Math.min(wanted,cruiseLimit+.025*Math.max(0,session.ticks-cruiseLimitTick));
        cruiseLimitTick=session.ticks;
        return cruiseLimit;
    }
    void observePlacement(Item material){
        int dt=session.ticks-session.lastConfirmedTick;
        if(session.lastConfirmedTick>=0 && session.lastLocalWorkTick>=session.ticks-1 && dt>=0 && dt<=12){
            if(material==session.lastConfirmedMaterial)session.sameMaterialTicks=Math.clamp(.9*session.sameMaterialTicks+.1*dt,.3,4);
            else session.switchMaterialTicks=Math.clamp(.85*session.switchMaterialTicks+.15*dt,1,8);
        }
        session.lastConfirmedMaterial=material;session.lastConfirmedTick=session.ticks;
    }
    double cornerWorkRoom(LayerRoute.Point from,LayerRoute.Point bend,LayerRoute.Point onward,double radius){
        double room=LayerSweep.TURN_ZONE,length=bend.distance(onward);
        for(var p:workRoute.near(bend.x(),bend.z(),radius+LayerSweep.TURN_ZONE)){
            var state=session.cells.current.get(p);int owner=workRoute.owner(p);
            if(state==null || owner>stop || session.freshIntent(p))continue;
            var target=LayerWorkRoute.point(p);
            if(target.distance(bend)>radius+LayerSweep.TURN_ZONE)continue;
            var exit=LayerSweep.window(bend,onward,target,radius);
            boolean incoming=owner<=activeLeg && LayerSweep.window(from,bend,target,radius)!=null;
            if(!incoming && exit==null)continue;
            if(!MC.level.hasChunkAt(p))return 0;
            if(session.plan.matchesAt(p,state,MC.level.getBlockState(p)))continue;
            if(incoming && (exit==null || stationaryPlacement(p)))return 0;
            // Work that stays in reach after the turn has a later placement window on the straight.
            if(exit!=null && exit.leave()*length<=LayerSweep.TURN_ZONE)
                room=Math.min(room,Math.max(0,radius-LayerSweep.segmentGap(target,bend,onward)));
        }
        return room;
    }
    void cruise(GhastEquipment equipment) {
        if(!equipment.driver()) {
            if(GhastBuilder.onBack()){settle("arm","交互触发下鞍");return;}
            throw new IllegalStateException("连续施工时失去绑定乐魂驾驶位");
        }
        if(!session.mountId.equals(equipment.mount()))throw new IllegalStateException("连续施工坐骑发生变化");
        if(session.ticks%5==0)session.prune();
        if(session.liveTarget!=null && !session.cells.current.containsKey(session.liveTarget) && !continueLocalRepair()){nextStop();return;}
        if((session.retryingLayer||session.finishingLayer) && retryTarget!=null && !session.cells.current.containsKey(retryTarget)){
            retryTarget=null;var eye=MC.player.getEyePosition();double reach=MC.player.blockInteractionRange()-.35;var loose=GhastInventory.counts(false);
            boolean local=session.nearby(eye,null,reach).anyMatch(e->eye.distanceTo(Vec3.atCenterOf(e.getKey()))<reach && session.placeable(e.getKey(),e.getValue())
                && !session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && session.stock.hasWorkMaterial(e,loose)
                && session.canClickFrom(e.getKey(),e.getValue(),eye));
            if(local && !session.flight.movingBetweenStops()){session.lastProgress=session.ticks;session.transition("print","在已核实工位继续处理附近余项");session.printer.print();return;}
            session.printer.pause();session.flight.coast();nextStop();return;
        }
        if(session.cells.current.isEmpty()) {
            if(BuildTime.now()-session.lastPlace<300){session.flight.coast();return;}
            session.printer.pause();session.flight.coast();session.transition("choose",session.plan.zoned()?"本区已确认完成，核对同层剩余分区":"本层已确认完成，继续上一层");return;
        }
        if(session.stock.awaitingConfirmation()){
            session.printer.pause();session.flight.coast();session.transition("confirm","最后一批已放置，等待服务端确认后继续");return;
        }
        if(!session.stock.hasPlaceableTarget()){
            session.printer.pause();session.flight.coast();session.transition("choose","剩余位置当前不可施工，重新核对支撑与放置条件");return;
        }
        double reach=MC.player.blockInteractionRange()-.25;var eye=MC.player.getEyePosition();
        var loose=GhastInventory.counts(false);
        if(session.stock.dueRefill(eye,reach,loose))return;
        if(!session.stock.hasLayerMaterial(loose)){
            if(session.hasSelectedBatch()){session.printer.pause();session.flight.coast();session.transition("choose","本批材料暂不可用，停在原处核对");return;}
            settle("supply","本批用料已用完，从云仓批量补充后续材料");return;
        }
        if(!GhastFlight.printHeight(session.mount().getY(),workY)) {
            if(session.flight.glide(session.mount(),.25))nextStop();
            return;
        }
        if(raiseForPlacement(equipment)){
            return;
        }
        var goal=session.flight.goal();var eyeOffset=eye.subtract(session.mount().position());
        var eyeAtGoal=goal==null?eye:goal.add(eyeOffset);
        if(session.liveTarget==null && activeLeg>=0 && workRoute!=null && !session.flight.movingBetweenStops()){
            var from=eyePoint();var end=new LayerRoute.Point(eyeAtGoal.x,eyeAtGoal.z);
            double r=radiusAt(session.mount().getY());
            // Detect a lost window even if acceleration, a bend or a clearance raise changed the actual pass.
            // A full check also catches a delayed echo, a clearance raise or a mount position correction.
            var positions=session.ticks%5==0?workRoute.batches.get(activeLeg):workRoute.near(from.x(),from.z(),reach+2);
            for(var p:positions){
                if(workRoute.owner(p)!=activeLeg || !session.cells.current.containsKey(p))continue;
                var target=LayerWorkRoute.point(p);
                boolean passed=(target.x()-from.x())*(end.x()-from.x())+(target.z()-from.z())*(end.z()-from.z())<0;
                if(passed && r>0 && LayerSweep.window(from,end,target,r)==null)session.cells.missed.add(p);
            }
            if(planMissed(true))return;
        }
        var ready=session.nearby(eye,eyeAtGoal,reach).filter(e->eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
                || eyeAtGoal.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach)
            .filter(e->session.placeable(e.getKey(),e.getValue())
                && !session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && session.stock.hasWorkMaterial(e,loose)).toList();
        var moving=ready.stream().filter(e->!session.freshIntent(e.getKey()) && !stationaryPlacement(e)
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach).toList();
        boolean refillStop=!session.hasSelectedBatch() && session.stock.refillLeg>=0 && activeLeg==session.stock.refillLeg && session.plannedShortage!=null && session.cells.current.containsKey(session.plannedShortage);
        boolean stopAtGoal=!session.flight.movingBetweenStops() && (session.liveTarget!=null && stationaryPlacement(session.liveTarget) || refillStop || GhastFlight.workAtGoal(goal,eyeOffset,
            ready.stream().filter(e->!session.freshIntent(e.getKey()) && stationaryPlacement(e) && toggleVisible(e,eyeAtGoal))
                .map(e->Vec3.atCenterOf(e.getKey())).toList(),reach));
        if(moving.isEmpty())session.localVisibleSince=0;else if(session.localVisibleSince==0)session.localVisibleSince=session.ticks;
        if(!moving.isEmpty() && session.ticks-Math.max(session.lastProgress,session.localVisibleSince)>40) {
            if(++session.continuousFailures>=3) {
                degradeCruise("continuous_failures");session.printer.pause();session.flight.coast();
                session.transition("choose","连续放置未获确认，改用定点工位");return;
            }
            session.faultEvent(LOCAL_RECOVER,"cruise_print_retry",Map.of("layer",session.layer,"attempt",session.continuousFailures));
            settle("print","放置未获确认，停稳重试");return;
        }
        var from=new LayerRoute.Point(eye.x,eye.z);var end=new LayerRoute.Point(eyeAtGoal.x,eyeAtGoal.z);
        LayerRoute.Point onward=null;
        var tail=session.flight.remainingWaypoints();
        if(!stopAtGoal && !tail.isEmpty()){
            var q=tail.getFirst().add(eyeOffset);
            if(Math.abs(q.y-eyeAtGoal.y)<.2)onward=new LayerRoute.Point(q.x,q.z);
        }else if(!stopAtGoal && session.liveTarget==null && activeLeg>=0 && stop<route.size()
                && workRoute.raised.get(activeLeg).equals(workRoute.raised.get(stop)))onward=route.get(stop);
        // Use the actual remaining interaction window, including a turn or a reduced flight-height radius.
        record Deadline(BlockPos pos,Item item,double distance,double behind){}
        double length=from.distance(end);
        var deadlines=new ArrayList<Deadline>();
        for(var e:moving){
            var p=e.getKey();
            // An in-place toggle is serviced by the companion this tick, outside the material queue.
            if(session.executor.canAdjustMoving(e.getValue(),MC.level.getBlockState(p)) || preserveClick(p,MC.level.getBlockState(p)))continue;
            double radius=LayerSweep.radius(reach,eye.y-p.getY()-.5,0);
            double distance=LayerSweep.untilExit(from,end,onward,LayerWorkRoute.point(p),radius);
            if(Double.isFinite(distance)){
                var cell=LayerWorkRoute.point(p);
                double behind=length<.001 || radius<=0?0:Math.clamp(((from.x()-cell.x())*(end.x()-from.x())
                    +(from.z()-cell.z())*(end.z()-from.z()))/(length*radius),0,1);
                deadlines.add(new Deadline(p,e.getValue().getBlock().asItem(),distance,behind));
            }
        }
        deadlines.sort(Comparator.comparingDouble(Deadline::distance));
        double velocity=session.mount().getDeltaMovement().horizontalDistance();
        boolean edgeBacklog=!deadlines.isEmpty() && deadlines.getFirst().distance()<=2*velocity;
        double vertical=moving.stream().mapToDouble(e->Math.abs(eye.y-e.getKey().getY()-.5)).max().orElse(0);
        double speed=GhastBuilder.cruiseSpeed(reach,vertical,moving.size(),edgeBacklog);
        session.priorityTarget=null;
        if(moving.isEmpty()){
            if(session.lastLocalWorkTick<session.ticks-1)session.lastConfirmedTick=-1;
        }else session.lastLocalWorkTick=session.ticks;
        var materials=new HashSet<Item>();materials.add(MC.player.getMainHandItem().getItem());
        double service=0,rearLoad=0;
        for(var deadline:deadlines){
            service+=session.sameMaterialTicks;
            if(materials.add(deadline.item()))service+=Math.max(0,session.switchMaterialTicks-session.sameMaterialTicks);
            rearLoad+=deadline.behind();
            double waiting=moving.size()>1?Math.clamp(session.ticks-Math.max(session.localVisibleSince,Math.max(session.lastProgress,session.lastConfirmedTick))-3,0,3):0;
            double budget=2+service+.35*rearLoad+waiting;
            // Released input still coasts. Reserve the distance lost while the printer services this prefix.
            double drift=velocity*(1-Math.pow(.91,Math.min(10,budget)))/.09;
            double allowed=Math.max(0,deadline.distance()-drift)/budget;
            if(allowed<speed || edgeBacklog){session.priorityTarget=deadlines.getFirst().pos();speed=Math.min(speed,allowed);}
        }
        if(goal!=null && onward!=null && !stopAtGoal && session.liveTarget==null && activeLeg>=0 && !session.flight.movingBetweenStops()){
            var start=activeLeg==0?workRoute.start:route.get(activeLeg-1);
            double angle=LayerSweep.turn(start,route.get(activeLeg),onward),distance=session.mount().position().distanceTo(goal);
            if(angle>1e-6 && distance<=LayerSweep.TURN_ZONE){
                double r=radiusAt(session.mount().getY());
                double room=r<=0?0:cornerWorkRoom(from,end,onward,r);
                var exit=new Vec3(onward.x()-eyeOffset.x,goal.y,onward.z()-eyeOffset.z);
                room=session.flight.turnRoom(session.mount(),goal,exit,room);
                speed=Math.min(speed,LayerSweep.turnSpeed(angle,distance,velocity,room));
                if(session.priorityTarget==null && speed>0 && distance>0 && distance<=LayerSweep.turnLead(angle,velocity,room,end.distance(onward))
                        && session.flight.clearPath(session.mount(),session.mount().position(),exit)){
                    nextStop(goal);return;
                }
            }
        }
        // Pending clicks need no further service, but a predicted change alone must not release the rear deadline.
        if(speed>cruiseLimit && cruiseLimitTick==session.ticks-1 && length>0){
            for(var p:session.cells.intentTick.keySet())if(session.freshIntent(p) && session.cells.current.containsKey(p) && eye.distanceToSqr(Vec3.atCenterOf(p))<reach*reach
                    && (p.getX()+.5-eye.x)*(end.x()-from.x())+(p.getZ()+.5-eye.z)*(end.z()-from.z())<0){
                speed=cruiseLimit;break;
            }
        }
        speed=recoverCruiseSpeed(speed);
        boolean empty=moving.isEmpty() && session.priorityTarget==null && session.liveTarget==null
            && !stopAtGoal && session.ticks-session.lastLocalWorkTick>3 && activeLeg>=0 && workRoute!=null
            && workRoute.batches.get(activeLeg).stream().noneMatch(session.cells.current::containsKey);
        if(session.flight.glide(session.mount(),speed,stopAtGoal,empty)) {
            if(stopAtGoal){
                if(session.stock.refillAtStop(loose))return;
                session.recordLocal("planned_native_stop",Map.of("layer",session.layer,"stop",stop,
                    "targets",ready.stream().filter(this::stationaryPlacement).map(e->e.getKey().toShortString()).toList()));
                // glide(stopAtGoal=true) already verified five stable ticks and the coasting endpoint.
                session.lastProgress=session.ticks;
                session.transition("print","已停稳，处理修正或补放");session.printer.print();
            }
            else if(!session.stock.refillAtStop(loose))nextStop();
        }
    }
    void print(GhastEquipment equipment) {
        if((!equipment.driver() && !GhastBuilder.onBack()) || !session.mountId.equals(equipment.mount()))throw new IllegalStateException("打印时失去绑定乐魂驾驶位或背顶");
        if(raiseForPlacement(equipment))return;
        if(GhastBuilder.onBack() && session.age==1)session.recordLocal("printing_on_back",Map.of("reason","打印输入触发下鞍，按工位继续"));
        if(session.ticks%5!=0)return;
        session.prune();
        if(session.cells.current.isEmpty()) {
            if(BuildTime.now()-session.lastPlace<300)return;
            session.printer.pause();session.transition("choose","本层缺块已清零");return;
        }
        if(session.mining())return;
        if(session.stock.awaitingConfirmation()){
            session.printer.pause();session.flight.coast();session.transition("confirm","最后一批已放置，等待服务端确认后继续");return;
        }
        double reach=MC.player.blockInteractionRange()-.25;
        var eye=MC.player.getEyePosition();
        var nearby=session.nearby(eye,null,reach).filter(e->session.placeable(e.getKey(),e.getValue())
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
            && !session.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))).toList();
        var local=nearby.stream().filter(entry->!preserveClick(entry.getKey(),MC.level.getBlockState(entry.getKey())) && toggleVisible(entry,eye)).toList();
        var loose=GhastInventory.counts(false);
        if(session.stock.dueRefill(MC.player.getEyePosition(),reach,loose))return;
        if(local.isEmpty()){
            if(session.cells.pendingEvidence.stream().anyMatch(session::freshIntent))return;
            if(!nearby.isEmpty())session.recordLocal("print_no_click_face",Map.of("eye",eye.toString(),"targets",nearby.stream().limit(8).map(entry->entry.getKey().toShortString()).toList()));
        }
        // A parked mount may settle just outside a usable face even when its planned stand was valid.
        var wanted=retryTarget==null?null:session.cells.current.get(retryTarget);
        if(!session.emtBackend() && wanted!=null && !retryTarget.equals(missedFaceTarget) && !session.freshIntent(retryTarget)
                && MC.level.getBlockState(retryTarget).canBeReplaced() && !session.usesAirProtocol(retryTarget,wanted)
                && session.stock.hasWorkMaterial(Map.entry(retryTarget,wanted),loose) && !session.canClickFrom(retryTarget,wanted,eye)){
            missedFaceTarget=repairTarget=retryTarget;missedFaceStand=session.mount().position();retryTarget=null;repairSearch=null;
            session.printer.pause();session.flight.coast();session.transition("fly","停稳后放置面受遮挡，换到相邻可用工位");return;
        }
        if(session.liveTarget!=null && (!session.cells.current.containsKey(session.liveTarget)||local.stream().noneMatch(e->e.getKey().equals(session.liveTarget))) && !continueLocalRepair()){
            moveAfterPrint(equipment);return;
        }
        if(!local.isEmpty() && local.stream().noneMatch(e->session.stock.hasWorkMaterial(e,loose))){
            if(session.stock.hasLayerMaterial(loose)){moveAfterPrint(equipment);return;}
            if(session.hasSelectedBatch()){session.printer.pause();session.transition("choose","本批缺料位置合并到下次取货");return;}
            session.stock.supply=null;session.stock.back("supply");return;
        }
        if(local.isEmpty()){moveAfterPrint(equipment);return;}
        if(session.ticks-session.lastProgress>80) {
            session.recordLocal("print_stalled",Map.of("layer",session.layer,"localRemaining",local.size(),"targets",local.stream().map(e->e.getKey().toShortString()).toList(),
                "details",local.stream().limit(8).map(e->Map.of("position",e.getKey().toShortString(),"wanted",e.getValue().toString(),
                    "actual",MC.level.getBlockState(e.getKey()).toString(),"hasMaterial",session.stock.hasWorkMaterial(e,loose),
                    "hasSupport",GhastProjectionPlan.hasSupport(MC.level,e.getKey(),e.getValue()),
                    "attempts",session.cells.placeAttempts.getOrDefault(e.getKey(),0),"nativePlacement",!session.usesAirProtocol(e.getKey(),e.getValue()))).toList()));
            // A stalled stand does not prove every nearby target failed placement.
            // Keep untried blocks available at the next stand; route and per-block limits remain authoritative.
            // A failed special stop must advance, rather than resume and immediately stop at the same target.

            moveAfterPrint(equipment);
        }
    }
    boolean toggleVisible(Map.Entry<BlockPos,BlockState> e,Vec3 eye){
        if(session.emtBackend()){
            var actual=MC.level.getBlockState(e.getKey());var wanted=e.getValue();
            if(!actual.is(wanted.getBlock()) || GhastBuildTools.adjustmentItem(wanted,actual)!=Items.AIR)return true;
        }
        return session.canClickFrom(e.getKey(),e.getValue(),eye);
    }
    boolean raiseForPlacement(GhastEquipment equipment) {
        if(session.retryingLayer)return false;
        var ghast=session.mount();var body=ghast.getBoundingBox().inflate(.05);var rider=session.flight.riderSpace(ghast).inflate(.03);
        var blocked=new ArrayList<BlockPos>();
        var min=BlockPos.containing(Math.min(body.minX,rider.minX),session.layer,Math.min(body.minZ,rider.minZ));
        var max=BlockPos.containing(Math.max(body.maxX,rider.maxX),session.layer,Math.max(body.maxZ,rider.maxZ));
        for(var p:BlockPos.betweenClosed(min,max)) {
            var wanted=session.cells.current.get(p);if(wanted==null || !session.onPass(p) || !session.placeable(p,wanted) || session.plan.matchesAt(p,wanted,MC.level.getBlockState(p)))continue;
            var shape=wanted.getCollisionShape(session.plan.projectedWorld(),p).move(p.getX(),p.getY(),p.getZ());
            boolean intersects=shape.toAabbs().stream().anyMatch(box->body.intersects(box)||rider.intersects(box));
            if(wanted.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                    && wanted.getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                var upper=new net.minecraft.world.phys.AABB(p.above());intersects|=body.intersects(upper)||rider.intersects(upper);
            }
            if(intersects)blocked.add(p.immutable());
        }
        if(blocked.isEmpty())return false;
        session.printer.pause();session.flight.release();
        if(!equipment.driver()){session.transition("arm","回到驾驶位，让开待放方块");return true;}
        if(++clearanceRaises>2){
            for(var pos:blocked)session.deferPlacement(pos,"坐骑与骑手空间持续遮挡该位置");
            clearanceRaises=0;
            session.faultEvent(CELL_DEFER,"placement_clearance_deferred",Map.of("layer",session.layer,"positions",blocked.stream().map(BlockPos::toShortString).toList()));
            nextStop();return true;
        }
        double raised=Math.max(workY,ghast.getY()+.65);
        if(radiusAt(raised)<=.1 && effectiveContinuous() && session.liveTarget==null){
            session.liveTarget=repairTarget=blocked.getFirst();retryTarget=null;repairSearch=null;if(activeLeg>=0)stop=activeLeg;
            workY=ghast.getY();session.transition("fly","改从侧面放置，保留可交互高度");return true;
        }
        if(!session.flight.clearPath(ghast,ghast.position(),new Vec3(ghast.getX(),raised,ghast.getZ())))
            throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"局部抬高时骑手或坐骑的上方净空不足");
        workY=raised;
        session.faultEvent(LOCAL_RECOVER,"placement_clearance_raise",Map.of("layer",session.layer,"stop",stop,"attempt",clearanceRaises,"mountY",ghast.getY(),
            "targetY",workY,"blocked",blocked.stream().map(BlockPos::toShortString).toList()));
        session.flight.target(new Vec3(ghast.getX(),workY,ghast.getZ()));session.transition("fly","先抬高乐魂，让开待放方块");return true;
    }
    void moveAfterPrint(GhastEquipment equipment) {
        session.printer.pause();
        if(equipment.driver())nextStop();
        else session.transition("arm","本工位完成，回驾驶位移动");
    }
    void fly(GhastEquipment equipment) {
        if(!equipment.driver() || !session.mountId.equals(equipment.mount()))throw new IllegalStateException("飞行时失去绑定乐魂驾驶位");
        if(repairTarget!=null && (!session.chunkWait.isEmpty() || !MC.level.hasChunkAt(repairTarget)) && prepareRepairRoute())return;
        if(!session.stock.hasLayerMaterial(GhastInventory.counts(false))){
            session.printer.pause();session.flight.coast();session.transition("choose","当前工位没有可执行的放置操作，先核对材料与回执");return;
        }
        if(checkingStops){checkingStops=false;nextStop();return;}
        if(prepareRepairRoute())return;
        if(session.flight.move(session.mount())) {
            session.flight.release();
            if(session.enteringLayer){session.enteringLayer=false;failedEntryColumns.clear();nextStop();return;}
            if(raiseForPlacement(equipment))return;
            session.lastProgress=session.ticks;session.transition("print","在工位范围打印");session.printer.print();
        }
    }
    void settleAtSite(GhastEquipment equipment) {
        session.printer.pause();session.flight.coast();
        if((!equipment.driver() && !GhastBuilder.onBack()) || !session.mountId.equals(equipment.mount()))throw new IllegalStateException("停稳时失去绑定乐魂");
        if(session.mount().getDeltaMovement().lengthSqr()>1e-8){session.stable=0;session.localTimeout(200,"乐魂未能停稳，已暂停",false);return;}
        if(++session.stable<3)return;
        if(!session.stock.hasLayerMaterial(GhastInventory.counts(false))){session.transition("choose","停稳后重新核对材料");return;}
        session.lastProgress=session.ticks;session.transition("print","停稳后处理放置或状态修正");session.printer.print();
    }
    void waitForRest(GhastEquipment equipment) {
        session.flight.release();
        if(!equipment.driver() || !equipment.harness() || !session.mountId.equals(equipment.mount()))throw new IllegalStateException("等待停稳时失去绑定乐魂驾驶位");
        if(session.age<40 || session.mount().getDeltaMovement().lengthSqr()>.001225){session.stable=0;session.localTimeout(200,"乐魂未能在受控等待内停稳",false);return;}
        if(++session.stable>=5)session.transition("arm","乐魂已停稳，重新规划当前层工位");
    }
}
