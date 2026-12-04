package dev.cloudflight;

import dev.cloudflight.building.GhastFlight;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/** Drives the production controller against the measured vanilla drag and riding acceleration. */
public final class GhastFlightTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Vec3 acceleration(Input input,float yaw) {
        int x=(input.left()?1:0)-(input.right()?1:0),z=(input.forward()?1:0)-(input.backward()?1:0);
        double localX=x*(z==0?1:Math.sqrt(.5)),localZ=z<0?-.5:z,angle=Math.toRadians(yaw);
        return new Vec3(localX*Math.cos(angle)-localZ*Math.sin(angle),0,localZ*Math.cos(angle)+localX*Math.sin(angle)).scale(.0310907);
    }
    public static void main(String[] args) {
        check(!GhastFlight.printHeight(84.68,85.8),"printer must remain gated while rising through the new layer");
        check(GhastFlight.printHeight(85.75,85.8),"printing should resume as the safe work plane is reached, before full-stop arrival");
        check(GhastFlight.printHeight(92.159737176,92.3),"a route arrival14cm below the work plane must not circle forever outside the print gate");
        check(GhastFlight.printHeight(92.100001,92.3),"printing and continuous arrival must share the20cm tolerance");
        check(!GhastFlight.printHeight(92.09,92.3),"height outside the arrival tolerance must remain gated");
        check(GhastFlight.passed(Vec3.ZERO,new Vec3(2,0,0),new Vec3(1,.1,0),.2),"a traversed waypoint must not require stopping exactly on it");
        check(!GhastFlight.passed(Vec3.ZERO,new Vec3(2,0,0),new Vec3(1,.3,0),.2),"a route point outside the swept radius must remain pending");
        check(GhastFlight.steering(new Vec3(1,0,0),new Vec3(.2,0,0),false).equals(Vec3.ZERO),"stationary braking must coast rather than turn the camera backwards");
        check(GhastFlight.steeringInput(new Vec3(1,0,0),0,false,false,false).left(),"world east must use vanilla left strafe at yaw zero");
        check(GhastFlight.steeringInput(new Vec3(0,0,-1),0,false,false,false).backward(),"world north must use backward input without rotating the player");
        check(GhastFlight.steeringInput(new Vec3(5,0,0),31,false,false,true).equals(Input.EMPTY),"speed limiting must coast without movement input");
        for(float yaw:new float[]{0,37,-122.120026f,179}) {
            var points=new Vec3[]{new Vec3(9,0,0),new Vec3(9,0,11),new Vec3(-8,0,11),new Vec3(-8,0,-5)};
            Vec3 pos=new Vec3(-3,0,-7),velocity=new Vec3(.18,0,.09);int next=0,ticks=0,movingArrivals=0;
            while(next<points.length && ticks++<2000) {
                Vec3 delta=points[next].subtract(pos),steer=GhastFlight.steering(delta,velocity,true);
                var input=GhastFlight.steeringInput(steer,yaw,false,false,velocity.horizontalDistance()>.32);
                Vec3 before=pos;velocity=velocity.add(acceleration(input,yaw)).scale(.91);pos=pos.add(velocity);
                if(GhastFlight.passed(before,pos,points[next],.2)) {
                    if(velocity.horizontalDistance()>.035)movingArrivals++;
                    next++;
                }
            }
            check(next==points.length,"continuous route failed to converge at fixed yaw "+yaw+" after "+ticks+" ticks, pos="+pos);
            check(movingArrivals==points.length,"normal route points introduced full stops at yaw "+yaw);
        }
        System.out.println("Passed swept waypoint, coasting, fixed-camera WASD and measured-inertia continuous cornering checks");
    }
}
