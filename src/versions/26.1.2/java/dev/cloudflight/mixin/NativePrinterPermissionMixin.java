package dev.cloudflight.mixin;
import dev.cloudflight.building.GhastBuilder;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** The native 26.1.2 printer yields outside the coordinator's printing phase. */
@Pseudo @Mixin(targets="me.aleksilassila.litematica.printer.utils.ConfigUtils",remap=false)
public abstract class NativePrinterPermissionMixin {
 @Inject(method="isPrinterEnable()Z",at=@At("HEAD"),cancellable=true)
 private static void flightConsole$permit(CallbackInfoReturnable<Boolean> result){if(GhastBuilder.active()&&!GhastBuilder.permits())result.setReturnValue(false);}
}
