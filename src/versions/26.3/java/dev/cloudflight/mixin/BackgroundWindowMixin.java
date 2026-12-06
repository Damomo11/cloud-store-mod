package dev.cloudflight.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Opt-in background launch keeps automated update tests out of the foreground. */
@Mixin(value=Window.class,remap=false)
public abstract class BackgroundWindowMixin {
    @Shadow @Final private long handle;
    @Shadow private boolean focused;
    @ModifyArg(method="createWindow",at=@At(value="INVOKE",target="Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"),index=3,remap=false)
    private long flightConsole$backgroundFlags(long flags){
        return Boolean.getBoolean("flight_console.backgroundLaunch")?flags|SDLVideo.SDL_WINDOW_MINIMIZED|SDLVideo.SDL_WINDOW_NOT_FOCUSABLE:flags;
    }
    @Inject(method="<init>",at=@At("TAIL"),remap=false)
    private void flightConsole$backgroundReady(CallbackInfo ci){
        if(Boolean.getBoolean("flight_console.backgroundLaunch")){focused=false;SDLVideo.SDL_SetWindowFocusable(handle,true);}
    }
}
