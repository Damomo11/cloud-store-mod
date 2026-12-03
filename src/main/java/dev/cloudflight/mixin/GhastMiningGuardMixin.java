package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastMiningGuard;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.compat26_3.MiningGuard",remap=false)
public abstract class GhastMiningGuardMixin {
    @Inject(method="safe",at=@At("HEAD"),cancellable=true)
    private static void flightConsole$guardMountedRepair(BlockPos target,CallbackInfoReturnable<Boolean> ci) {
        if(GhastBuilder.active())ci.setReturnValue(GhastMiningGuard.safe(target));
    }
}
