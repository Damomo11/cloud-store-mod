package dev.cloudflight.mixin;

import dev.cloudflight.reconnect.AutoReconnect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ConnectScreen.class, remap=false)
public abstract class ReconnectTargetMixin {
    @Inject(method="startConnecting", at=@At("HEAD"), remap=false)
    private static void rememberTarget(Screen parent, Minecraft client, ServerAddress address,
            ServerData data, boolean quickPlay, TransferState transfer, CallbackInfo ci) {
        AutoReconnect.remember(data);
    }
}
