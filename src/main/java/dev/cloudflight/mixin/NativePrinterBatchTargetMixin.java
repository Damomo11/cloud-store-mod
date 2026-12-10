package dev.cloudflight.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cloudflight.building.GhastBuilder;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Only the requested cell comes from the batch. Placement guides can still read the support around it. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.printer.SchematicBlockContext",remap=false)
public abstract class NativePrinterBatchTargetMixin {
    @WrapOperation(method="<init>",at=@At(value="INVOKE",target="Lfi/dy/masa/litematica/world/WorldSchematic;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState flightConsole$batchTarget(WorldSchematic source,BlockPos pos,Operation<BlockState> original){
        var planned=GhastBuilder.plannedPrinterTarget(pos);
        return planned!=null?planned:original.call(source,pos);
    }
}
