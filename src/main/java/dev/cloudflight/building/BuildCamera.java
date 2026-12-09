package dev.cloudflight.building;

import net.minecraft.world.phys.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/** Visual pose only. The printer and riding physics always use the real player. */
public final class BuildCamera {
    public record View(float yaw,float pitch,Vec3 position) {}
    private static boolean initialized;
    private static float yaw,pitch;
    private static long lastFrame;
    private static Vec3 previous,position;
    private static int movement;
    static final int FORWARD=1,BACK=2,LEFT=4,RIGHT=8,UP=16,DOWN=32;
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
    static void begin(float initialYaw,float initialPitch){
        yaw=initialYaw;pitch=initialPitch;initialized=true;lastFrame=0;attach();
    }
    static void reset(){initialized=false;lastFrame=0;attach();}
    static void attach(){position=previous=null;movement=0;}
    static void detach(Vec3 eye){position=previous=eye;movement=0;}
    public static boolean detached(){return position!=null;}
    static void clearKeys(){movement=0;}
    static void key(int flag,boolean down){movement=down?movement|flag:movement&~flag;}
    public static void turn(double x,double y){
        if(!initialized)return;
        yaw=Mth.wrapDegrees(yaw+(float)x*.15f);pitch=Math.clamp(pitch+(float)y*.15f,-90f,90f);
    }
    static Vec3 step(int keys,float yaw){
        int forward=((keys&FORWARD)!=0?1:0)-((keys&BACK)!=0?1:0);
        int left=((keys&LEFT)!=0?1:0)-((keys&RIGHT)!=0?1:0);
        int up=((keys&UP)!=0?1:0)-((keys&DOWN)!=0?1:0);
        return Vec3.directionFromRotation(0,yaw).scale(forward)
            .add(Vec3.directionFromRotation(0,yaw-90).scale(left)).add(0,up,0).normalize().scale(.65);
    }
    static void tick(Minecraft mc){
        if(!detached())return;
        previous=position;
        if(!mc.isWindowActive()||mc.getWindow().isIconified()){clearKeys();return;}
        if(movement==0||mc.level==null)return;
        var next=position.add(step(movement,yaw));
        var block=BlockPos.containing(next);
        if(mc.level.hasChunkAt(block)&&mc.level.getWorldBorder().isWithinBounds(block))position=next;
    }
    public static View view(Entity entity,float vanillaYaw,float vanillaPitch,float partialTick){
        var mc=Minecraft.getInstance();
        if(!BuildInput.locked()||entity!=mc.player)return null;
        if(!initialized)begin(vanillaYaw,vanillaPitch);
        long now=System.nanoTime();
        float seconds=lastFrame==0?0:(float)Math.clamp((now-lastFrame)/1e9,0,.1);lastFrame=now;
        if(BuildInput.background()){
            var motion=GhastBuilder.cameraMotion();
            if(motion!=null&&motion.horizontalDistance()>.035){
                yaw=approachYaw(yaw,(float)Math.toDegrees(Math.atan2(-motion.x,motion.z)),seconds);
                pitch=approachPitch(pitch,25,seconds);
            }
        }
        return new View(yaw,pitch,detached()?previous.lerp(position,Math.clamp(partialTick,0f,1f)):null);
    }
}
