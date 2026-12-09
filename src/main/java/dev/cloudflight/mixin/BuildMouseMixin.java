package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildInput;
import dev.cloudflight.building.BuildCamera;
import com.mojang.blaze3d.platform.InputConstants;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cloudflight.compat.MinecraftCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=MouseHandler.class,remap=false,priority=2000)
public abstract class BuildMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Shadow private boolean isLeftPressed;
    @Shadow private boolean isRightPressed;
    @Shadow private boolean isMiddlePressed;
    @Shadow private MouseButtonInfo activeButton;
    private void flightConsole$clearMouse() {
        accumulatedDX=accumulatedDY=0;isLeftPressed=isRightPressed=isMiddlePressed=false;activeButton=null;
    }
    @Inject(method="onButton",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildClick(long window,MouseButtonInfo button,int action,CallbackInfo ci){
        if(BuildInput.observerInput(InputConstants.Type.MOUSE.getOrCreate(button.button()),action)||BuildInput.locked()){flightConsole$clearMouse();ci.cancel();}
    }
    @Inject(method="onScroll",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildScroll(long window,double horizontal,double vertical,CallbackInfo ci){if(BuildInput.locked()){flightConsole$clearMouse();ci.cancel();}}
    @Inject(method="onMove",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildPointer(CallbackInfo ci){if(BuildInput.locked()&&!BuildInput.observing()){flightConsole$clearMouse();ci.cancel();}}
    @Inject(method="onDrop",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildDrop(CallbackInfo ci){if(BuildInput.locked()){flightConsole$clearMouse();ci.cancel();}}
    @Inject(method="releaseMouse",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$keepCapture(CallbackInfo ci) {
        var mc=Minecraft.getInstance();
        if(BuildInput.locked() && !BuildInput.background() && mc.isWindowActive() && !mc.getWindow().isIconified()){flightConsole$clearMouse();ci.cancel();}
    }
    @Inject(method="grabMouse",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$backgroundCapture(CallbackInfo ci){if(BuildInput.background()){flightConsole$clearMouse();ci.cancel();}}
    @WrapOperation(method="grabMouse",at=@At(value="INVOKE",target="Lnet/minecraft/client/KeyMapping;setAll()V"))
    private void flightConsole$restoreManualKeys(Operation<Void> original){if(!BuildInput.locked())original.call();}
    @Group(name="buildCaptureScreen",min=1,max=1)
    @Redirect(method="grabMouse",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),require=0,remap=false)
    private void flightConsole$keepGuiScreen(@Coerce Object gui,Screen screen){flightConsole$setScreen(screen);}
    @Group(name="buildCaptureScreen",min=1,max=1)
    @Redirect(method="grabMouse",at=@At(value="INVOKE",target="Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"),require=0,remap=false)
    private void flightConsole$keepMinecraftScreen(Minecraft minecraft,Screen screen){flightConsole$setScreen(screen);}
    private void flightConsole$setScreen(Screen screen) {
        var mc=Minecraft.getInstance();
        if(!BuildInput.locked() || MinecraftCompat.screen(mc)==null || screen!=null)MinecraftCompat.setScreen(mc,screen);
    }
    @Inject(method="turnPlayer",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildLook(double time,CallbackInfo ci){
        if(BuildInput.locked()&&!BuildInput.observing()){flightConsole$clearMouse();ci.cancel();}
    }
    // Vanilla has applied sensitivity and inversion here. Only physical mouse look is redirected.
    @WrapOperation(method="turnPlayer",at=@At(value="INVOKE",target="Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void flightConsole$observerTurn(net.minecraft.client.player.LocalPlayer player,double x,double y,Operation<Void> original){
        if(BuildInput.locked()){if(BuildInput.observing())BuildCamera.turn(x,y);}
        else original.call(player,x,y);
    }
}
