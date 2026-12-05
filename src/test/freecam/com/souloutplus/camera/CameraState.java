package com.souloutplus.camera;
import net.minecraft.client.Minecraft;import net.minecraft.world.entity.Entity;
public class CameraState {public static Entity camera;public static boolean isSoulOut(){return camera!=null;}public static Entity getCamera(){return camera;}public static void toggle(){var mc=Minecraft.getInstance();camera=camera==null?new Entity():null;mc.setCameraEntity(camera==null?mc.player:camera);}}
