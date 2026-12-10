package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observer camera only; placement pose is selected by BuildPlacementExecutor. */
@Pseudo
@Mixin(value=Camera.class,remap=false)
public abstract class NativePrinterCameraMixin {
    @Shadow private Entity entity;
    @Shadow private float yRot;
    @Shadow private float xRot;
    @Shadow private boolean detached;
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Shadow protected abstract void setPosition(net.minecraft.world.phys.Vec3 pos);
    @Inject(method="alignWithEntity",at=@At(value="INVOKE",target="Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;",ordinal=0))
    private void flightConsole$travelView(float partialTick,CallbackInfo ci) {
        if(BuildCamera.detached())return;
        var view=BuildCamera.view(entity,yRot,xRot,partialTick);
        if(view!=null)setRotation(view.yaw(),view.pitch());
    }
    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void flightConsole$detachedView(float partialTick,CallbackInfo ci){
        if(!BuildCamera.detached())return;
        var view=BuildCamera.view(entity,yRot,xRot,partialTick);
        if(view!=null&&view.position()!=null){setRotation(view.yaw(),view.pitch());setPosition(view.position());detached=true;}
    }
}
