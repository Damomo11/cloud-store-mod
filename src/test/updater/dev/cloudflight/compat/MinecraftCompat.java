package dev.cloudflight.compat;
import net.minecraft.client.Minecraft;
/** The lifecycle fixture has no actual game UI. */
public class MinecraftCompat {public static Minecraft.Chat chat(Minecraft mc){return mc.gui.hud.getChat();}}
