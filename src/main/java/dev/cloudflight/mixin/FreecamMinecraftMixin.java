package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value=Minecraft.class,remap=false,priority=1500)
public abstract class FreecamMinecraftMixin {
    @Inject(method="startUseItem",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamUse(CallbackInfo ci){if(HubFreecam.active()&&!HubFreecam.focused())ci.cancel();}
    @Inject(method="startAttack",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamAttack(CallbackInfoReturnable<Boolean> ci){if(HubFreecam.active()&&!HubFreecam.focused())ci.setReturnValue(false);}
    @Inject(method="continueAttack",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamContinue(boolean held,CallbackInfo ci){
        if(held&&HubFreecam.active()&&!HubFreecam.focused()){var mode=Minecraft.getInstance().gameMode;if(mode!=null)mode.stopDestroyBlock();ci.cancel();}
    }
}
