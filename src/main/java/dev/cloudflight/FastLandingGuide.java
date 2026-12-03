package dev.cloudflight;

/** A direct descending intercept; damage is permitted, but a precise stopping point is required. */
public final class FastLandingGuide {
    public record Plan(double pitch,double error,double stoppingError,double impactSpeed,double fallDistance,int ticks) {}
    private static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    private static double wrap(double v){return((v+180)%360+360)%360-180;}
    public static double yaw(double x,double z,double vx,double vz,double goalX,double goalZ){
        return Math.toDegrees(Math.atan2(-(goalX-x-vx*4.2),goalZ-z-vz*4.2));
    }
    public static Plan choose(double x,double y,double z,double vx,double vy,double vz,double currentYaw,double currentPitch,double goalX,double goalY,double goalZ){
        Plan best=null;
        for(double pitch=89;pitch>=40;pitch-=1){
            Plan p=predict(x,y,z,vx,vy,vz,currentYaw,currentPitch,pitch,goalX,goalY,goalZ);
            if(p.error<=.55&&p.stoppingError<=.35&&p.impactSpeed<=.3&&(best==null||p.ticks<best.ticks||p.ticks==best.ticks&&p.stoppingError<best.stoppingError))best=p;
        }
        return best;
    }
    public static Plan predict(double x,double y,double z,double vx,double vy,double vz,double currentYaw,double currentPitch,double pitch,double goalX,double goalY,double goalZ){
        double[] v={vx,vy,vz};double fall=1;
        for(int tick=1;tick<=400;tick++){
            double desired=yaw(x,z,v[0],v[2],goalX,goalZ);
            currentYaw+=clamp(wrap(desired-currentYaw),-180,180);currentPitch+=clamp(pitch-currentPitch,-30,30);
            GlidePhysics.step(v,currentYaw,currentPitch);x+=v[0];y+=v[1];z+=v[2];
            if(v[1]>-.5)fall=1;else fall+=Math.max(0,-v[1]);
            if(y<=goalY)return new Plan(pitch,Math.hypot(x-goalX,z-goalZ),Math.hypot(x+v[0]*2.3-goalX,z+v[2]*2.3-goalZ),Math.hypot(v[0],v[2]),fall,tick);
        }
        return new Plan(pitch,1e6,1e6,1e6,1e6,400);
    }
    public static double leadDistance(double height,double vy,double speed,double pitch){
        double[] v={0,vy,speed};double y=height,distance=0;
        for(int tick=0;tick<400&&y>0;tick++){
            pitch+=clamp(89-pitch,-30,30);GlidePhysics.step(v,0,pitch);y+=v[1];distance+=v[2];
        }
        return Math.max(60,distance*.8);
    }
}
