package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastInventory;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep same-item batching while material exists; the builder owns subsequent cloud refill. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",remap=false)
public abstract class NativePrinterMaterialMixin {
    @Inject(method="hasPendingPlacement",at=@At("HEAD"),cancellable=true)
    private void flightConsole$carriedMaterialPriority(Item item,CallbackInfoReturnable<Boolean> ci) {
        if(GhastBuilder.active() && GhastInventory.counts(false).getOrDefault(item,0L)==0)ci.setReturnValue(false);
    }
}
