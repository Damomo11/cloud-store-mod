package dev.cloudflight.building;
import java.util.*;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.Vec3;
/** Input boundary; routes are checked separately by the production geometry fixtures. */
public final class GhastFlight {
    List<Vec3> remainingWaypoints(){return points.size()<2?List.of():List.copyOf(points.subList(1,points.size()));}
    Iterable<Vec3> queuedWaypoints(){return points.size()<2?List.of():points.subList(1,points.size());}
    public void target(Vec3 point){points=List.of(point);}
    public void continueTo(Vec3 point){points=List.of(point);}
    public Vec3 passStart;
    public void followPass(Vec3 from,Vec3 to){passStart=from;points=List.of(to);}
    public static Vec3 heightTarget(Vec3 p,double height){return Math.abs(height-p.y)>.2?new Vec3(p.x,height,p.z):null;}
    boolean movingBetweenStops(){return false;}
    Vec3 corner(HappyGhast g,Vec3 dest){return null;}
    public List<Vec3> points=List.of();
    public double speedLimit=Double.NaN;
    public double cornerRoom=5;
    public boolean stopAtGoal;
    public boolean arrived;
    public static IllegalStateException blocked(){return new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"fixture collision");}
    public boolean clear=true,loaded=true;
    public int mounts;
    public void mount(HappyGhast mount){mounts++;}
    public void fixedCamera(boolean value){}
    public void release(){}
    public void coast(){}
    public void route(List<Vec3> values){points=List.copyOf(values);}
    public Vec3 goal(){return points.isEmpty()?null:points.getFirst();}
    public boolean move(HappyGhast mount){return arrived;}
    Vec3 activeWaypoint(){return goal();}
    public boolean glide(HappyGhast mount,double speed){return glide(mount,speed,false);}
    public boolean glide(HappyGhast mount,double speed,boolean stop){speedLimit=speed;stopAtGoal=stop;return arrived;}
    boolean glide(HappyGhast mount,double speed,boolean stop,boolean empty){return glide(mount,speed,stop);}
    Vec3 cameraMotion(Vec3 velocity){return velocity;}
    public static boolean printHeight(double actual,double planned){return actual>=planned-.2;}
    public static boolean workAtGoal(Vec3 goal,Vec3 offset,List<Vec3> work,double reach){
        return goal!=null&&work.stream().anyMatch(p->goal.add(offset).distanceToSqr(p)<reach*reach);
    }
    public boolean clearPath(HappyGhast mount,Vec3 from,Vec3 to){return clear;}
    double turnRoom(HappyGhast mount,Vec3 bend,Vec3 onward,double limit){return Math.min(limit,cornerRoom);}
    public boolean clearEntry(HappyGhast mount,Vec3 to){return clear;}
    public net.minecraft.world.phys.AABB riderSpace(HappyGhast mount){return net.minecraft.client.Minecraft.getInstance().player.getBoundingBox();}
    public boolean pathLoaded(){return loaded;}
}
