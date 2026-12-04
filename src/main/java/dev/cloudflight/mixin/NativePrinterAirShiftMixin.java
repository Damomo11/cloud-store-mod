package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

/** This eight-argument call is the air-placement branch, which requires a replaceable target. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.printer.action.Action",remap=false)
public abstract class NativePrinterAirShiftMixin {
    @ModifyArg(method="queueAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;ZLnet/minecraft/client/player/LocalPlayer;[Lnet/minecraft/world/item/Item;)Lme/aleksilassila/litematica/printer/printer/action/Action;",
        at=@At(value="INVOKE",target="Lme/aleksilassila/litematica/printer/printer/ActionManager;queueClick(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/world/phys/Vec3;ZI[Lnet/minecraft/world/item/Item;Lme/aleksilassila/litematica/printer/printer/ActionManager$ActionSource;Z)Z"),index=3)
    private boolean flightConsole$airPlacementShift(boolean shift) {
        return GhastBuilder.continuousPrinting()?false:shift;
    }
}
