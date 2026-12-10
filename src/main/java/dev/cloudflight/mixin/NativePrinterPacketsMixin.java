package dev.cloudflight.mixin;

import dev.cloudflight.building.*;
import dev.cloudflight.compat.MinecraftCompat;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Server receipt listener only; it never plans or sends construction clicks. */
@Mixin(value=ClientPacketListener.class,remap=false)
public abstract class NativePrinterPacketsMixin {
    @Inject(method="handleBlockUpdate",at=@At("TAIL"))
    private void single(ClientboundBlockUpdatePacket p,CallbackInfo ci){
        if(GhastPacketTrace.applied(this,p))GhastBuilder.blockEcho(p.getPos(),p.getBlockState());
    }
    @Inject(method="handleChunkBlocksUpdate",at=@At("TAIL"))
    private void section(ClientboundSectionBlocksUpdatePacket p,CallbackInfo ci){
        if(GhastPacketTrace.applied(this,p))p.runUpdates(GhastBuilder::blockEcho);
    }
    @Inject(method="handleLevelChunkWithLight",at=@At("TAIL"))
    private void chunk(ClientboundLevelChunkWithLightPacket p,CallbackInfo ci){
        if(GhastPacketTrace.applied(this,p))GhastBuilder.chunkSnapshot(MinecraftCompat.chunkX(p),MinecraftCompat.chunkZ(p));
    }
}
