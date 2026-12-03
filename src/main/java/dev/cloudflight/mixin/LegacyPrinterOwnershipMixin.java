package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The optional legacy controller shares EMT's work switch and must yield its tick. */
@Pseudo
@Mixin(targets="dev.moar.tsl.CloudLayerPrinter",remap=false)
public abstract class LegacyPrinterOwnershipMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private static void flightConsole$yieldToGhastBuilder(Minecraft client,CallbackInfo ci) {
        if(GhastBuilder.active())ci.cancel();
    }
}
