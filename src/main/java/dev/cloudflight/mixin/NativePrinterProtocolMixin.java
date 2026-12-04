package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastPrinter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The tested server still needs native placement and look handling for ladders. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.utils.LitematicaUtils",remap=false)
public abstract class NativePrinterProtocolMixin {
    @Inject(method="usePrecisionPlacement",at=@At("HEAD"),cancellable=true)
    private static void flightConsole$nativePlacement(BlockPos pos,BlockState state,CallbackInfoReturnable<Vec3> ci) {
        if(GhastBuilder.continuousPrinting() && GhastPrinter.requiresLook(state)) {
            GhastBuilder.record("printer_protocol_fallback",java.util.Map.of("position",pos.toShortString(),"wanted",state.toString()));
            ci.setReturnValue(null);
        }
    }
}
