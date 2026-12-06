package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/** Render-only travel view. Never changes player rotation, riding input or packets. */
public final class BuildCamera {
    public record View(float yaw,float pitch) {}
    private static boolean following;
    private static float yaw,pitch;
    private static long lastFrame, preciseUntil;
    private BuildCamera() {}
    public static float approachYaw(float current,float target,float seconds) {
        return current+turn(Mth.wrapDegrees(target-current),seconds,90);
    }
    public static float approachPitch(float current,float target,float seconds) {
        return current+turn(target-current,seconds,55);
    }
    private static float turn(float error,float seconds,float limit) {
        if(seconds<=0)return 0;
        float distance=Math.abs(error);
        float step=distance<=2 ? distance : (float)(distance*-Math.expm1(-6*seconds));
        return Math.copySign(Math.min(step,limit*seconds),error);
    }
    /** A native printer look is part of its placement transaction. */
    public static void placementLook() {
        preciseUntil=System.nanoTime()+175_000_000L;
        following=false;
    }
    public static View view(Entity entity,float vanillaYaw,float vanillaPitch) {
        var mc=Minecraft.getInstance();
        if(System.nanoTime()<preciseUntil || !BuildInput.locked() || entity!=mc.player || MinecraftCompat.screen(mc)!=null
                || !mc.options.getCameraType().isFirstPerson()) {
            following=false;lastFrame=0;return null;
        }
        var motion=GhastBuilder.cameraMotion();
        boolean moving=motion!=null && motion.horizontalDistance()>.035;
        if(!following && !moving)return null;
        long now=System.nanoTime();
        if(!following){yaw=vanillaYaw;pitch=vanillaPitch;lastFrame=now;following=true;}
        float seconds=(float)Math.clamp((now-lastFrame)/1e9,0,.1);lastFrame=now;
        float targetYaw=motion==null?vanillaYaw:moving?(float)Math.toDegrees(Math.atan2(-motion.x,motion.z)):yaw;
        float targetPitch=motion==null?vanillaPitch:25;
        yaw=approachYaw(yaw,targetYaw,seconds);pitch=approachPitch(pitch,targetPitch,seconds);
        if(motion==null && Math.abs(Mth.wrapDegrees(yaw-vanillaYaw))<.1 && Math.abs(pitch-vanillaPitch)<.1) {
            following=false;return null;
        }
        return new View(yaw,pitch);
    }
}
