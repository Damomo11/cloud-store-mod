package dev.cloudflight.mixin;

import dev.cloudflight.building.*;
import me.aleksilassila.litematica.printer.enums.BlockMatchResult;
import me.aleksilassila.litematica.printer.guide.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Let the printer's guarded break/rebuild path handle intrinsic placement errors. */
@Pseudo
@Mixin(targets={"me.aleksilassila.litematica.printer.guide.guides.TrapDoorGuide","me.aleksilassila.litematica.printer.guide.guides.DoorGuide","me.aleksilassila.litematica.printer.guide.guides.FenceGateGuide","me.aleksilassila.litematica.printer.guide.guides.LeverGuide"},remap=false)
public abstract class NativePrinterTrapdoorMixin {
    @Inject(method="onBuildActionWrongState",at=@At("HEAD"),cancellable=true)
    private void flightConsole$rebuild(BlockMatchResult match,CallbackInfoReturnable<Result> ci){
        var guide=(Guide)(Object)this;
        if(GhastBuilder.permits() && GhastBuilder.contains(guide.blockPos)
                && (GhastBuildTools.trapdoorRebuild(guide.requiredState,guide.currentState)
                    || GhastBuildTools.doorRebuild(guide.requiredState,guide.currentState)
                    || GhastBuildTools.fenceGateRebuild(guide.requiredState,guide.currentState)
                    || GhastPlacement.rebuild(guide.requiredState,guide.currentState)))ci.setReturnValue(Result.PASS);
    }
}
