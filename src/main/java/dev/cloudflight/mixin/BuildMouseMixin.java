package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildInput;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=MouseHandler.class,remap=false,priority=2000)
public abstract class BuildMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Shadow private boolean isLeftPressed;
    @Shadow private boolean isRightPressed;
    @Inject(method="onButton",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildClick(long window,MouseButtonInfo button,int action,CallbackInfo ci){if(BuildInput.locked())ci.cancel();}
    @Inject(method="onScroll",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildScroll(long window,double horizontal,double vertical,CallbackInfo ci){if(BuildInput.locked())ci.cancel();}
    @Inject(method="turnPlayer",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildLook(double time,CallbackInfo ci){
        if(BuildInput.locked()){accumulatedDX=accumulatedDY=0;isLeftPressed=isRightPressed=false;ci.cancel();}
    }
}
