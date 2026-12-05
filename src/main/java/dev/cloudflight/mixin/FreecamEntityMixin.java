package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Entity.class,remap=false,priority=1500)
public abstract class FreecamEntityMixin {
    @Inject(method="turn",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamTurn(double dx,double dy,CallbackInfo ci){if(HubFreecam.turn((Entity)(Object)this,dx,dy))ci.cancel();}
}
