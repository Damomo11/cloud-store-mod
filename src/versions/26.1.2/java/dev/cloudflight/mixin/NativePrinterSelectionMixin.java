package dev.cloudflight.mixin;
import dev.cloudflight.building.GhastBuilder;import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** Keep the native printer inside the selected projection and visible construction layers. */
@Pseudo @Mixin(targets="me.aleksilassila.litematica.printer.utils.LitematicaUtils",remap=false)
public abstract class NativePrinterSelectionMixin {
 @Inject(method="isSchematicBlock(Lnet/minecraft/core/BlockPos;)Z",at=@At("HEAD"),cancellable=true)
 private static void flightConsole$selection(BlockPos pos,CallbackInfoReturnable<Boolean> result){if(GhastBuilder.stripActive()){result.setReturnValue(GhastBuilder.contains(pos));return;}if(GhastBuilder.active()&&!GhastBuilder.contains(pos))result.setReturnValue(false);}
}
