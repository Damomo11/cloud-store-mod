package net.minecraft.client;
public final class Minecraft {private static final Minecraft INSTANCE=new Minecraft();public Object level=new Object(),player=new Object(),camera=player;public Object getCameraEntity(){return camera;}public final net.minecraft.client.gui.Font font=new net.minecraft.client.gui.Font();public static Minecraft getInstance(){return INSTANCE;}}
