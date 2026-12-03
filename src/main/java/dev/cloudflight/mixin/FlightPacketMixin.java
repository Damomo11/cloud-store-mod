package dev.cloudflight.mixin;

import dev.cloudflight.FlightNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ClientPacketListener.class,remap=false)
public abstract class FlightPacketMixin {
    @Inject(method="handleSetTime",at=@At("TAIL"),remap=false)
    private void flightTime(ClientboundSetTimePacket packet,CallbackInfo ci){
        FlightNetwork.CLOCK.time(Minecraft.getInstance().level,packet.gameTime(),System.nanoTime());
    }
    @Inject(method="handlePongResponse",at=@At("TAIL"),remap=false)
    private void flightPong(ClientboundPongResponsePacket packet,CallbackInfo ci){FlightNetwork.CLOCK.pong(Util.getMillis()-packet.time());}
    @Inject(method="handleMovePlayer",at=@At("TAIL"),remap=false)
    private void flightCorrection(ClientboundPlayerPositionPacket packet,CallbackInfo ci){FlightNetwork.correction();}
    @Inject(method="handleEntityEvent",at=@At("TAIL"),remap=false)
    private void flightTotem(ClientboundEntityEventPacket packet,CallbackInfo ci){
        Minecraft mc=Minecraft.getInstance();
        if(packet.getEventId()==35&&mc.level!=null&&packet.getEntity(mc.level)==mc.player)FlightNetwork.totem();
    }
}
