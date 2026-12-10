package dev.cloudflight.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.cloudflight.building.GhastBuilder;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Filter the block model, block entity and mismatch overlay together, at mesh compilation. */
@Pseudo
@Mixin(targets="fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo",remap=false)
public abstract class NativePrinterBatchRenderMixin {
    @Inject(method="renderBlocksAndOverlay",at=@At("HEAD"),cancellable=true)
    private void flightConsole$visibleWork(CallbackInfo ci,@Local(argsOnly=true) BlockPos pos){
        if(!GhastBuilder.visibleInProjection(pos))ci.cancel();
    }
}
