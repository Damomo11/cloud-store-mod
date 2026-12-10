package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildCamera;
import dev.cloudflight.building.BuildInput;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Presentation only; hiding the observer hand does not control construction. */
@Mixin(value=GameRenderer.class,remap=false)
public abstract class NativePrinterObserverHandsMixin {
    @Inject(method="renderItemInHand",at=@At("HEAD"),cancellable=true)
    private void flightConsole$observerHands(CallbackInfo ci){
        if(BuildInput.locked()&&BuildCamera.detached())ci.cancel();
    }
}
