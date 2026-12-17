package dev.cloudflight.building;

import static dev.cloudflight.building.GhastBuilder.MC;

import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.Vec3;

final class BuildZoneTransit {
    private static final double LEG=32, FRONTIER_BUFFER=1, MIN_PROGRESS=2;
    private static final int SEARCH_RADIUS=32, SEARCH_NODES=4096, SEARCH_TICKS=200;
    private final GhastBuilder session;
    private final Deque<Vec3> detour=new ArrayDeque<>();
    private Vec3 entry, leg, fallback;
    private Escape escape;
    private int seatSince, restSince, recoveries, searchAgain, tightExits;

    BuildZoneTransit(GhastBuilder session){this.session=session;}

    boolean needsLoadedApproach(Collection<BlockPos> work){
        var mount=session.mount();var from=mount.position();
        if(work.isEmpty()||session.activeZone.contains(BlockPos.containing(from)))return false;
        // The horizontal repair search starts inside the zone halo. A loaded edge cell
        // needs no detour to the centre when we can already enter its working plane.
        if(session.retryingLayer){
            var zone=session.activeZone;
            if(from.x<zone.minX()-4 || from.x>zone.maxX()+5 || from.z<zone.minZ()-4 || from.z>zone.maxZ()+5)return true;
            if(!session.flight.clearPath(mount,from,new Vec3(from.x,session.layer+1.3,from.z)))return true;
        }
        double height=Math.max(from.y,session.layer+1.3);
        var raised=new Vec3(from.x,height,from.z);
        var nearest=work.stream().map(pos->new Vec3(pos.getX()+.5,height,pos.getZ()+.5))
            .min(Comparator.comparingDouble(raised::distanceToSqr)).orElseThrow();
        return raised.distanceTo(nearest)>LEG || !session.flight.clearPath(mount,from,raised) || !session.flight.clearPath(mount,raised,nearest);
    }

    double distanceToZone(ZoneId zone){
        var from=session.mount().position();
        return Math.hypot(Math.clamp(from.x,zone.minX()+.5,zone.maxX()+.5)-from.x,
            Math.clamp(from.z,zone.minZ()+.5,zone.maxZ()+.5)-from.z);
    }
    void begin(){begin(null);}
    void begin(BlockPos work){
        var zone=session.activeZone;var from=session.mount().position();
        fallback=new Vec3(Math.clamp(from.x,zone.minX()+24.5,zone.maxX()-23.5),0,
            Math.clamp(from.z,zone.minZ()+24.5,zone.maxZ()-23.5));
        entry=work==null?fallback:new Vec3(Math.clamp(work.getX()+.5,zone.minX()+4.5,zone.maxX()-3.5),0,
            Math.clamp(work.getZ()+.5,zone.minZ()+4.5,zone.maxZ()-3.5));
        discardLeg();seatSince=restSince=-1;recoveries=searchAgain=tightExits=0;
        session.printer.pause();session.flight.release();
        session.transition("zone_transit","准备分段转场 · "+zone);
    }

