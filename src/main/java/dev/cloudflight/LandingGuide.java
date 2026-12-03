package dev.cloudflight;

/** Predicts a smooth, fixed-heading glide using the vanilla elytra equations. */
public final class LandingGuide {
    public record Plan(double yaw, double pitch, double error, double fallDistance, int ticks) {}
    private static double clamp(double x,double low,double high){return Math.max(low,Math.min(high,x));}
    private static double wrap(double x){return((x+180)%360+360)%360-180;}

    public static Plan choose(double x,double y,double z,double vx,double vy,double vz,
                              double currentYaw,double currentPitch,double goalX,double goalY,double goalZ){
        double bearing=Math.toDegrees(Math.atan2(-(goalX-x),goalZ-z));
        Plan best=null;double cost=Double.POSITIVE_INFINITY;
        for(double yaw=bearing-3;yaw<=bearing+3.01;yaw+=1){
            for(double pitch=-80;pitch<=80.01;pitch+=2){
                Plan p=predict(x,y,z,vx,vy,vz,currentYaw,currentPitch,yaw,pitch,goalX,goalY,goalZ);
                double c=cost(p);if(c<cost){cost=c;best=p;}
            }
        }
        if(best==null)throw new IllegalStateException("No landing trajectory");
        Plan coarse=best;
        for(double yaw=coarse.yaw-.3;yaw<=coarse.yaw+.301;yaw+=.03){
            for(double pitch=coarse.pitch-2;pitch<=coarse.pitch+2.001;pitch+=.08){
                Plan p=predict(x,y,z,vx,vy,vz,currentYaw,currentPitch,yaw,pitch,goalX,goalY,goalZ);
                double c=cost(p);if(c<cost){cost=c;best=p;}
            }
        }
        return best;
    }
    private static double cost(Plan p){
        return p.error*p.error+Math.pow(Math.max(0,p.fallDistance-2.8),2)*10000+p.ticks*.000001;
    }
    public static Plan predict(double x,double y,double z,double vx,double vy,double vz,
                               double yaw,double pitch,double targetYaw,double targetPitch,
                               double goalX,double goalY,double goalZ){
        double fall=1;double[] velocity={vx,vy,vz};
        for(int tick=1;tick<=1600;tick++){
            yaw+=clamp(wrap(targetYaw-yaw),-3,3);pitch+=clamp(targetPitch-pitch,-3,3);
            GlidePhysics.step(velocity,yaw,pitch);vx=velocity[0];vy=velocity[1];vz=velocity[2];x+=vx;y+=vy;z+=vz;
            if(vy>-.5)fall=1;else fall+=Math.max(0,-vy);
            if(y<=goalY)return new Plan(targetYaw,targetPitch,Math.hypot(x-goalX,z-goalZ),fall,tick);
        }
        return new Plan(targetYaw,targetPitch,1e6,1e6,1600);
    }
}
