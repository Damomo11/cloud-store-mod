package dev.cloudflight;

import java.lang.reflect.*;

public final class FastLandingTest {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    private static double wrap(double v){return((v+180)%360+360)%360-180;}
    public record Stack(String getItem,int getCount) {}
    public record Inventory(Stack[] stacks){public int getContainerSize(){return stacks.length;}public Stack getItem(int i){return stacks[i];}}
    public static void main(String[] args)throws Exception{
        check(!FlightOptions.DEFAULT.fastMode(),"Default remains ordinary mode");
        for(double height:new double[]{47,175})for(double speed:new double[]{3,6,10,12})for(double distance:new double[]{70,120,180}){
            var plan=FastLandingGuide.choose(.4,height,0,0,-.18,speed,0,0,0,0,distance);
            check(plan!=null,"Direct intercept available: "+height+"/"+speed+"/"+distance);
            check(plan.error()<=.55&&plan.stoppingError()<=.35,"Touchdown and remaining slide both fit the destination");
            check(plan.fallDistance()>2.8,"Fast mode permits the descending impact instead of silently selecting a gentle landing");
        }
        for(double angle:new double[]{0,45,130,-170})for(double speed:new double[]{6,10}){
            double radians=Math.toRadians(angle),goalX=-Math.sin(radians)*150,goalZ=Math.cos(radians)*150;
            double x=.15,y=175,z=-.1,yaw=angle,pitch=0;double[] v={-Math.sin(radians)*speed,-.18,Math.cos(radians)*speed};
            var plan=FastLandingGuide.choose(x,y,z,v[0],v[1],v[2],yaw,pitch,goalX,0,goalZ);
            check(plan!=null,"Initial diagonal intercept exists");
            int tick=0;
            while(y>0&&tick++<200){
                if(tick==15){x+=.12;z-=.09;}
                if(tick%4==0&&y>4){var adjusted=FastLandingGuide.choose(x,y,z,v[0],v[1],v[2],yaw,pitch,goalX,0,goalZ);if(adjusted!=null)plan=adjusted;}
                yaw+=wrap(FastLandingGuide.yaw(x,z,v[0],v[2],goalX,goalZ)-yaw);pitch+=clamp(plan.pitch()-pitch,-30,30);
                GlidePhysics.step(v,yaw,pitch);x+=v[0];y+=v[1];z+=v[2];
            }
            check(tick<200&&Math.hypot(x-goalX,z-goalZ)<.8,"Closed-loop descent retains the intended landing point after a small correction");
        }
        check(FlightController.expectedFastImpact(true,"fast_drop",true,false,true,.01,.3),"Expected target-ground impact is accepted");
        check(!FlightController.expectedFastImpact(false,"fast_drop",true,false,true,.01,.3),"Ordinary flight still stops on health loss");
        check(!FlightController.expectedFastImpact(true,"cruise",true,false,true,.01,.3),"Cruise damage cannot be excused by fast mode");
        check(!FlightController.expectedFastImpact(true,"fast_drop",false,false,true,.01,.3),"Unverified ground is never an approved impact");
        check(!FlightController.expectedFastImpact(true,"fast_drop",true,true,true,.01,.3),"Subsequent damage is not repeatedly ignored");
        check(!FlightController.expectedFastImpact(true,"fast_drop",true,false,false,.01,.3),"Airborne damage retains the stop guard");
        check(!FlightController.expectedFastImpact(true,"fast_drop",true,false,true,0,4),"Wrong-position impact retains the stop guard");
        check(FlightController.recentContactSupported(.27,0,true),"A late totem packet may briefly clear grounded state after confirmed contact");
        check(!FlightController.recentContactSupported(2,0,true),"Contact grace expires instead of allowing indefinite airborne damage");
        check(!FlightController.recentContactSupported(.27,.1,true),"A player above the ground is outside contact grace");
        check(!FlightController.recentContactSupported(.27,0,false),"Missing physical support cannot be excused as packet delay");
        var controller=new FlightController();Field inventory=FlightController.class.getDeclaredField("inventory");inventory.setAccessible(true);
        inventory.set(controller,new Inventory(new Stack[]{new Stack("minecraft:stone",64),new Stack("minecraft:totem_of_undying",1),new Stack("minecraft:totem_of_undying",2)}));
        Method count=FlightController.class.getDeclaredMethod("countTotems");count.setAccessible(true);
        check((int)count.invoke(controller)==3,"Totems in the inventory are counted without requiring either hand");
        inventory.set(controller,new Inventory(new Stack[]{new Stack("minecraft:stone",64)}));
        check((int)count.invoke(controller)==0,"Other items cannot satisfy the totem prerequisite");
        System.out.println("Passed "+checks+" direct-descent, impact boundary, mode and inventory checks");
    }
}
