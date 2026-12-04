package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value=Camera.class,remap=false)
public abstract class NativePrinterCameraMixin {
    @Shadow private Entity entity;
    @Shadow private float yRot;
    @Shadow private float xRot;
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void flightConsole$travelView(float partialTick,CallbackInfo ci) {
        var view=BuildCamera.view(entity,yRot,xRot);
        if(view!=null)setRotation(view.yaw(),view.pitch());
    }
}
