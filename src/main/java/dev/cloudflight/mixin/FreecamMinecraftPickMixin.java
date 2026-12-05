package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Minecraft.class,remap=false,priority=1500)
public abstract class FreecamMinecraftPickMixin {
    @Inject(method="pick",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamPick(float partial,CallbackInfo ci){if(HubFreecam.managed()){HubFreecam.pick(partial);ci.cancel();}}
}
