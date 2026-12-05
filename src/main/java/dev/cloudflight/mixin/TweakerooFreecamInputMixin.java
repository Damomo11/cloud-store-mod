package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="fi.dy.masa.tweakeroo.util.CameraUtils",remap=false)
public abstract class TweakerooFreecamInputMixin {
    @Inject(method="shouldPreventPlayerInputs",at=@At("HEAD"),cancellable=true,require=0)
    private static void flightConsole$allowReachableBlockInput(CallbackInfoReturnable<Boolean> ci){if(HubFreecam.tweakerooInputs())ci.setReturnValue(false);}
}
