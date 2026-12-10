package dev.cloudflight.mixin;

import dev.cloudflight.building.*;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Server receipt listener only; it never plans or sends construction clicks. */
@Mixin(value=ClientPacketListener.class,remap=false)
public abstract class NativePrinterPacketsMixin {
    private void inventoryReceipt(Object packet){
        if(GhastPacketTrace.applied(this,packet))GhastBuilder.inventoryReceipt(packet);
    }
    @Inject(method="handleContainerSetSlot",at=@At("TAIL"))
    private void slot(ClientboundContainerSetSlotPacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleSetCursorItem",at=@At("TAIL"))
    private void cursor(ClientboundSetCursorItemPacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleContainerContent",at=@At("TAIL"))
    private void content(ClientboundContainerSetContentPacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleSetPlayerInventory",at=@At("TAIL"))
    private void playerSlot(ClientboundSetPlayerInventoryPacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleOpenScreen",at=@At("TAIL"))
    private void open(ClientboundOpenScreenPacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleContainerClose",at=@At("TAIL"))
    private void close(ClientboundContainerClosePacket packet,CallbackInfo ci){inventoryReceipt(packet);}
    @Inject(method="handleBlockUpdate",at=@At("TAIL"))
    private void single(ClientboundBlockUpdatePacket p,CallbackInfo ci){
        GhastPacketTrace.worldApplied(this,p);
    }
    @Inject(method="handleChunkBlocksUpdate",at=@At("TAIL"))
    private void section(ClientboundSectionBlocksUpdatePacket p,CallbackInfo ci){
        GhastPacketTrace.worldApplied(this,p);
    }
    @Inject(method="handleLevelChunkWithLight",at=@At("TAIL"))
    private void chunk(ClientboundLevelChunkWithLightPacket p,CallbackInfo ci){
        GhastPacketTrace.worldApplied(this,p);
    }
}
