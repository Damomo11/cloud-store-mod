package dev.cloudflight.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Leave Litematica's one-shot world save available until the actual world unload. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.compat26_3.PrinterAccess",remap=false)
public abstract class LegacyProjectionSaveMixin {
    @Redirect(method="configure",at=@At(value="INVOKE",target="Lfi/dy/masa/litematica/data/DataManager;save()V"))
    private static void flightConsole$deferProjectionSave() {}
}
