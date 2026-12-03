package dev.cloudflight.mixin;

import dev.cloudflight.building.BuildInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=KeyboardHandler.class,remap=false,priority=2000)
public abstract class BuildKeyboardMixin {
    @Inject(method="keyPress",at=@At("HEAD"),cancellable=true,remap=false)
    private void flightConsole$buildKey(long window,int action,KeyEvent event,CallbackInfo ci){
        if(BuildInput.key(action,event))ci.cancel();
    }
}
