package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=LocalPlayer.class,remap=false)
public abstract class FreecamPlayerMixin {
    @Inject(method="isControlledCamera",at=@At("HEAD"),cancellable=true)
    private void flightConsole$keepBodyTicking(CallbackInfoReturnable<Boolean> ci){if(HubFreecam.ownsCamera()&&(Object)this==Minecraft.getInstance().player)ci.setReturnValue(true);}
}
