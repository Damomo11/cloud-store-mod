package dev.cloudflight.building;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

/** Resolve the next sweep against the loaded world, before committing the flight. */
final class BuildPassBypass {
    private record Rejected(Vec3 from,Vec3 to){}
    private final Set<Rejected> blocked=new LinkedHashSet<>();
    private final GhastBuilder session;
    private long progress=-1,regrouped=-1;
    BuildPassBypass(GhastBuilder session){this.session=session;}
    void reset(){blocked.clear();progress=regrouped=-1;}
    private void refresh(){
        if(progress!=session.confirmed){blocked.clear();progress=session.confirmed;}
    }
    boolean rejected(Vec3 from,Vec3 to){
        refresh();
        return blocked.stream().anyMatch(r->r.from.distanceToSqr(from)<.25 && r.to.distanceToSqr(to)<.0625);
    }
    void reject(Vec3 from,Vec3 to){
        refresh();
        if(blocked.size()>=64)blocked.remove(blocked.iterator().next());
        blocked.add(new Rejected(from,to));
    }
    // Keep the original batch ownership. A shifted endpoint must still cover nearby work.
    Vec3 alternative(Vec3 goal,Vec3 offset,List<BlockPos> batch,double radius){
        var mount=session.mount();var from=mount.position();
        var end=goal.add(offset);
        var edge=batch.stream().filter(session.cells.current::containsKey)
            .filter(p->Math.hypot(p.getX()+.5-end.x,p.getZ()+.5-end.z)<=radius).toList();
        Vec3 fallback=null;
        for(double step:new double[]{0,.5,1,2,3,4}){
            for(int i=0;i<(step==0?1:8);i++){
                double angle=i*Math.PI/4;
                var stand=goal.add(Math.cos(angle)*step,0,Math.sin(angle)*step);
                if(step>0){
                    var eye=stand.add(offset);
                    if(edge.stream().anyMatch(p->Math.hypot(p.getX()+.5-eye.x,p.getZ()+.5-eye.z)>radius))continue;
                }
                if(!session.flight.clearPath(mount,stand,stand))continue;
                if(step>0 && session.flight.clearPath(mount,from,stand))return stand;
                if(fallback==null)fallback=stand;
            }
        }
        return fallback;
    }
    // Cross only the local obstruction. Never print on the elevated transfer leg.
    List<Vec3> over(Vec3 goal){
        var mount=session.mount();var from=mount.position();
        var delta=goal.subtract(from).multiply(1,0,1);
        double span=delta.length();
        if(span<.5)return List.of();
        var top=GhastBuilder.MC.level.getMinY()+GhastBuilder.MC.level.getHeight();
        double headroom=top-session.flight.riderSpace(mount).maxY-.25;
        for(double h:new double[]{.75,1.5,2.5,4,5.5}){
            var up=from.add(0,h+Math.max(0,session.layer+1.3-from.y),0);
            if(up.y-from.y>headroom || !session.flight.clearPath(mount,from,up) && !session.flight.clearEntry(mount,up))break;
            for(var across:List.of(new Vec3(up.x,up.y,goal.z),new Vec3(goal.x,up.y,up.z))){
                if(up.distanceTo(across)>16 || up.distanceTo(across)<.5)continue;
                var down=new Vec3(across.x,goal.y,across.z);
                if(session.flight.clearPath(mount,up,across) && session.flight.clearPath(mount,across,down)
                        && session.flight.clearPath(mount,down,goal))return List.of(up,across,down);
            }
            for(double d=Math.min(span,4);d<=24;d=Math.min(span,d+4)){
                var across=up.add(delta.scale(d/span));
                if(!session.flight.clearPath(mount,up,across))break;
                var down=new Vec3(across.x,goal.y,across.z);
                if(session.flight.clearPath(mount,across,down) && session.flight.clearPath(mount,down,goal))
                    return List.of(up,across,down);
                if(d>=span)break;
            }
        }
        return List.of();
    }

    // A group gets another pass only after real progress. Keep precise clicks on the normal fallback.
    Vec3 group(Vec3 offset,double radius,Map<Item,Long> have){
        if(regrouped==session.confirmed || radius<1)return null;
        regrouped=session.confirmed;
        var mount=session.mount();var from=mount.position();var eye=from.add(offset);
        var start=new LayerRoute.Point(eye.x,eye.z);
        var cells=new ArrayList<LayerRoute.Point>();
        for(var entry:session.cells.current.entrySet()){
            var p=entry.getKey();var state=entry.getValue();
            if(Vec3.atCenterOf(p).distanceToSqr(eye)>24*24 || session.freshIntent(p) || !session.placeable(p,state)
                    || !session.usesAirProtocol(p,state) || session.cells.placeAttempts.getOrDefault(p,0)>0
                    || !session.stock.hasWorkMaterial(entry,have))continue;
            cells.add(LayerWorkRoute.point(p));
        }
        if(cells.size()<2)return null;
        Vec3 best=null;double score=0;
        for(int i=0;i<16;i++){
            double angle=i*Math.PI/8;
            for(int d=4;d<=16;d+=4){
                var end=from.add(d*Math.cos(angle),0,d*Math.sin(angle));
                var point=new LayerRoute.Point(end.x+offset.x,end.z+offset.z);
                if(!session.flight.clearPath(mount,from,end))break;
                int n=0;
                for(var p:cells)if(LayerSweep.window(start,point,p,radius)!=null)n++;
                if(n>=2 && n/(d+6.)>score){best=end;score=n/(d+6.);}
            }
        }
        return best;
    }
}
