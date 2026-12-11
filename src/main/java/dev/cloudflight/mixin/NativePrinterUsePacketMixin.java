package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ClientCommonPacketListenerImpl.class,remap=false)
public abstract class NativePrinterUsePacketMixin {
    @Inject(method="send",at=@At(value="INVOKE",target="Lnet/minecraft/network/Connection;send(Lnet/minecraft/network/protocol/Packet;)V",shift=At.Shift.AFTER))
    private void flightConsole$sentUse(Packet<?> packet,CallbackInfo ci){
        if(packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundUseItemPacket)GhastBuilder.sentUse(packet);
    }
}
