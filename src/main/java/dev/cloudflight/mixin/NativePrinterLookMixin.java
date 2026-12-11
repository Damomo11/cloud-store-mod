package dev.cloudflight.mixin;

import dev.cloudflight.building.GhastBuilder;
import me.aleksilassila.litematica.printer.printer.ActionManager;
import me.aleksilassila.litematica.printer.printer.PlayerLook;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** V3 already carries orientation; leave the riding camera and movement heading alone. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.printer.ActionManager",remap=false)
public abstract class NativePrinterLookMixin {
    @Inject(method="setShift",at=@At("HEAD"),cancellable=true,require=0)
    private void flightConsole$noMountedShift(LocalPlayer player,boolean shift,CallbackInfo ci){
        if(GhastBuilder.active() && shift && player!=null && player.isPassenger())ci.cancel();
    }

    @Inject(method="setLook",at=@At("HEAD"),cancellable=true)
    private void flightConsole$protocolLook(PlayerLook look,CallbackInfo ci) {
        var manager=(ActionManager)(Object)this;
        if(GhastBuilder.continuousPrinting() && manager.useProtocol) {
            manager.look=null;
            if(look!=null)GhastBuilder.record("printer_look_skipped",java.util.Map.of("yaw",look.yaw(),"pitch",look.pitch()));
            ci.cancel();
        }
    }
}
