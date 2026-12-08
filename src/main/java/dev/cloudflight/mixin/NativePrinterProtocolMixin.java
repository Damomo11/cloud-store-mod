package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Preserve real support clicks and native placement for states rejected by the server. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.utils.LitematicaUtils",remap=false)
public abstract class NativePrinterProtocolMixin {
    @Inject(method="isSchematicBlock(Lnet/minecraft/core/BlockPos;)Z",at=@At("HEAD"),cancellable=true,require=0)
    private static void flightConsole$mapSelection(BlockPos p,CallbackInfoReturnable<Boolean> result){
        if(GhastBuilder.stripActive())result.setReturnValue(GhastBuilder.contains(p));
    }
    @Inject(method="usePrecisionPlacement",at=@At("HEAD"),cancellable=true)
    private static void flightConsole$nativePlacement(BlockPos pos,BlockState state,CallbackInfoReturnable<Vec3> ci) {
        if(GhastBuilder.continuousPrinting() && GhastBuilder.nativePlacement(pos,state)) {
            GhastBuilder.record("printer_protocol_fallback",java.util.Map.of("position",pos.toShortString(),"wanted",state.toString()));
            ci.setReturnValue(null);
        }
    }
}
