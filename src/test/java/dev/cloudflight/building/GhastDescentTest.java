package dev.cloudflight.building;

import java.util.ArrayDeque;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/** Replay the cathedral Y148 height change with the Happy Ghast's pitched riding input and drag. */
public final class GhastDescentTest {
    private static final float YAW=-137.5434f;
    private static Vec3 acceleration(GhastFlight.RidingInput control,float yaw){
        var keys=control.keys();
        int strafe=(keys.left()?1:0)-(keys.right()?1:0);
        int forward=(keys.forward()?1:0)-(keys.backward()?1:0);
        double x=strafe*(forward==0?1:Math.sqrt(.5));
        double pitch=Math.toRadians(control.pitch()),angle=Math.toRadians(yaw);
        double thrust=forward<0?-.5:forward;
        double z=Math.cos(pitch)*thrust,y=(keys.jump()?.5:0)-Math.sin(pitch)*thrust;
        return new Vec3(x*Math.cos(angle)-z*Math.sin(angle),y,x*Math.sin(angle)+z*Math.cos(angle)).scale(.03348227);
    }
    private static double deadZone(double component){return Math.abs(component)<.003?0:component;}
    private static int park(Vec3 pos,Vec3 velocity,float pitch,float yaw,int delay,Vec3 lineStart){
        var flight=new GhastFlight();
        var queue=new ArrayDeque<GhastFlight.RidingInput>();
        for(int i=0;i<delay;i++)queue.add(new GhastFlight.RidingInput(pitch,Input.EMPTY));
        int stable=0,arrived=0;
        for(int tick=1;tick<=150;tick++){
            var delta=pos.scale(-1);
            var control=new GhastFlight.RidingInput(pitch,Input.EMPTY);
            if(arrived==0){
                if(GhastFlight.settled(delta,velocity)){
                    if(++stable==5)arrived=tick;
                }else{
                    stable=0;
                    var steer=lineStart==null?GhastFlight.steering(delta,velocity,false):GhastFlight.routeSteering(pos,lineStart,Vec3.ZERO,velocity);
                    if(steer.length()>=.1)control=flight.fixedInput(steer,delta,velocity,yaw,pitch,false,true);
                }
            }
            pitch=control.pitch();
            queue.addLast(control);
            velocity=new Vec3(deadZone(velocity.x),deadZone(velocity.y),deadZone(velocity.z)).add(acceleration(queue.removeFirst(),yaw));
            pos=pos.add(velocity);velocity=velocity.scale(.91);
            if(arrived>0 && tick==arrived+30){
                if(pos.length()>.25)throw new AssertionError("delayed input left the work column after arrival: "+pos);
                return arrived;
            }
        }
        throw new AssertionError("Y148 descent failed to settle: yaw="+yaw+" delay="+delay+" position="+pos+" pitch="+pitch);
    }
    public static void run(){
        int worst=0,approach=0;
        for(int delay=1;delay<=3;delay++){
            // Incoming motion at 15:55:06 and the still-rocking sample at 15:55:22, relative to the recorded goal.
            worst=Math.max(worst,park(new Vec3(0,.592424256,0),new Vec3(-.021497,0,.05703),0,YAW,delay,null));
            worst=Math.max(worst,park(new Vec3(.3149,.474985438,.1643),Vec3.ZERO,41.25f,YAW,delay,null));
            // Y152 at 16:10:56, already within 0.15 vertically but oscillating at the end of the sweep.
            approach=Math.max(approach,park(new Vec3(-.141460735,.146435349,-.068802065),new Vec3(-.003992037,0,-.003654707),0,YAW,delay,new Vec3(-11,0,-1.6)));
        }
        if(worst>100)throw new AssertionError("short layer-entry descent exceeded five seconds: "+worst);
        System.out.println("Y148_DESCENT_OK maxTicks="+worst+" delays=1..3");
        if(approach>100)throw new AssertionError("nearby Y152 work stand exceeded five seconds: "+approach);
        System.out.println("Y152_APPROACH_OK maxTicks="+approach+" delays=1..3");
    }
}
