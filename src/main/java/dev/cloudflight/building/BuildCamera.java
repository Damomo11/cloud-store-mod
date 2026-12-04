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
    private static long lastFrame;
    private BuildCamera() {}
    public static float approachYaw(float current,float target,float seconds) {
        return current+Math.clamp(Mth.wrapDegrees(target-current),-120*seconds,120*seconds);
    }
    public static float approachPitch(float current,float target,float seconds) {
        return current+Math.clamp(target-current,-70*seconds,70*seconds);
    }
    public static View view(Entity entity,float vanillaYaw,float vanillaPitch) {
        var mc=Minecraft.getInstance();
        if(!BuildInput.locked() || entity!=mc.player || MinecraftCompat.screen(mc)!=null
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