    void tick(GhastEquipment equipment){
        var zone=session.activeZone;var mount=session.mount();var from=mount.position();
        if(!equipment.driver()){
            if(seatSince<0){seatSince=session.ticks;discardLeg();session.flight.release();}
            int elapsed=session.ticks-seatSince;
            if(elapsed>=160)throw new IllegalStateException("分区转场骑乘未获服务端确认 · "+zone);
            if(equipment.onBack() && elapsed%15==0)session.flight.mount(mount);
            return;
        }
        seatSince=-1;
        if(leg!=null){
            if(!session.flight.transitChunksLoaded(mount,leg)){discardLeg();waitForChunks(zone);return;}
            try{
                extendStraightLeg(mount,from);
                if(session.flight.glide(mount,.4,true)){
                    leg=null;recoveries=0;session.chunkWait="";
                }
            }catch(GhastRecovery.Transient failure){
                if(failure.cause!=GhastRecovery.Cause.CHUNK_UNLOADED)throw failure;
                waitForChunks(zone);
            }
            return;
        }
        if(mount.getDeltaMovement().lengthSqr()>.001225 || restSince>=0 && session.ticks-restSince<12){
            session.flight.coast();
            if(restSince<0)restSince=session.ticks;
            if(session.ticks-restSince>=80)throw new IllegalStateException("分区转场未能停稳，请检查通道 · "+zone);
            return;
        }
        restSince=-1;
        if(distance(from)<=.4){
            if(!session.plan.chunksReady(zone)){
                if(!useFallback())waitForChunks(zone);
                return;
            }
            session.flight.release();session.transition("choose","已安全到达分区，分区及相邻区块已加载 · "+zone);return;
        }
        double top=MC.level.getMinY()+MC.level.getHeight()-(session.flight.riderSpace(mount).maxY-from.y);
        if(from.y>=top)throw new IllegalStateException("乐魂高于分区转场安全高度，请先下降 · "+zone);
        double ceiling=Math.max(from.y,top-.5);
        double workY=Math.min(session.layer+1.3,ceiling);
        if(!detour.isEmpty()){
            advanceDetour(mount);return;
        }
        if(session.ticks<searchAgain){waitForChunks(zone);return;}
        if(escape==null){
            var goal=from.y<workY-GhastFlight.ARRIVAL_RADIUS?new Vec3(from.x,Math.min(workY,from.y+LEG),from.z)
                :from.add(new Vec3(entry.x-from.x,0,entry.z-from.z).scale(Math.min(1,LEG/distance(from))));
            if(session.flight.clearPath(mount,from,goal)){launch(mount,goal);return;}
            boolean unloaded=!session.flight.pathLoaded();
            var obstacle=unloaded?null:session.flight.pathObstacle(mount);
            var prefix=prefix(mount,from,goal);
            if(prefix!=null){launch(mount,prefix);return;}
            if(unloaded){waitForChunks(zone);return;}
            escape=new Escape(from,workY,ceiling,obstacle);
        }
        escape.tick(mount);
        if(escape.end!=null){
            detour.addAll(escape.route());escape=null;
            advanceDetour(mount);return;
        }
        if(!escape.done())return;
        if(useFallback())return;
        if(escape.unloaded){escape=null;searchAgain=session.ticks+5;waitForChunks(zone);return;}
        // Every swept edge includes the start. A wall inside the padding can reject even a step away.
        if(escape.expanded==1 && tightExits<3 && leaveTightStart(mount,from,ceiling))return;
        var pos=escape.obstacle;
        session.faultEvent(BuildFaultLevel.FATAL_PAUSE,"zone_transit_blocked",Map.of("zone",zone.toString(),"layer",session.layer,
            "x",pos.getX(),"y",pos.getY(),"z",pos.getZ(),"searchNodes",escape.expanded));
        throw new IllegalStateException("区间通道在 ("+pos.toShortString()+") 被已建方块阻挡 · 目标分区 "+zone+"。请清理净空后继续施工");
    }

    // A corner may not load the far halo on a short view distance, or it may be obstructed.
    private boolean useFallback(){
        if(entry.equals(fallback))return false;
        discardLeg();entry=fallback;searchAgain=0;
        return true;
    }

