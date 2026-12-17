package dev.cloudflight;

import dev.cloudflight.building.GhastFlight;
import dev.cloudflight.building.GhastBuilder;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;

/** Drives the production controller against the measured vanilla drag and riding acceleration. */
public final class GhastFlightTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Vec3 acceleration(Input input,float yaw) {
        int x=(input.left()?1:0)-(input.right()?1:0),z=(input.forward()?1:0)-(input.backward()?1:0);
        double localX=x*(z==0?1:Math.sqrt(.5)),localZ=z<0?-.5:z,angle=Math.toRadians(yaw);
        return new Vec3(localX*Math.cos(angle)-localZ*Math.sin(angle),0,localZ*Math.cos(angle)+localX*Math.sin(angle)).scale(.0310907);
    }
    public static void main(String[] args)throws Exception {
        dev.cloudflight.building.GhastDescentTest.run();
        var mount=new AABB(-.7,0,-.7,.7,1.4,.7);
        var driver=new AABB(.218,.8,-.009,.818,2.6,.591);
        var headSpace=GhastFlight.riderSpace(driver,mount);
        var ceiling=new AABB(-.4,2.8,-.4,.4,3.2,.4);
        check(!driver.intersects(ceiling)&&headSpace.intersects(ceiling),"driver-only clearance accepted a ceiling that suffocates a standing dismounted rider");
        check(headSpace.minX<=driver.minX&&headSpace.maxX>=driver.maxX&&headSpace.minY<=driver.minY&&headSpace.maxY>=3.2,
            "safe clearance omitted the current riding seat or the higher back stance");
        var crouched=new AABB(-.3,1.4,-.3,.3,2.9,.3);
        check(GhastFlight.riderSpace(crouched,mount).maxY>=3.2,"temporary crouching allowed a passage with no standing headroom");
        var small=new AABB(-.5,0,-.5,.5,1,.5);
        var observedSeat=new AABB(-.58149619,.4,.01838296,.01850381,2.2,.61838296);
        var smallSpace=GhastFlight.riderSpace(observedSeat,small);
        check(smallSpace.maxZ>=observedSeat.maxZ && smallSpace.minX<=observedSeat.minX,"one-block ghast omitted the overhanging rider");
        check(Math.abs(smallSpace.maxY-2.8)<1e-6,"one-block ghast must use real back height and full standing headroom");
        var tall=new AABB(-.5,0,-.5,.5,1.4,.5);
        check(GhastFlight.riderSpace(observedSeat,tall).maxY>=3.2,"horizontal scale changed standing height");
        check(!GhastFlight.printHeight(84.68,85.8),"printer must remain gated while rising through the new layer");
        check(GhastFlight.printHeight(85.75,85.8),"printing should resume as the safe work plane is reached, before full-stop arrival");
        check(GhastFlight.printHeight(92.159737176,92.3),"a route arrival14cm below the work plane must not circle forever outside the print gate");
        check(GhastFlight.printHeight(92.100001,92.3),"printing and continuous arrival must share the20cm tolerance");
        check(!GhastFlight.printHeight(92.09,92.3),"height outside the arrival tolerance must remain gated");
        check(GhastFlight.passed(Vec3.ZERO,new Vec3(2,0,0),new Vec3(1,.1,0),.2),"a traversed waypoint must not require stopping exactly on it");
        check(!GhastFlight.passed(Vec3.ZERO,new Vec3(2,0,0),new Vec3(1,.3,0),.2),"a route point outside the swept radius must remain pending");
        check(GhastFlight.steering(new Vec3(1,0,0),new Vec3(.2,0,0),false).equals(Vec3.ZERO),"stationary braking must coast rather than turn the camera backwards");
        check(GhastFlight.settled(new Vec3(.15,0,0),new Vec3(.03,0,0)),"safe coasting endpoint must not oscillate waiting for an arbitrary velocity threshold");
        check(!GhastFlight.settled(new Vec3(.15,0,0),new Vec3(-.03,0,0)),"arrival accepted inertia carrying the mount outside the checked margin");
        check(GhastFlight.steeringInput(new Vec3(1,0,0),0,false,false,false).left(),"world east must use vanilla left strafe at yaw zero");
        check(GhastFlight.steeringInput(new Vec3(0,0,-1),0,false,false,false).backward(),"world north must use backward input without rotating the player");
        check(GhastFlight.steeringInput(new Vec3(5,0,0),31,false,false,true).equals(Input.EMPTY),"speed limiting must coast without movement input");
        var descentDelta=new Vec3(-.013,-1.14,7.43);
        var descentVelocity=new Vec3(.00115,-.021,-.0148);
        check(!GhastFlight.descentReady(descentDelta,descentVelocity),"captured opposite-facing route started descending before reaching the work column");
        var descentInput=GhastFlight.steeringInput(GhastFlight.steering(descentDelta,descentVelocity,true),-170.76813f,false,
            GhastFlight.descentReady(descentDelta,descentVelocity),false);
        check(acceleration(descentInput,-170.76813f).dot(new Vec3(descentDelta.x,0,descentDelta.z))>0,
            "descent preparation moved away from the captured route point");
        check(!GhastFlight.descentReady(new Vec3(0,-1,0),new Vec3(.1,0,0)),"descending before lateral braking completed");
        check(GhastFlight.descentReady(new Vec3(.1,-1,.1),Vec3.ZERO),"stationary work column never allowed vertical correction");
        var approach=new Vec3(.30,0,0);
        check(GhastFlight.routeSteering(Vec3.ZERO,new Vec3(-2,0,0),approach,new Vec3(.043,0,0)).equals(Vec3.ZERO),
            "issued reverse input when the coast endpoint was already inside the parking radius");
        check(GhastFlight.routeSteering(Vec3.ZERO,new Vec3(-2,0,0),approach,new Vec3(.09,0,0)).x<0,
            "released braking with enough inertia to overshoot the stand");
        var observed=new Vec3(-.0003136544255539775,-.09778497488977678,-.19897073371976148);
        check(observed.length()>.2 && !GhastFlight.steeringInput(observed,48.579945f,false,false,false).equals(Input.EMPTY),
            "observed Y130 arrival outside20cm must still issue corrective horizontal input");
        for(double x=-.3;x<=.3;x+=.02)for(double y=-.2;y<=.2;y+=.02)for(double z=-.3;z<=.3;z+=.02) {
            var delta=new Vec3(x,y,z);
            if(delta.length()>.200001)check(!GhastFlight.steeringInput(delta,48.579945f,y>.15,y<-.15,false).equals(Input.EMPTY),
                "no-input region extends outside arrival sphere: "+delta);
        }
        Vec3 recovery=Vec3.ZERO,recoveryVelocity=Vec3.ZERO;boolean arrived=false;
        for(int tick=0;tick<100 && !arrived;tick++) {
            var delta=observed.subtract(recovery);var input=GhastFlight.steeringInput(GhastFlight.steering(delta,recoveryVelocity,true),48.579945f,false,false,false);
            var before=recovery;recoveryVelocity=recoveryVelocity.add(acceleration(input,48.579945f)).scale(.91);recovery=recovery.add(recoveryVelocity);
            arrived=GhastFlight.passed(before,recovery,observed,.2);
        }
        check(arrived,"observed diagonal stop failed to converge with measured riding inertia");
        double maxPassError=0;
        for(float yaw:new float[]{-36.44322f,0,37,141.9271f})for(int delay:new int[]{1,2,3}){
            var start=new Vec3(-79027.5,146.33,-37764.5);var end=start.add(-63,0,-48);
            var axis=end.subtract(start).normalize();var pos=start;var velocity=Vec3.ZERO;
            var queued=new java.util.ArrayDeque<Input>();for(int i=0;i<delay;i++)queued.add(Input.EMPTY);
            boolean crossed=false;double error=0;
            for(int tick=0;tick<900 && !crossed;tick++){
                var steer=GhastFlight.routeSteering(pos,start,end,velocity,false,true);
                queued.add(GhastFlight.steeringInput(steer,yaw,false,false,velocity.horizontalDistance()>.34));
                velocity=velocity.add(acceleration(queued.removeFirst(),yaw)).scale(.91);
                var previous=pos;pos=pos.add(velocity);var displacement=pos.subtract(start);
                error=Math.max(error,displacement.subtract(axis.scale(displacement.dot(axis))).length());
                crossed=GhastFlight.passed(previous,pos,end,.2);
            }
            check(crossed && error<.5,"diagonal printing pass drifted "+error+" blocks at yaw "+yaw+" and delay "+delay);
            maxPassError=Math.max(maxPassError,error);
        }
        System.out.printf(java.util.Locale.ROOT,"DIAGONAL_FLIGHT_OK maximum cross-track error %.3f blocks with delayed riding input%n",maxPassError);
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
        for(float yaw:new float[]{9.234f,22.5f,37,-122.120026f,179})for(var target:new Vec3[]{new Vec3(0,0,-24),new Vec3(20,0,20)})for(double initial:new double[]{0,.18,-.18}){
            var from=Vec3.ZERO;var pos=new Vec3(initial,0,0);var velocity=Vec3.ZERO;boolean stopped=false;
            var direction=target.normalize();double widest=0;
            for(int tick=0;tick<2000;tick++){
                var steer=GhastFlight.routeSteering(pos,from,target,velocity);
                var input=GhastFlight.steeringInput(steer,yaw,false,false,false);
                velocity=velocity.add(acceleration(input,yaw)).scale(.91);pos=pos.add(velocity);
                var across=pos.subtract(direction.scale(pos.dot(direction)));widest=Math.max(widest,across.length());
                check(pos.dot(direction)>-.25 && pos.dot(direction)<target.length()+.25,"repair braking escaped the checked segment at yaw "+yaw);
                if(GhastFlight.settled(target.subtract(pos),velocity)){stopped=true;break;}
            }
            check(stopped,"checked repair corridor did not settle at yaw "+yaw+", position="+pos);
            check(widest<.25,"quantized riding drift escaped the checked corridor at yaw "+yaw+": "+widest);
            for(int coast=0;coast<30;coast++){velocity=velocity.scale(.91);pos=pos.add(velocity);}
            check(pos.distanceTo(target)<.25,"released riding inertia drifted outside the checked arrival margin");
        }
        // Captured Y168 repair stop: END_CLIENT_TICK input reaches riding physics later.
        // Position advances before drag and tiny per-axis velocities are zeroed by entity physics.
        var landingInput=GhastFlight.class.getDeclaredMethod("landingInput",Input.class,boolean.class);landingInput.setAccessible(true);
        var captures=java.util.List.of(
            new Vec3[]{new Vec3(.0011363,.031356955,.1047169),new Vec3(-.000517,0,.00373282),new Vec3(0,.031356955,-.4910857)},
            // Captured Y186 stop: position is within20cm, but opposite corrections preserve riding inertia.
            new Vec3[]{new Vec3(.04681609,-.142918378,.050194709),new Vec3(.010719289,0,-.012474921),new Vec3(1.5940968,0,0)},
            // Captured Y237 stop: the 11.9cm height offset leaves less lateral parking room.
            new Vec3[]{new Vec3(-.12847339903,.11868317230563,.07396672026),new Vec3(-.00793347852,0,.00960803522),new Vec3(-1.02,.11868317230563,-3.54)});
        for(var capture:captures)for(float yaw:new float[]{68.95189f,89.03132f,130.6761f,0,37,-122.12f})for(int delay:new int[]{1,2,3})for(boolean routed:new boolean[]{false,true}){
            var controller=new GhastFlight();
            Vec3 pos=capture[0],velocity=capture[1];int stableTicks=0;
            var queued=new java.util.ArrayDeque<Input>();for(int i=0;i<delay;i++)queued.addLast(i==0?new Input(false,false,false,true,false,false,false):Input.EMPTY);
            boolean stopped=false;
            for(int tick=0;tick<1200;tick++){
                var delta=Vec3.ZERO.subtract(pos);Input requested;
                if(GhastFlight.settled(delta,velocity)){requested=Input.EMPTY;if(++stableTicks>=5){stopped=true;break;}}
                else{
                    stableTicks=0;
                    var steer=routed?GhastFlight.routeSteering(pos,capture[2],Vec3.ZERO,velocity):GhastFlight.steering(delta,velocity,false);
                    requested=steer.length()<.1?Input.EMPTY:(Input)landingInput.invoke(controller,GhastFlight.steeringInput(steer,yaw,false,false,false),delta.lengthSqr()<.25);
                }
                var applied=queued.removeFirst();queued.addLast(requested);
                velocity=new Vec3(Math.abs(velocity.x)<.003?0:velocity.x,0,Math.abs(velocity.z)<.003?0:velocity.z)
                    .add(acceleration(applied,yaw).scale(.03348227/.0310907));
                pos=pos.add(velocity);velocity=velocity.scale(.91);
            }
            check(stopped,"captured delayed riding input oscillated at yaw "+yaw+" with delay "+delay+", routed="+routed+", initial="+capture[0]+", position="+pos+", velocity="+velocity);
            for(int tick=0;tick<30;tick++){
                var applied=queued.removeFirst();queued.addLast(Input.EMPTY);
                velocity=new Vec3(Math.abs(velocity.x)<.003?0:velocity.x,0,Math.abs(velocity.z)<.003?0:velocity.z)
                    .add(acceleration(applied,yaw).scale(.03348227/.0310907));
                pos=pos.add(velocity);velocity=velocity.scale(.91);
            }
            check(pos.length()<.25,"queued riding input escaped the checked margin after parking");
            var forward=new Input(true,false,false,false,false,false,false);
            check(landingInput.invoke(controller,forward,false).equals(forward),"continuous printing was delayed by parking pulse control");
        }
        // Compose the actual coordinator speed policy with the real riding controller and delayed input.
        var speed=GhastBuilder.class.getDeclaredMethod("cruiseSpeed",double.class,double.class,int.class,boolean.class);speed.setAccessible(true);
        double transfer=(double)speed.invoke(null,6.25,4.92,0,false);
        check(transfer==.34,"a resumed empty transfer did not use the normal cruise limit");
        check((double)speed.invoke(null,6.25,4.92,1,true)==0,"printing at the reach edge lost its backlog brake");
        double dense=(double)speed.invoke(null,6.25,4.92,100,false);
        check(dense>=.06&&dense<transfer,"dense local printing did not slow independently of transfer");
        check((double)speed.invoke(null,6.25,5.8,100,false)<dense,"printing coverage ignored the actual vertical reach cost");
        int longest=0;double widestTransfer=0;
        for(float yaw:new float[]{141.9271f,0,37,-122.12f})for(int delay:new int[]{1,2,3}){
            var controller=new GhastFlight();
            var from=new Vec3(31.20222699372,.1370964876074,67.394989004155);
            var pos=from;var velocity=new Vec3(-.04,0,-.05);var direction=from.multiply(1,0,1).normalize();
            var queued=new java.util.ArrayDeque<Input>();for(int i=0;i<delay;i++)queued.addLast(Input.EMPTY);
            int stableTicks=0,arrival=0,middleTicks=0;double middleSpeed=0,widest=0;
            for(int tick=1;tick<=600;tick++){
                var delta=Vec3.ZERO.subtract(pos);Input requested;
                if(GhastFlight.settled(delta,velocity)){requested=Input.EMPTY;if(++stableTicks>=5){arrival=tick;break;}}
                else{
                    stableTicks=0;var steer=GhastFlight.routeSteering(pos,from,Vec3.ZERO,velocity,true);
                    requested=steer.length()<.1?Input.EMPTY:(Input)landingInput.invoke(controller,
                        GhastFlight.steeringInput(steer,yaw,false,false,velocity.horizontalDistance()>transfer),delta.lengthSqr()<.25);
                }
                var applied=queued.removeFirst();queued.addLast(requested);
                velocity=new Vec3(Math.abs(velocity.x)<.003?0:velocity.x,0,Math.abs(velocity.z)<.003?0:velocity.z)
                    .add(acceleration(applied,yaw).scale(.03348227/.0310907));
                pos=pos.add(velocity);velocity=velocity.scale(.91);
                var horizontal=pos.subtract(from).multiply(1,0,1);
                double along=horizontal.dot(direction);widest=Math.max(widest,horizontal.subtract(direction.scale(along)).length());
                if(pos.horizontalDistance()>20&&pos.horizontalDistance()<50){middleSpeed+=velocity.horizontalDistance();middleTicks++;}
            }
            check(arrival>0&&arrival<500,"captured74m native transfer still crawled or failed to park: yaw="+yaw+", delay="+delay+", ticks="+arrival);
            check(widest<.75,"faster transfer escaped its additional swept clearance: "+widest+", yaw="+yaw+", delay="+delay);
            check(middleTicks>0&&middleSpeed/middleTicks>(yaw==141.9271f?.22:.18),"long native transfer braked throughout its straight segment");
            for(int tick=0;tick<30;tick++){
                var applied=queued.removeFirst();queued.addLast(Input.EMPTY);
                velocity=new Vec3(Math.abs(velocity.x)<.003?0:velocity.x,0,Math.abs(velocity.z)<.003?0:velocity.z)
                    .add(acceleration(applied,yaw).scale(.03348227/.0310907));
                pos=pos.add(velocity);velocity=velocity.scale(.91);
            }
            check(pos.length()<.25,"faster transfer failed the released-inertia arrival margin");
            longest=Math.max(longest,arrival);widestTransfer=Math.max(widestTransfer,widest);
        }
        System.out.println("Passed captured74m native transfers with actual cruise policy: maxTicks="+longest+", maxCrossTrack="+widestTransfer+", delayed input1-3ticks");
        var stalled=GhastFlight.class.getDeclaredMethod("stalled",double.class);stalled.setAccessible(true);
        var oscillating=new GhastFlight();boolean detected=false;
        for(int tick=0;tick<122;tick++){
            var pos=new Vec3(-78966.6285+Math.sin(tick)*.01,238.918683,-37775.9293+Math.cos(tick)*.01);
            detected|=(boolean)stalled.invoke(oscillating,pos.distanceTo(new Vec3(-78966.6285,238,-37775.9293)));
        }
        check(detected,"captured Y237 oscillation bypassed recovery until the60-second waypoint timeout");
        var traveling=new GhastFlight();
        for(int tick=0;tick<1000;tick++)check(!(boolean)stalled.invoke(traveling,6-tick*.005),"slow continuous travel was mistaken for a stalled waypoint");
        var waypoint=GhastFlight.class.getDeclaredMethod("waypoint",Vec3.class);waypoint.setAccessible(true);waypoint.invoke(oscillating,Vec3.ZERO);
        check(!(boolean)stalled.invoke(oscillating,1.),"new waypoint inherited the previous stagnation counter");
        var rocking=new GhastFlight();detected=false;
        for(int tick=0;tick<125;tick++)detected|=(boolean)stalled.invoke(rocking,Math.hypot(.475,.35*Math.sin(tick*.07)));
        check(detected,"wide lateral rocking reset the timer despite no progress toward the Y148 working height");
        System.out.println("Passed swept waypoint, coasting, fixed-camera WASD and measured-inertia continuous cornering checks");
    }
}
