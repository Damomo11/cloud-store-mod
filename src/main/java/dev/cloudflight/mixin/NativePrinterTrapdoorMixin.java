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
    @ModifyArg(method="onBuildActionMissingBlock",at=@At(value="INVOKE",
        target="Lme/aleksilassila/litematica/printer/printer/action/Action;setSides(Ljava/util/Map;)Lme/aleksilassila/litematica/printer/printer/action/Action;"),index=0,require=0)
    private java.util.Map<net.minecraft.core.Direction,net.minecraft.world.phys.Vec3> flightConsole$doorHinge(
            java.util.Map<net.minecraft.core.Direction,net.minecraft.world.phys.Vec3> sides){
        var guide=(Guide)(Object)this;
        return GhastBuilder.active() && guide.requiredState.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
            ?GhastPlacement.doorSides(guide.requiredState):sides;
    }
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
