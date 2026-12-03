import dev.cloudflight.GlidePhysics;

/** Offline kinematics only; no client connection and no player control. */
public final class BrakeComparison {
    public static void main(String[] args){
        System.out.println("initial_bps,policy,seconds_to_12bps,path_blocks,forward_blocks,lateral_blocks");
        for(double speed:new double[]{60,120,200,240})for(String policy:new String[]{"reverse_velocity","front_back_every_tick","reverse_plus_minus_45","left_right_90"}){
            double[] velocity={0,-.18,speed/20};double x=0,z=0,path=0;int tick=0;
            for(;tick<200&&Math.hypot(velocity[0],velocity[2])>.6;tick++){
                double bearing=Math.toDegrees(Math.atan2(-velocity[0],velocity[2]));
                double yaw=switch(policy){
                    case "front_back_every_tick" -> (tick%2==0?180:0);
                    case "reverse_plus_minus_45" -> bearing+180+(tick%2==0?45:-45);
                    case "left_right_90" -> bearing+(tick%2==0?90:-90);
                    default -> bearing+180;
                };
                GlidePhysics.step(velocity,yaw,0);x+=velocity[0];z+=velocity[2];path+=Math.hypot(velocity[0],velocity[2]);
            }
            System.out.printf(java.util.Locale.ROOT,"%.0f,%s,%.2f,%.3f,%.3f,%.3f%n",speed,policy,tick/20d,path,z,x);
        }
    }
}
