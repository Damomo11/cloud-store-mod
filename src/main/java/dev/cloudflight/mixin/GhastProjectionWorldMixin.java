package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Range printer reads the same placement snapshot as the active construction plan. */
@Pseudo
@Mixin(targets={
    "me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",
    "me.aleksilassila.litematica.printer.handler.handlers.GuiHandler",
    "me.aleksilassila.litematica.printer.handler.ClientPlayerTickHandler",
    "me.aleksilassila.litematica.printer.printer.PrintTaskController",
    "me.aleksilassila.litematica.printer.printer.PrintOrderController",
    "me.aleksilassila.litematica.printer.enums.BlockPrintState",
    "me.aleksilassila.litematica.printer.compat26_3.PrinterAccess"
},remap=false)
public abstract class GhastProjectionWorldMixin {
    // The 26.3 printer also exposes a direct target lookup outside SchematicBlockContext.
    @Inject(method="desired(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",at=@At("HEAD"),cancellable=true,require=0)
    private static void flightConsole$batchDesired(BlockPos pos,CallbackInfoReturnable<BlockState> result){
        var planned=GhastBuilder.plannedPrinterTarget(pos);if(planned!=null)result.setReturnValue(planned);
    }
    @Redirect(method="*",at=@At(value="INVOKE",target="Lfi/dy/masa/litematica/world/SchematicWorldHandler;getSchematicWorld()Lfi/dy/masa/litematica/world/WorldSchematic;"),require=0)
    private static WorldSchematic flightConsole$buildingTargetWorld() {
        var world=GhastBuilder.projectionWorld();
        return world==null?SchematicWorldHandler.getSchematicWorld():world;
    }
}
