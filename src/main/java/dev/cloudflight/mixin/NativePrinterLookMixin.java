package dev.cloudflight.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastNativePlacement;
import me.aleksilassila.litematica.printer.mixin_extension.MultiPlayerGameModeExtension;
import me.aleksilassila.litematica.printer.printer.ActionManager;
import me.aleksilassila.litematica.printer.printer.PlayerLook;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Isolate click aim from EMT's movement-packet look override. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.printer.ActionManager",remap=false)
public abstract class NativePrinterLookMixin {
    @Shadow public PlayerLook look;
    @Unique private PlayerLook flightConsole$queuedLook;

    @Inject(method="setShift",at=@At("HEAD"),cancellable=true,require=0)
    private void flightConsole$noMountedShift(LocalPlayer player,boolean shift,CallbackInfo ci){
        if(GhastBuilder.active() && shift && player!=null && player.isPassenger())ci.cancel();
    }

    @Inject(method="setLook",at=@At("HEAD"),cancellable=true)
    private void flightConsole$isolateLook(PlayerLook aim,CallbackInfo ci) {
        if(GhastBuilder.active()){
            flightConsole$queuedLook=aim;
            look=null;
            ci.cancel();
        }
    }

    @Inject(method="clearQueue",at=@At("HEAD"))
    private void flightConsole$clearLook(CallbackInfo ci){flightConsole$queuedLook=null;}

    @Inject(method={"shouldWaitForServerLook","shouldDropStaleQueuedClick"},at=@At("HEAD"),cancellable=true,require=2,allow=2)
    private void flightConsole$immediateLook(CallbackInfoReturnable<Boolean> ci){
        if(GhastBuilder.active())ci.setReturnValue(false);
    }

    @WrapOperation(method="sendQueue",slice=@Slice(from=@At(value="INVOKE",target="Lme/aleksilassila/litematica/printer/printer/ActionManager;shouldWaitForServerLook(Lnet/minecraft/client/player/LocalPlayer;Lme/aleksilassila/litematica/printer/printer/QueuedClick;)Z")),
        at=@At(value="FIELD",opcode=Opcodes.GETFIELD,target="Lme/aleksilassila/litematica/printer/printer/ActionManager;look:Lme/aleksilassila/litematica/printer/printer/PlayerLook;"),require=2,allow=2)
    private PlayerLook flightConsole$hitDirection(ActionManager manager,Operation<PlayerLook> original){
        return GhastBuilder.active()?flightConsole$queuedLook:original.call(manager);
    }

    @WrapOperation(method="sendQueue",at=@At(value="INVOKE",target="Lme/aleksilassila/litematica/printer/mixin_extension/MultiPlayerGameModeExtension;litematica_printer$useItemOn(ZLnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult flightConsole$useAimed(MultiPlayerGameModeExtension mode,boolean predict,InteractionHand hand,
            BlockHitResult hit,Operation<InteractionResult> original,LocalPlayer player){
        var aim=flightConsole$queuedLook;
        if(!GhastBuilder.active() || aim==null)return original.call(mode,predict,hand,hit);
        return GhastNativePlacement.useAimed(player,aim.yaw(),aim.pitch(),()->original.call(mode,predict,hand,hit));
    }
}
