package dev.cloudflight.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Opt-in background launch; ordinary launches retain vanilla window behavior. */
@Mixin(value=Window.class,remap=false)
public abstract class BackgroundWindowMixin {
    @Inject(method="createGlfwWindow",at=@At(value="INVOKE",target="Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"),remap=false)
    private static void flightConsole$backgroundHints(CallbackInfoReturnable<Long> ci){
        if(Boolean.getBoolean("flight_console.backgroundLaunch")){
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED,GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW,GLFW.GLFW_FALSE);
        }
    }
}
