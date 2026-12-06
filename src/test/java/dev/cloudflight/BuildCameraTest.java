package dev.cloudflight;

import dev.cloudflight.building.BuildCamera;
import net.minecraft.util.Mth;

public final class BuildCameraTest {
    public static void main(String[] args) {
        if(Math.abs(Mth.wrapDegrees(BuildCamera.approachYaw(179,-179,.05f)+179))>.001)
            throw new AssertionError("camera took the long turn across the180-degree boundary");
        for(int fps:new int[]{10,20,60}) {
            float yaw=0,pitch=0;
            for(int frame=0;frame<fps*3;frame++) {
                float next=BuildCamera.approachYaw(yaw,90,1f/fps);
                if(Math.abs(Mth.wrapDegrees(next-yaw))>90f/fps+.001)throw new AssertionError("camera turn jumped");
                yaw=next;pitch=BuildCamera.approachPitch(pitch,25,1f/fps);
            }
            if(Math.abs(yaw-90)>.001 || Math.abs(pitch-25)>.001)throw new AssertionError("camera depends on render frame rate");
        }
        if(BuildCamera.approachYaw(20,90,0)!=20 || BuildCamera.approachPitch(10,25,0)!=10)
            throw new AssertionError("zero-time frame changed the view");
        System.out.println("Passed camera angle wrapping, bounded smooth turns and frame-rate independent25-degree pitch checks");
    }
}
