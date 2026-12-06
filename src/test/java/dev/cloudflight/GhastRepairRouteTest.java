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
        System.out.println("Passed roof detour, swept rider/mount clearance, interaction reach, blocked view and sealed passage checks");
    }
}
