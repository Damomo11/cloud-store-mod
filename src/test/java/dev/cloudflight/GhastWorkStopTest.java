package dev.cloudflight;

import dev.cloudflight.building.GhastFlight;
import dev.cloudflight.building.LayerRoute;
import java.util.*;
import net.minecraft.world.phys.Vec3;

/** Replay a row of native placements against real route coverage and the rider's 3D reach. */
public final class GhastWorkStopTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        var offset=new Vec3(.45,3.05,-.39);double reach=6.25;
        var nearby=List.of(new Vec3(-4,0,0));
        check(!GhastFlight.workAtGoal(new Vec3(12,0,0),offset,nearby,reach),
            "a native block near the current position forced a stop at an unrelated destination");
        check(GhastFlight.workAtGoal(Vec3.ZERO,offset,nearby,reach),"a covered native placement never parked");
        check(!GhastFlight.workAtGoal(Vec3.ZERO,offset,List.of(new Vec3(0,-8,0)),reach),"horizontal coverage ignored vertical reach");
        check(!GhastFlight.workAtGoal(Vec3.ZERO,offset,List.of(),reach),"ordinary fast printing introduced a stationary stand");
        check(!GhastFlight.workAtGoal(null,offset,nearby,reach),"a completed waypoint was reused as a stationary destination");
        check(!GhastFlight.workAtGoal(Vec3.ZERO,offset,nearby,0),"invalid reach requested native interaction");
        for(double mirror:new double[]{-1,1})for(int z:new int[]{-3,0,4}){
            var blocks=new ArrayList<Vec3>();for(int x=0;x<25;x++)blocks.add(new Vec3(mirror*x,0,z));
            var route=LayerRoute.plan(blocks.stream().map(p->new LayerRoute.Point(p.x,p.z)).toList(),new LayerRoute.Point(-mirror*8,z),4,4);
            var left=new ArrayList<>(blocks);int plannedStops=0;
            for(var stand:route.stops()){
                var goal=new Vec3(stand.x(),0,stand.z());
                if(!GhastFlight.workAtGoal(goal,offset,left,reach))continue;
                plannedStops++;
                var eye=goal.add(offset);left.removeIf(p->eye.distanceToSqr(p)<reach*reach);
            }
            check(left.isEmpty(),"batching native work left uncovered blocks on a mirrored route");
            var edgeWork=new ArrayList<>(blocks);int oldStops=0;
            for(double x=-8;x<=32;x+=.25){
                var eye=new Vec3(mirror*x,0,z).add(offset);
                if(edgeWork.stream().noneMatch(p->eye.distanceToSqr(p)<reach*reach))continue;
                oldStops++;edgeWork.removeIf(p->eye.distanceToSqr(p)<reach*reach);
            }
            check(edgeWork.isEmpty() && oldStops>plannedStops*2,"fixture did not expose repeated first-visible-block braking");
            check(plannedStops<=route.stops().size(),"native handling added unplanned micro-stops");
        }
        System.out.println("Passed native stand batching: mirrored rows, retained coverage, 3D reach and uninterrupted ordinary printing");
    }
}
