package dev.cloudflight.freecam;

/** Camera distance never adds to the body's server-provided interaction range. */
public final class FreecamLimits {
    private FreecamLimits(){}
    public static boolean within(double x,double y,double z,double hx,double hy,double hz,double reach){
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!Double.isFinite(hx)||!Double.isFinite(hy)||!Double.isFinite(hz)||!Double.isFinite(reach)||reach<0)return false;
        double dx=hx-x,dy=hy-y,dz=hz-z;return dx*dx+dy*dy+dz*dz<=reach*reach+1e-7;
    }
    public static double rayLength(double cameraToBody,double reach,int chunks){
        if(!Double.isFinite(cameraToBody)||!Double.isFinite(reach)||cameraToBody<0||reach<0)return 0;
        return Math.min(cameraToBody+reach+1,Math.max(64,Math.max(0,chunks)*16.0+32));
    }
    public static double[] movement(float yaw,float pitch,double forward,double right,double up,boolean fast){
        double y=Math.toRadians(yaw),p=Math.toRadians(pitch),c=Math.cos(p);
        double x=-Math.sin(y)*c*forward-Math.cos(y)*right;
        double z=Math.cos(y)*c*forward-Math.sin(y)*right;
        double vertical=-Math.sin(p)*forward+up;
        double length=Math.sqrt(x*x+vertical*vertical+z*z),speed=(fast?1.05:.35)/Math.max(1,length);
        return new double[]{x*speed,vertical*speed,z*speed};
    }
}
