package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** External EMT switch guard: manual hotkeys cannot start its worker while the builder owns the session. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.utils.ConfigUtils",remap=false)
public abstract class NativePrinterOwnershipMixin {
    @Inject(method="isPrinterEnable",at=@At("HEAD"),cancellable=true)
    private static void flightConsole$yieldToExecutor(CallbackInfoReturnable<Boolean> result){
        if(GhastBuilder.active() && (!GhastBuilder.usesEmt() || !GhastBuilder.permits()))result.setReturnValue(false);
    }
}
