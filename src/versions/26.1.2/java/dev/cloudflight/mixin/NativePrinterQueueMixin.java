package dev.cloudflight.mixin;
import dev.cloudflight.building.GhastBuilder;import net.minecraft.client.player.LocalPlayer;
import me.aleksilassila.litematica.printer.printer.ActionManager;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** Already queued actions must also stop when the task yields control. */
@Pseudo @Mixin(targets="me.aleksilassila.litematica.printer.printer.ActionManager",remap=false)
public abstract class NativePrinterQueueMixin {
 @Inject(method="sendQueue(Lnet/minecraft/client/player/LocalPlayer;)Lme/aleksilassila/litematica/printer/printer/ActionManager$SendResult;",at=@At("HEAD"),cancellable=true)
 private void flightConsole$queue(LocalPlayer player,CallbackInfoReturnable<ActionManager.SendResult> result){
  if(GhastBuilder.active()&&!GhastBuilder.permits()){((ActionManager)(Object)this).clearQueue();result.setReturnValue(ActionManager.SendResult.NO_QUEUED_ACTION);}
 }
}
