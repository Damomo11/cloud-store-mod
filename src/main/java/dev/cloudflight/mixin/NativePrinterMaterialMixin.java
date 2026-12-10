package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastInventory;
import java.util.concurrent.atomic.AtomicReference;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import me.aleksilassila.litematica.printer.printer.action.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep same-item batching while material exists; the builder owns subsequent cloud refill. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",remap=false)
public abstract class NativePrinterMaterialMixin {
    @Shadow private Action action;
    @Shadow private SchematicBlockContext ctx;
    @Inject(method="executeIteration",at=@At("HEAD"),cancellable=true)
    private void flightConsole$workMaterials(BlockPos pos,AtomicReference<Boolean> skip,CallbackInfo ci) {
        if(!GhastBuilder.active())return;
        var items=action.getRequiredItems(ctx.requiredState.getBlock());
        GhastBuilder.observeWorkItems(pos,ctx.currentState,items);
        if(GhastBuilder.waitingForMaterialSwitch(ctx.currentState,items))ci.cancel();
    }
    @Inject(method="hasPendingPlacement",at=@At("HEAD"),cancellable=true)
    private void flightConsole$carriedMaterialPriority(Item item,CallbackInfoReturnable<Boolean> ci) {
        if(GhastBuilder.active() && GhastInventory.counts(false).getOrDefault(item,0L)==0)ci.setReturnValue(false);
    }
}
