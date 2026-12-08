package dev.cloudflight;

import dev.cloudflight.building.GhastRepairRoute;
import java.util.List;
import net.minecraft.world.phys.*;

public final class GhastRepairRouteTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static List<Vec3> finish(GhastRepairRoute.Search search,java.util.function.BiPredicate<Vec3,Vec3> clear,java.util.function.Predicate<Vec3> view){
        for(int tick=0;!search.done() && tick<10_000;tick++)search.tick(clear,view);
        check(search.done(),"bounded finite repair search never completed");return search.result();
    }
    public static void main(String[] args){
        var from=new Vec3(0,14,0);var target=new Vec3(0,3.5,0);var eyes=new Vec3(0,2.4,0);
        var building=new AABB(-6,0,-6,6,12,6);var roof=new AABB(-6,8,-6,6,12,6);
        java.util.function.BiPredicate<Vec3,Vec3> clear=(a,b)->{
            var body=new AABB(a.x-.7,a.y,a.z-.7,a.x+.7,a.y+.8,a.z+.7).expandTowards(b.subtract(a));
            var rider=new AABB(a.x-.3,a.y+.8,a.z-.3,a.x+.3,a.y+2.6,a.z+.3).expandTowards(b.subtract(a));
            return !body.intersects(roof) && !rider.intersects(roof);
        };
        var path=finish(new GhastRepairRoute.Search(from,target,eyes,building,5),clear,
            stand->roof.clip(stand.add(eyes),target).isEmpty());
        check(path.size()==4,"repair must leave the roof before descending, rather than pass through it");
        var previous=from;
        for(var point:path){check(clear.test(previous,point),"repair segment crossed the completed roof");previous=point;}
        check(path.getLast().add(eyes).distanceTo(target)<=5,"repair work position outside actual interaction range");
        check(finish(new GhastRepairRoute.Search(from,target,eyes,building,5),(a,b)->false,stand->true).isEmpty(),
            "sealed or unloaded passage produced a route");
        check(finish(new GhastRepairRoute.Search(from,target,eyes,building,5),(a,b)->true,stand->false).isEmpty(),
            "occluded click produced a route");
        check(finish(new GhastRepairRoute.Search(new Vec3(0,3,0),target,eyes,building,5),(a,b)->true,stand->true).size()==1,
            "clear nearby repair took an unnecessary detour");
        var already=new Vec3(.23,3.22,.18);
        var stationary=finish(new GhastRepairRoute.Search(already,target,eyes,building,5),Vec3::equals,stand->true);
        check(stationary.size()==1 && stationary.getFirst().equals(already),"valid current repair stance was rejected in a narrow passage");
        var small=new AABB(-1,0,-1,1,3,1);var structure=new AABB(-6,0,-6,6,13,6);
        var combined=GhastRepairRoute.obstacleBounds(small,List.of(structure,new AABB(100,0,100,150,100,150)),5);
        check(combined.equals(structure),"auxiliary repair ignored an adjacent structure or included a distant project");
        var between=new Vec3(0,8,0);var below=new Vec3(0,1.5,0);
        var floor=new AABB(-6,4,-6,6,7,6);var ceiling=new AABB(-6,11,-6,6,13,6);
        java.util.function.BiPredicate<Vec3,Vec3> enclosed=(a,b)->{
            var swept=new AABB(a.x-.7,a.y,a.z-.7,a.x+.7,a.y+2.6,a.z+.7).expandTowards(b.subtract(a));
            return !swept.intersects(floor)&&!swept.intersects(ceiling);
        };
        java.util.function.Predicate<Vec3> sees=stand->floor.clip(stand.add(eyes),below).isEmpty()&&ceiling.clip(stand.add(eyes),below).isEmpty();
        check(finish(new GhastRepairRoute.Search(between,below,eyes,small,5),enclosed,sees).isEmpty(),"a small projection's exterior was mistaken for the whole structure's exterior");
        var under=finish(new GhastRepairRoute.Search(between,below,eyes,combined,5),enclosed,sees);
        check(under.size()==4,"ceiling and floor trapped the repair despite a clear horizontal exit");
        var previousUnder=between;for(var point:under){check(enclosed.test(previousUnder,point),"lateral exit crossed a floor or ceiling");previousUnder=point;}
        check(under.getFirst().y==between.y&&under.getLast().add(eyes).distanceTo(below)<=5,"repair rose into a ceiling or ended outside actual reach");
        var wallStart=new Vec3(0,1.3,0);var wallTarget=new Vec3(6.5,.5,0);
        var wall=new AABB(1.5,0,-2,2.5,1.5,2);var loaded=new AABB(-4,0,-5,12,8,5);
        java.util.function.BiPredicate<Vec3,Vec3> overWall=(a,b)->{
            var swept=new AABB(a.x-.7,a.y,a.z-.7,a.x+.7,a.y+2.6,a.z+.7).expandTowards(b.subtract(a));
            return loaded.contains(swept.getMinPosition())&&loaded.contains(swept.getMaxPosition())&&!swept.intersects(wall);
        };
        var local=finish(new GhastRepairRoute.Search(wallStart,wallTarget,eyes,new AABB(-10,0,-10,20,40,10),6.1),overWall,
            stand->wall.clip(stand.add(eyes),wallTarget).isEmpty());
        check(local.size()==2&&local.getFirst().x==wallStart.x&&local.getFirst().z==wallStart.z&&local.getFirst().y>1.5,"1.5-block wall still forced an exterior detour or rejected local clearance");
        var previousLocal=wallStart;double localDistance=0;for(var point:local){check(overWall.test(previousLocal,point),"local obstacle hop intersected a wall or unloaded area");localDistance+=previousLocal.distanceTo(point);previousLocal=point;}
        check(localDistance<8&&local.getLast().add(eyes).distanceTo(wallTarget)<=6.1,"last-block repair took the building-edge route or exceeded printing reach");
        var flat=finish(new GhastRepairRoute.Search(wallStart,wallTarget,eyes,new AABB(-10,0,-10,20,40,10),6.1),(a,b)->true,stand->true);
        check(flat.size()==1&&flat.getLast().y<=wallStart.y,"clear layered work was raised without an obstacle");
        var sealed=new AABB(-4,0,-5,12,8,5);
        check(finish(new GhastRepairRoute.Search(wallStart,wallTarget,eyes,sealed,6.1),(a,b)->false,stand->true).isEmpty(),"local hop bypassed collision rejection");
        System.out.println("Passed roof detour, swept rider/mount clearance, interaction reach, blocked view and sealed passage checks");
    }
}
