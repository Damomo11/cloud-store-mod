package dev.cloudflight.mixin;
import dev.cloudflight.building.GhastBuilder;import dev.cloudflight.building.GhastMiningGuard;import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** Apply the shared bound-mount and body-clearance guard to native 26.1.2 mining. */
@Pseudo @Mixin(targets="me.aleksilassila.litematica.printer.utils.BreakUtils",remap=false)
public abstract class NativePrinterMiningMixin {
 @Inject(method="canBreakBlock(Lnet/minecraft/core/BlockPos;)Z",at=@At("HEAD"),cancellable=true)
 private static void flightConsole$mining(BlockPos target,CallbackInfoReturnable<Boolean> result){if(GhastBuilder.active()&&!GhastMiningGuard.safe(target))result.setReturnValue(false);}
}
