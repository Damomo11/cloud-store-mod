package dev.cloudflight;

import dev.cloudflight.building.GhastHorizontalRoute;
import dev.cloudflight.building.GhastHorizontalRoute.Outcome;
import java.util.*;
import java.util.function.*;
import net.minecraft.world.phys.*;

public final class GhastHorizontalRouteTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void run(GhastHorizontalRoute.Search search,BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
        for(int i=0;i<102&&!search.done();i++)search.tick(clear,view);
        check(search.done(),"horizontal search exceeded its bounded lifetime");
    }
    public static void main(String[] args)throws Exception{
        castleLanterns();
        nearestDirect();
        multiGoalMaze();
        // Captured eye/working height: a confirmed Y240 cube covers the missing Y239 centre.
        var from=new Vec3(-78938.21870310638,241.76149313848967,-37853.64739851264);
        var eyeOffset=new Vec3(-.58156175278,2.41999997615815,.12568571934);
        var target=new Vec3(-78939.5,239.5,-37802.5);double reach=6.1;
        double vertical=from.y+eyeOffset.y-target.y;
        double horizontal=Math.sqrt(reach*reach-vertical*vertical);
        var bounds=new AABB(-79050,210,-37880,-78890,350,-37720);
        var cover=new AABB(-78940,240,-37803,-78939,241,-37802);
        int[] clearCalls={0};
        var covered=new GhastHorizontalRoute.Search(from,target.subtract(eyeOffset),bounds,horizontal);
        run(covered,(a,b)->{clearCalls[0]++;return true;},p->{
            var eye=p.add(eyeOffset);return eye.distanceToSqr(target)<=reach*reach&&cover.clip(eye,target).isEmpty();
        });
        check(covered.outcome()==Outcome.NO_VIEW&&covered.visited()==0,"covered lower block searched the whole building or claimed a travel-path failure");
        check(covered.candidates()<250&&clearCalls[0]==0,"occluded interaction work repeated expensive travel collision queries");
        var sameLayerFrom=new Vec3(from.x,240.8,from.z);
        double normalVertical=sameLayerFrom.y+eyeOffset.y-target.y;
        var sameLayer=new GhastHorizontalRoute.Search(sameLayerFrom,target.subtract(eyeOffset),bounds,Math.sqrt(reach*reach-normalVertical*normalVertical));
        run(sameLayer,(a,b)->!new AABB(a.x-.95,a.y,a.z-.95,a.x+.95,a.y+1.4,a.z+.95).expandTowards(b.subtract(a)).intersects(cover),p->{
            var eye=p.add(eyeOffset);return eye.distanceToSqr(target)<=reach*reach&&cover.clip(eye,target).isEmpty();
        });
        check(sameLayer.outcome()==Outcome.FOUND,"a lower gap reachable in its own layer was prematurely left until the upper layer occluded it");
        var open=new GhastHorizontalRoute.Search(from,target.subtract(eyeOffset),bounds,horizontal);
        run(open,(a,b)->true,p->p.add(eyeOffset).distanceToSqr(target)<=reach*reach);
        check(open.outcome()==Outcome.FOUND&&open.visited()==0&&open.result().size()==1,"open-floor work unnecessarily searched a graph");
        check(open.result().getFirst().y==from.y&&open.result().getFirst().add(eyeOffset).distanceTo(target)<=reach,"interaction stand changed height or ignored true3D reach");

        // Arbitrary rider fractions must not make a two-block passage disappear from the grid.
        for(double offset:new double[]{0,-79040}){
            var start=new Vec3(offset+.218,12,.218);var end=new Vec3(offset+6,12,1);
            var left=new AABB(offset+2,0,-10,offset+4,30,0);var right=new AABB(offset+2,0,2,offset+4,30,10);
            BiPredicate<Vec3,Vec3> clear=(a,b)->{
                var body=new AABB(a,b).inflate(.95,0,.95);return !body.intersects(left)&&!body.intersects(right);
            };
            var narrow=new GhastHorizontalRoute.Search(start,end,new AABB(offset-1,0,-2,offset+8,30,4),1);
            run(narrow,clear,p->p.x>offset+5.1&&p.distanceTo(end)<.9);
            check(narrow.outcome()==Outcome.FOUND,"fractional-origin grid lost a real two-block passage");var previous=start;
            for(var point:narrow.result()){check(point.y==12&&clear.test(previous,point),"world-grid connection or compacted route clipped a passage");previous=point;}
        }
        var wall=new AABB(2,0,-5,3,30,5);
        var separated=new GhastHorizontalRoute.Search(new Vec3(0,12,0),new Vec3(6,12,0),new AABB(-1,0,-3,8,30,3),1);
        run(separated,(a,b)->!new AABB(a,b).inflate(.3,0,.3).intersects(wall),p->p.x>5);
        check(separated.outcome()==Outcome.NO_PATH,"proved disconnected component was confused with a search timeout");
        var cramped=new GhastHorizontalRoute.Search(Vec3.ZERO,new Vec3(6,0,0),new AABB(-1,-1,-2,8,2,2),1);
        run(cramped,(a,b)->false,p->p.x>5);
        check(cramped.outcome()==Outcome.NO_CLEAR_STAND&&cramped.visited()==0,"visible but occupied stands triggered a whole-map search");
        var timed=new GhastHorizontalRoute.Search(Vec3.ZERO,new Vec3(6,0,0),new AABB(-1,-1,-2,8,2,2),1);
        var ticks=timed.getClass().getDeclaredField("ticks");ticks.setAccessible(true);ticks.setInt(timed,100);
        timed.tick((a,b)->true,p->true);
        check(timed.outcome()==Outcome.TIME_LIMIT&&timed.result().isEmpty(),"budget exhaustion was falsely reported as proven unreachable");
        boolean[] visibleNow={true};
        var changing=new GhastHorizontalRoute.Search(Vec3.ZERO,new Vec3(6,0,0),new AABB(-1,-1,-2,8,2,2),1);
        run(changing,(a,b)->{if(a.equals(b)&&a.x>5)visibleNow[0]=false;return true;},p->p.x>5&&visibleNow[0]);
        check(changing.outcome()==Outcome.SCENE_CHANGED&&changing.result().isEmpty(),"changed world returned a stale interaction stand or permanent unreachable verdict");
        System.out.println("Passed captured covered-block rejection without graph expansion, true3D direct stands, negative/fractional narrow passages, collision-safe compaction and honest failure outcomes");
    }
    static void nearestDirect(){
        var from=new Vec3(-1,12,0);var nearest=from.add(.5,0,0);
        var search=new GhastHorizontalRoute.Search(from,new Vec3(4,12,0),new AABB(-8,0,-8,12,20,8),7);
        int[] sweeps={0};var probes=new ArrayList<Double>();
        run(search,(start,end)->{sweeps[0]++;return true;},stand->{probes.add(from.distanceToSqr(stand));return stand.x>=nearest.x;});
        check(search.result().equals(List.of(nearest))&&search.visited()==0&&search.candidates()<=6&&sweeps[0]==2,"near direct stand scanned the disc or built graph edges");
        check(probes.equals(probes.stream().sorted().toList()),"candidate probes not nearest first");
    }
    static void multiGoalMaze(){
        var from=new Vec3(-4,12,0);var centre=new Vec3(6,12,0);var bounds=new AABB(-5,0,-6,11,30,6);
        var walls=List.of(new AABB(-2.8,0,-6,-2.7,30,3),new AABB(.7,0,-2,.8,30,6),new AABB(3.2,0,-6,3.3,30,1));
        BiPredicate<Vec3,Vec3> edge=(start,end)->start.distanceToSqr(end)<=.501 && walls.stream().noneMatch(wall->wall.intersects(new AABB(start,end).inflate(.01)));
        Predicate<Vec3> goal=pos->pos.distanceToSqr(centre)<=16&&pos.x>=3.5;
        record Step(Vec3 pos,double cost){}
        var queue=new PriorityQueue<>(Comparator.comparingDouble(Step::cost));queue.add(new Step(from,0));
        var settled=new HashSet<Vec3>();double shortest=Double.POSITIVE_INFINITY;
        while(!queue.isEmpty()){
            var step=queue.remove();if(!settled.add(step.pos))continue;
            if(goal.test(step.pos)){shortest=step.cost;break;}
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var next=step.pos.add(dx*.5,0,dz*.5);
                if(next.x<bounds.minX||next.x>bounds.maxX||next.z<bounds.minZ||next.z>bounds.maxZ||settled.contains(next)||!edge.test(step.pos,next))continue;
                queue.add(new Step(next,step.cost+next.distanceTo(step.pos)));
            }
        }
        var checks=new HashMap<Vec3,Integer>();var search=new GhastHorizontalRoute.Search(from,centre,bounds,4);
        run(search,(start,end)->{if(start.equals(end))checks.merge(start,1,Integer::sum);return edge.test(start,end);},goal);
        check(search.outcome()==Outcome.FOUND&&search.visited()>0&&search.stands()>80,"multi-goal obstacle search was not exercised");
        var last=from;double travelled=0;
        for(var next:search.result()){check(edge.test(last,next),"unsafe compacted edge");travelled+=last.distanceTo(next);last=next;}
        check(goal.test(last)&&Math.abs(travelled-shortest)<1e-8,"A* cost differs from independent Dijkstra reference");
        for(var stand:checks.entrySet())check(stand.getValue()<=(stand.getKey().equals(last)?2:1),"repeated static clearance sweep: "+stand);
    }
    static void castleLanterns(){
        var origin=new Vec3(-79018.61250001192,111.38877347226806,-37770.00989923905);
        var bounds=new AABB(-79050,100,-37849,-79006,120,-37755);
        // Captured origin and eight actual targets, with a synthetic wall just outside the mount's body.
        var wall=new AABB(origin.x+.81,100,bounds.minZ,origin.x+2,120,bounds.maxZ);
        BiPredicate<Vec3,Vec3> normal=(a,b)->!new AABB(a,b).inflate(a.equals(b)?.7:.95,1,.7).intersects(wall);
        BiPredicate<Vec3,Vec3> entry=(a,b)->!new AABB(a,b).inflate(.7,1,.7).intersects(wall)&&b.x+.95<=wall.minX;
        int[][] xz={{-79024,-37777},{-79028,-37777},{-79033,-37772},{-79033,-37768},{-79024,-37831},{-79028,-37831},{-79033,-37836},{-79033,-37840}};
        for(var pos:xz){
            var aim=new Vec3(pos[0]+.5,origin.y,pos[1]+.5);Predicate<Vec3> reachable=p->p.distanceTo(aim)<=3;
            var route=new GhastHorizontalRoute.Search(origin,aim,bounds,3);
            for(int i=0;i<=100&&!route.done();i++)route.tick(normal,reachable,entry);
            check(route.outcome()==Outcome.FOUND,"safe same-height exit was missed at "+aim+": "+route.outcome());
            Vec3 previous=origin;
            for(var next:route.result()){
                check(next.y==origin.y&&(previous==origin?entry:normal).test(previous,next),"unsafe escape path");
                previous=next;
            }
            check(reachable.test(previous),"route did not reach an interaction stand");
        }
        var trapped=new GhastHorizontalRoute.Search(origin,origin.add(-8,0,0),bounds,2);
        for(int i=0;i<=100&&!trapped.done();i++)trapped.tick(normal,p->p.x<origin.x-6,(a,b)->false);
        check(trapped.outcome()==Outcome.START_BLOCKED&&trapped.result().isEmpty(),"invented an unverified exit");
    }
}
