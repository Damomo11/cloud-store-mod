package dev.cloudflight.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.InteractionHand;

/** Version-specific Minecraft calls; application behavior is shared across both builds. */
public final class MinecraftCompat {
    public static int chunkX(net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket p){return p.getX();}
    public static int chunkZ(net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket p){return p.getZ();}

    private MinecraftCompat() {}
    public static InputConstants.Type keyboard() { return InputConstants.Type.KEYSYM; }
    public static Screen screen(Minecraft mc) { return mc.gui == null ? null : mc.gui.screen(); }
    public static void setScreen(Minecraft mc, Screen screen) { mc.gui.setScreen(screen); }
    public static ChatComponent chat(Minecraft mc) { return mc.gui.hud.getChat(); }
    public static void overlay(Minecraft mc, Component text) { mc.gui.hud.setOverlayMessage(text,false); }
    public static boolean matches(KeyMapping mapping, InputConstants.Key key) { return net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mapping).equals(key); }
    public static ItemStackTemplate unitStack(ItemStack stack) { return ItemStackTemplate.fromNonEmptyStack(stack).withCount(1); }
    public static BlockHitResult hit(ServerboundUseItemOnPacket packet) { return packet.getHitResult(); }
    public static InteractionHand hand(ServerboundUseItemOnPacket packet) { return packet.getHand(); }
    public static int sequence(ServerboundUseItemOnPacket packet) { return packet.getSequence(); }
    public static int[] removedEntities(net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket packet) { return packet.getEntityIds().toIntArray(); }
}
