package dev.cloudflight.building;

import java.util.*;
import net.minecraft.world.item.Item;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.GhastBuilder.nativePlacement;
import static dev.cloudflight.building.GhastBuilder.onBack;

final class MapArtSession {
    private static final Minecraft MC=Minecraft.getInstance();
    private final GhastBuilder run;
    private Vec3 stripStand;
    private int stripTry,stripSince;
    private boolean stripPrinting,provenAir,airProbeRejected;
    private BlockPos airProbe;
    private long nextMapIntentSample,nextMapPacketSample;

    MapArtSession(GhastBuilder run){this.run=run;}
    boolean active(){return run.plan!=null && run.plan.map!=null;}
    MapArtWork beforeScan(GhastBuildJournal journal){
        var previous=active()?run.plan.map:null;if(previous!=null && journal!=null)journal.mapProgress(previous.progress);return previous;
    }
    record Progress(long total,long remaining,long retained,String location){}
    Progress progress(){
        if(!active() || run.plan.map.progress==null)return null;
        var map=run.plan.map;return new Progress(map.total(),map.remaining(),map.progress.retained(),map.location());
    }
    long total(long ordinary){return active()?run.plan.map.total():ordinary;}
    void flush(GhastBuildJournal journal){if(active() && run.plan.map.progress!=null)journal.flushMapProgress(run.plan.map.progress);}
    boolean travelling(){return stripStand!=null;}
    boolean printing(){return active() && stripPrinting;}
    long confirmed(long ordinary){return active() && run.plan.map.progress!=null?run.plan.map.progress.confirmed():ordinary;}
    void scanned(boolean repair){
        var map=run.plan.map;if(repair)map.progress.reopen();map.advance();run.cells.beginStrip(Map.of());
        stripStand=null;stripTry=0;stripPrinting=false;airProbe=null;
        if(map.finished())run.complete();else run.stock.back("preflight");
    }
    boolean checkpoint(Map<String,Object> state,GhastBuildJournal journal){
        if(!active() || run.plan.map.progress==null)return false;
        var map=run.plan.map;state.put("remainingBlocks",map.remaining());state.put("confirmed",map.progress.confirmed());
        state.put("mapCursor",map.progress.cursor);journal.mapProgress(map.progress);return true;
    }
    boolean chunk(int x,int z){
        if(!active())return false;
        if(run.plan.map.progress!=null)run.plan.map.chunk(MC.level,x,z);
        for(var pos:List.copyOf(run.cells.current.keySet()))if((pos.getX()>>4)==x && (pos.getZ()>>4)==z)echo(pos,MC.level.getBlockState(pos));
        return true;
    }
    Map<BlockPos,BlockState> window(){return run.plan.map.window(MC.level,128,false,0,0,false);}
    Map<Item,Long> demand(){return run.stock.layerDemand(window());}
    Map<Item,Long> windowDemand(){
        int slots=Math.max(1,GhastMaterialWindow.receiptSlots(GhastInventory.workingSlots(run.plan.buildItems())));
        var demand=demand();var result=new LinkedHashMap<Item,Long>();
        GhastWorkBatch.plan(demand,demand,slots,item->item.getDefaultInstance().getMaxStackSize()).forEach((item,count)->result.put(item,count.longValue()));return result;
    }
    boolean sampleIntent(int attempt){
        if(!active())return true;
        if(attempt!=8 && run.ticks<nextMapIntentSample)return false;
        nextMapIntentSample=run.ticks+100;return true;
    }
    boolean samplePacket(long now){
        if(!active())return true;
        if(now<nextMapPacketSample)return false;
        nextMapPacketSample=now+5000;return true;
    }
    boolean canAttempt(BlockPos pos,BlockState wanted,BlockState actual){
        return !actual.canBeReplaced() || !needsMapFace(pos,wanted) || realFace(pos)!=null;
    }
    void attempted(BlockPos pos){
        run.plan.map.attempted(pos);
        if(!provenAir && !airProbeRejected && run.motion.continuous && airProbe==null && noNeighbor(pos))airProbe=pos.immutable();
    }
    boolean allowed(BlockPos pos,BlockState wanted,boolean printingStrip){
        if(!active())return true;
        var shape=wanted.getCollisionShape(run.plan.projectedWorld(),pos).move(pos.getX(),pos.getY(),pos.getZ());
        var mount=run.mount();
        if(shape.toAabbs().stream().anyMatch(box->mount.getBoundingBox().intersects(box)||run.flight.riderSpace(mount).intersects(box)))return false;
        return !printingStrip || !needsMapFace(pos,wanted) || !MC.level.getBlockState(pos).canBeReplaced() || realFace(pos)!=null;
    }
    boolean rejectProbe(BlockPos pos){
        if(!pos.equals(airProbe) || provenAir)return false;
        airProbe=null;airProbeRejected=true;return true;
    }
    boolean retain(BlockPos pos,String reason){
        if(!active())return false;
        rejectProbe(pos);run.plan.map.retain(pos);run.cells.retire(pos);
        run.faultEvent(BuildFaultLevel.CELL_DEFER,"map_target_retained",Map.of("position",pos.toShortString(),"reason",reason));return true;
    }
    boolean echo(BlockPos pos,BlockState state){
        if(!active())return false;
        run.plan.map.echo(pos,state);var expected=run.plan.wantedAt(pos);if(expected==null)return true;
        boolean matches=run.plan.matchesAt(pos,expected,state);
        if(pos.equals(airProbe)){provenAir=matches;airProbeRejected=!matches;airProbe=null;}
        if(run.cells.current.containsKey(pos)){
            run.cells.echoed.put(pos.immutable(),state);
            run.cells.observeProtocolReceipt(pos,expected,state,matches,3);
        }
        return true;
    }
    void blocked(Throwable failure){
        stripTry++;stripStand=null;stripPrinting=false;run.printer.pause();run.flight.coast();
        run.faultEvent(BuildFaultLevel.LOCAL_RECOVER,"strip_flight_blocked",Map.of("attempt",stripTry,"reason",failure.getMessage()));
    }
    void strip(){
        var gear=GhastEquipment.read(MC.player);var ghast=run.mount();var map=run.plan.map;
        if(!gear.driver()||!run.mountId.equals(gear.mount())){
            stripPrinting=false;run.printer.pause();run.flight.coast();
            if(onBack()){run.transition("arm","回到地图画驾驶位");return;}
            throw new IllegalStateException("地图画施工时失去绑定乐魂驾驶位");
        }
        double reach=MC.player.blockInteractionRange()-.3;
        var eyeOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(run.cells.current.isEmpty()){
            stripPrinting=false;map.advance();
            if(map.finished()){run.complete();return;}
            var segment=map.window(MC.level,64,true,reach,eyeOffset.y,true);
            if(segment.isEmpty()){run.printer.pause();run.flight.coast();map.advance();return;}
            run.cells.beginStrip(segment);run.plan.window(segment);stripTry=0;stripSince=run.ticks;
            run.layer=run.cells.current.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();run.printer.layer(run.layer);
            stripStand=null;
            for(var entry:segment.entrySet()){
                var pos=entry.getKey();if(!MC.level.hasChunkAt(pos))continue;
                var actual=MC.level.getBlockState(pos);if(run.plan.matchesAt(pos,entry.getValue(),actual))continue;
                var reason=run.plan.manualPlacementReason(pos,entry.getValue(),actual);
                if(reason!=null)run.deferUnchanged(pos,reason);
            }
            if(run.cells.current.isEmpty())return;
        }
        if(run.ticks%4==0){
            int count=0;var matched=new TreeMap<Integer,List<Integer>>();var placed=new LinkedHashMap<String,Long>();
            for(var e:List.copyOf(run.cells.current.entrySet())){
                var p=e.getKey();
                if(run.cells.echoed.containsKey(p)&&run.plan.matchesAt(p,e.getValue(),run.cells.echoed.get(p))&&MC.level.hasChunkAt(p)&&run.plan.matchesAt(p,e.getValue(),MC.level.getBlockState(p))){
                    map.echo(p,run.cells.echoed.get(p));stripSince=run.ticks;count++;
                    matched.computeIfAbsent(p.getY(),k->new ArrayList<>()).add(map.bit(p));
                    if(run.cells.placeAttempts.containsKey(p))placed.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock()).toString(),1L,Long::sum);
                    run.cells.confirmCell(p);
                }
            }
            if(!matched.isEmpty())run.recordLocal("blocks_confirmed",Map.of("layer",run.layer,"mapPositions",matched,"count",count,"remaining",run.cells.current.size(),"total",map.progress.confirmed(),"placed",placed.values().stream().mapToLong(Long::longValue).sum(),"items",placed));
            if(run.cells.current.isEmpty()){stripPrinting=false;run.printer.pause();run.flight.coast();map.advance();run.pauseAtBatchEnd();return;}
        }
        var first=run.cells.current.keySet().iterator().next();
        if(stripStand==null){
            var center=MapArtWork.center(run.cells.current.keySet());
            // A local lateral or lower stand can expose the underside of the glass on a descending edge.
            double below=-eyeOffset.y-1.55;
            double[][] offsets={{0,0,0},{1.8,0,0},{-1.8,0,0},{0,0,1.8},{0,0,-1.8},{2.1,below,0},{-2.1,below,0},{0,below,2.1},{0,below,-2.1}};
            while(stripTry<offsets.length){
                var off=offsets[stripTry];var dest=center.add(off[0],off[1],off[2]);
                if(!MC.level.hasChunkAt(first) || !MC.level.hasChunkAt(BlockPos.containing(dest))){stripStand=dest;break;}
                if(run.flight.clearPath(ghast,dest,dest) && (stripTry==0 || run.cells.current.keySet().stream().anyMatch(p->Vec3.atCenterOf(p).distanceTo(dest.add(eyeOffset))<reach))){stripStand=dest;break;}
                stripTry++;
            }
            if(stripStand==null){
                run.flight.coast();run.printer.pause();stripPrinting=false;
                if(!run.flight.pathLoaded()){run.status="等待地图画工位区块加载";return;}
                if(run.cells.current.keySet().stream().allMatch(this::noNeighbor) && (!run.motion.continuous || !provenAir)){
                    throw new IllegalStateException("地图画本段缺少可借用的支撑面，请在 "+first.toShortString()+" 相邻处提供起笔支撑后继续");
                }
                for(var p:List.copyOf(run.cells.current.keySet()))run.deferPlacement(p,"本段候选工位均受阻");map.advance();return;
            }
            if(run.motion.continuous)run.flight.continueTo(stripStand);else run.flight.target(stripStand);stripSince=run.ticks;
        }
        var loose=GhastInventory.counts(false);
        if(run.cells.current.entrySet().stream().anyMatch(e->!run.plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))&&!run.stock.hasWorkMaterial(e,loose))){
            if(GhastInventory.emptySlots()>0 || !run.stock.hasLayerMaterial(loose)){
                stripPrinting=false;run.printer.pause();run.flight.coast();
                var window=run.stock.windowDemand();if(!window.isEmpty()){stripStand=null;run.stock.back("supply");run.supplyWindow=window;return;}
            }
        }
        if(!MC.level.hasChunkAt(first)){
            stripPrinting=false;run.printer.pause();run.status="接近待勘测条带 · "+map.location();
            run.flight.move(ghast);return;
        }
        boolean inRange=MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(first))<reach*reach;
        stripPrinting=inRange && (run.motion.continuous||ghast.position().distanceTo(stripStand)<.3);
        if(stripPrinting)run.printer.print();else run.printer.pause();
        run.status=map.location()+" · 当前段剩 "+run.cells.current.size()+" 格";
        boolean at=run.flight.glide(ghast,inRange?.22:.34,true);
        if(!at){stripSince=run.ticks;return;}
        if(run.ticks-stripSince<65)return;
        // Predicted matches stay pending; they never turn into evidence on a change of stand.
        if(run.stock.awaitingConfirmation()){
            stripPrinting=false;run.printer.pause();run.status="等待地图画服务端回包 · "+map.location();
            if(run.ticks-stripSince>240)for(var p:List.copyOf(run.cells.current.keySet()))run.deferPlacement(p,"等待服务端区块或单格确认");
            return;
        }
        if(airProbe!=null && run.cells.current.containsKey(airProbe)){airProbe=null;airProbeRejected=true;}
        if((!run.motion.continuous||airProbeRejected) && run.cells.current.keySet().stream().allMatch(this::noNeighbor)){
            throw new IllegalStateException("地图画本段没有可借用的支撑面，请在 "+first.toShortString()+" 相邻处提供起笔支撑后继续");
        }
        stripTry++;stripStand=null;stripPrinting=false;run.printer.pause();
    }
    private boolean noNeighbor(BlockPos p){
        for(var side:Direction.values())if(!MC.level.hasChunkAt(p.relative(side))||!MC.level.getBlockState(p.relative(side)).canBeReplaced())return false;
        return true;
    }
    boolean needsMapFace(BlockPos p,BlockState wanted){
        if(!run.motion.continuous||airProbeRejected||nativePlacement(p,wanted))return true;
        return !provenAir && (!noNeighbor(p) || airProbe!=null&&!airProbe.equals(p));
    }
    Direction mapSupport(BlockPos pos){
        return active() && needsMapFace(pos,run.cells.current.getOrDefault(pos,Blocks.AIR.defaultBlockState()))?realFace(pos):null;
    }
    Direction realFace(BlockPos p){
        return realFace(p,MC.player.getEyePosition());
    }
    Direction realFace(BlockPos p,Vec3 eye){
        double reach=MC.player.blockInteractionRange()-.15;
        for(var side:Direction.values()){
            var support=p.relative(side);if(!MC.level.hasChunkAt(support)||MC.level.getBlockState(support).canBeReplaced())continue;
            var hit=Vec3.atCenterOf(p).add(side.getStepX()*.501,side.getStepY()*.501,side.getStepZ()*.501);
            if(eye.distanceTo(hit)>reach)continue;
            var ray=MC.level.clip(new net.minecraft.world.level.ClipContext(eye,hit,net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,MC.player));
            if(ray.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&ray.getBlockPos().equals(support)&&ray.getDirection()==side.getOpposite())return side;
        }
        return null;
    }
}