    private boolean leaveTightStart(HappyGhast mount,Vec3 from,double ceiling){
        if(session.flight.transitClearance(mount,from) || !session.flight.pathLoaded())return false;
        Vec3 exit=null;
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            if(x==0 && z==0)continue;
            var candidate=from.add(x,0,z);
            if((exit==null || distance(candidate)<distance(exit)) && session.flight.clearEntry(mount,candidate))
                exit=candidate;
        }
        if(exit==null){
            var up=from.add(0,1.5,0);
            if(up.y>ceiling || !session.flight.clearTransitLift(mount,up))return false;
            exit=up;
        }
        escape=null;
        session.recordLocal("zone_transit_escape",Map.of("from",coords(from),"to",coords(exit),"attempt",++tightExits));
        launch(mount,exit);
        return true;
    }

    boolean recover(Throwable failure){
        if(!GhastRecovery.flight(failure,recoveries))return false;
        discardLeg();restSince=session.ticks;session.flight.release();session.printer.pause();
        session.faultEvent(BuildFaultLevel.LOCAL_RECOVER,"flight_recovery_wait",Map.of("site","zone_transit","zone",session.activeZone.toString(),
            "attempt",++recoveries,"reason",failure.getMessage()));
        return true;
    }

    private double distance(Vec3 point){return Math.hypot(entry.x-point.x,entry.z-point.z);}
    private void discardLeg(){leg=null;escape=null;detour.clear();}
    private void advanceDetour(HappyGhast mount){
        var from=mount.position();
        while(!detour.isEmpty() && from.distanceTo(detour.getFirst())<=GhastFlight.ARRIVAL_RADIUS)detour.removeFirst();
        if(detour.isEmpty())return;
        var delta=detour.getFirst().subtract(from);double length=delta.length();
        var next=length<=LEG?detour.removeFirst():from.add(delta.scale(LEG/length));
        if(session.flight.clearPath(mount,from,next)){launch(mount,next);return;}
        detour.clear();
        if(!session.flight.pathLoaded()){waitForChunks(session.activeZone);return;}
        throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"分区转场绕行通道发生变化 · "+session.flight.pathObstacle(mount).toShortString());
    }
    private void waitForChunks(ZoneId zone){
        session.waitForChunk("zone_transit","等待分区 "+zone+" 区块加载超时");
        session.status="悬停等待分区区块加载 · "+zone;
    }
    // Move the braking point forward only inside a freshly verified straight corridor.
    private void extendStraightLeg(HappyGhast mount,Vec3 from){
        var ahead=leg.subtract(from);
        if(!detour.isEmpty() || Math.abs(ahead.y)>.15 || ahead.length()>7 || ahead.length()<1)return;
        var delta=new Vec3(entry.x-from.x,0,entry.z-from.z);
        if(delta.length()<=ahead.length()+MIN_PROGRESS || delta.normalize().dot(ahead.normalize())<.999)return;
        var next=from.add(delta.scale(Math.min(1,LEG/delta.length())));
        if(!session.flight.clearPath(mount,from,next))return;
        session.recordLocal("zone_transit_continued",Map.of("zone",session.activeZone.toString(),"position",coords(from)));
        launch(mount,next);
    }
    private void launch(HappyGhast mount,Vec3 target){
        leg=target;session.chunkWait="";session.status="分段转场 · "+session.activeZone;
        var from=mount.position();session.flight.transitTarget(mount,target);
        session.recordLocal("zone_transit_leg",Map.of("zone",session.activeZone.toString(),"from",coords(from),"to",coords(target)));
    }
    private static List<Double> coords(Vec3 point){return List.of(point.x,point.y,point.z);}
    private Vec3 prefix(HappyGhast mount,Vec3 from,Vec3 goal){
        var delta=goal.subtract(from);double length=delta.length();
        if(length<MIN_PROGRESS+FRONTIER_BUFFER)return null;
        double low=0,high=1;
        for(int step=0;step<6;step++){
            double middle=(low+high)/2;
            if(session.flight.clearPath(mount,from,from.add(delta.scale(middle))))low=middle;else high=middle;
        }
        double travel=length*low-FRONTIER_BUFFER;
        if(travel<MIN_PROGRESS)return null;
        var stop=from.add(delta.scale(travel/length));
        return session.flight.clearPath(mount,from,stop)?stop:null;
    }

    private record Site(int x,int y,int z) {}
    private record Visit(Site site,Visit parent,double cost,double score) {}
    private final class Escape {
        private static final int LIFT=4;
        private static final List<Site> STEPS=List.of(new Site(0,1,0),new Site(1,0,0),new Site(-1,0,0),
            new Site(0,0,1),new Site(0,0,-1),new Site(0,-1,0));
        final Vec3 origin;
        final double workY,floor,ceiling,improvement;
        final BlockPos obstacle;
        final int minLift,maxLift;
        final PriorityQueue<Visit> open=new PriorityQueue<>(Comparator.comparingDouble(Visit::score));
        final Map<Site,Double> costs=new HashMap<>();
        int expanded,ticks;
        boolean unloaded;
        Visit end;
        Vec3 arrival;

        Escape(Vec3 from,double workY,double ceiling,BlockPos obstacle){
            origin=from;this.workY=workY;this.ceiling=ceiling;this.obstacle=obstacle;
            floor=Math.min(from.y,workY);minLift=(int)Math.floor((floor-from.y)/LIFT);
            maxLift=(int)Math.ceil((ceiling-from.y)/LIFT);improvement=Math.min(6,Math.max(.25,distance(from)-.4));
            var root=new Site(0,0,0);open.add(new Visit(root,null,0,0));costs.put(root,0d);
        }
        Vec3 point(Site site){return new Vec3(origin.x+site.x,Math.clamp(origin.y+site.y*LIFT,floor,ceiling),origin.z+site.z);}
        void tick(HappyGhast mount){
            ticks++;long until=System.nanoTime()+2_500_000L;
            do{
                if(open.isEmpty()||expanded>=SEARCH_NODES)return;
                var visit=open.remove();var site=visit.site;
                if(visit.cost!=costs.get(site))continue;
                var from=point(site);expanded++;
                // A one-block lattice can miss the arrival disc. Check the final short edge explicitly.
                if(visit.parent!=null && from.y>=workY-GhastFlight.ARRIVAL_RADIUS && distance(from)<=1){
                    var exact=new Vec3(entry.x,from.y,entry.z);
                    if(session.flight.clearPath(mount,from,exact)){end=visit;arrival=exact;return;}
                    unloaded|=!session.flight.pathLoaded();
                }
                if(visit.parent!=null && from.y>=workY-GhastFlight.ARRIVAL_RADIUS
                        && (origin.y<workY-GhastFlight.ARRIVAL_RADIUS || distance(origin)-distance(from)>=improvement)){
                    end=visit;return;
                }
                for(var step:STEPS){
                    var next=new Site(site.x+step.x,site.y+step.y,site.z+step.z);
                    if(next.y<minLift || next.y>maxLift || Math.abs(next.x)>SEARCH_RADIUS || Math.abs(next.z)>SEARCH_RADIUS)continue;
                    double cost=visit.cost+(step.y==0?1:next.y<0?2:.5);
                    if(cost>=costs.getOrDefault(next,Double.POSITIVE_INFINITY))continue;
                    var to=point(next);
                    if(!session.flight.clearPath(mount,from,to)){unloaded|=!session.flight.pathLoaded();continue;}
                    costs.put(next,cost);open.add(new Visit(next,visit,cost,cost+1.8*distance(to)));
                }
            }while(System.nanoTime()<until);
        }
        boolean done(){return open.isEmpty() || expanded>=SEARCH_NODES || ticks>=SEARCH_TICKS;}
        List<Vec3> route(){
            var points=new ArrayList<Vec3>();
            for(var visit=end;visit!=null;visit=visit.parent)points.add(point(visit.site));
            Collections.reverse(points);
            if(arrival!=null && points.getLast().distanceToSqr(arrival)>1e-12)points.add(arrival);
            var route=new ArrayList<Vec3>();
            int first=0;
            while(first<points.size()-1){
                var from=points.get(first);int last=first+1;
                var direction=points.get(last).subtract(from).normalize();
                while(last+1<points.size()){
                    var delta=points.get(last+1).subtract(from);
                    if(delta.length()>LEG || direction.dot(delta.normalize())<.999999)break;
                    last++;
                }
                route.add(points.get(last));first=last;
            }
            return route;
        }
    }
}
