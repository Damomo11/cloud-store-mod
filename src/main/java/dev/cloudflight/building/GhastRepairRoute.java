package dev.cloudflight.building;

import java.util.*;
import java.util.function.*;
import net.minecraft.world.phys.*;

/** Bounded approaches to an existing block through a clear column outside the building. */
public final class GhastRepairRoute {
    private record Proposal(List<Vec3> points,double distance) {}
    private GhastRepairRoute() {}
    public static AABB obstacleBounds(AABB selected,Collection<AABB> nearby,double reach){
        if(!Double.isFinite(reach)||reach<=0)throw new IllegalArgumentException("无效的补修距离");
        var result=selected;var context=selected.inflate(reach);
        for(var box:nearby)if(context.intersects(box))result=result.minmax(box);
        return result;
    }
    static List<Vec3> layerEntry(Vec3 from,Vec3 height,Vec3 toward,AABB building,List<Vec3> failed,BiPredicate<Vec3,Vec3> clear){
        if(failed.isEmpty()&&clear.test(from,height))return List.of(height);
        var columns=new LinkedHashSet<Vec3>();
        var direction=toward.subtract(from).multiply(1,0,1).normalize();
        for(int distance=1;distance<=8;distance++)columns.add(from.add(direction.scale(distance)));
        columns.add(new Vec3(toward.x,from.y,toward.z));
        var edge=building.inflate(2);
        for(double columnX:new double[]{edge.minX,edge.maxX})for(double columnZ:new double[]{from.z,Math.clamp(toward.z,edge.minZ,edge.maxZ)})
            columns.add(new Vec3(columnX,from.y,columnZ));
        for(double columnZ:new double[]{edge.minZ,edge.maxZ})for(double columnX:new double[]{from.x,Math.clamp(toward.x,edge.minX,edge.maxX)})
            columns.add(new Vec3(columnX,from.y,columnZ));
        for(int dx=-8;dx<=8;dx++)for(int dz=-8;dz<=8;dz++)columns.add(new Vec3(Math.rint(from.x)+dx,from.y,Math.rint(from.z)+dz));
        var nearest=new ArrayList<>(columns);
        nearest.sort(Comparator.<Vec3>comparingDouble(from::distanceToSqr).thenComparingDouble(toward::distanceToSqr));
        for(var escape:nearest){
            double travel=from.distanceToSqr(escape);
            if(travel<.75*.75||travel>64*64||failed.stream().anyMatch(bad->Math.hypot(bad.x-escape.x,bad.z-escape.z)<.75))continue;
            var entry=new Vec3(escape.x,height.y,escape.z);
            if(clear.test(escape,entry)&&clear.test(from,escape))return List.of(escape,entry);
        }
        return List.of();
    }
    public static final class Search {
        private final Vec3 from;
        private final List<Proposal> proposals=new ArrayList<>();
        private int index;
        private boolean done;
        private List<Vec3> result=List.of();
        public Search(Vec3 from,Vec3 target,Vec3 eyeOffset,AABB building,double reach){
            if(!Double.isFinite(reach)||reach<=0)throw new IllegalArgumentException("无效的补修距离");
            this.from=from;
            double top=Math.max(from.y,building.maxY+.3);
            var above=new Vec3(from.x,top,from.z);
            if(from.add(eyeOffset).distanceTo(target)<=reach)add(List.of(from));
            for(double dy:new double[]{-4,-3,-2,-1,0,1,1.5,2})for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++){
                var stand=new Vec3(target.x+dx,target.y-.2+dy,target.z+dz);
                if(stand.add(eyeOffset).distanceTo(target)>reach)continue;
                add(List.of(stand));
                // Rise locally before crossing a fence/wall; a diagonal sweep still intersects its side.
                if(stand.y>from.y)add(List.of(new Vec3(from.x,stand.y,from.z),stand));
                for(var exit:List.of(new Vec3(building.minX-2,stand.y,stand.z),new Vec3(building.maxX+2,stand.y,stand.z),
                        new Vec3(stand.x,stand.y,building.minZ-2),new Vec3(stand.x,stand.y,building.maxZ+2))){
                    add(List.of(above,new Vec3(exit.x,top,exit.z),exit,stand));
                    // An existing ceiling can block ascent. Leave at the current height,
                    // descend outside the whole nearby structure, then approach the work.
                    var outside=exit.x<building.minX || exit.x>building.maxX
                        ?new Vec3(exit.x,from.y,from.z):new Vec3(from.x,from.y,exit.z);
                    add(List.of(outside,new Vec3(outside.x,stand.y,outside.z),exit,stand));
                }
            }
            proposals.sort(Comparator.comparingDouble(Proposal::distance));
        }
        private void add(List<Vec3> points){
            var previous=from;double distance=0;
            for(var point:points){distance+=previous.distanceTo(point);previous=point;}
            proposals.add(new Proposal(points,distance));
        }
        public void tick(BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
            if(done)return;
            long until=System.nanoTime()+2_500_000L;
            while(index<proposals.size()){
                var points=proposals.get(index++).points();var previous=from;boolean valid=view.test(points.getLast());
                if(valid)for(var point:points){if(!clear.test(previous,point)){valid=false;break;}previous=point;}
                if(valid){result=points;done=true;return;}
                if(System.nanoTime()>=until)return;
            }
            done=true;
        }
        public boolean done(){return done;}
        public List<Vec3> result(){return result;}
    }
}
