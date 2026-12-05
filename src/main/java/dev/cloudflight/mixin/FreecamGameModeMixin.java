package dev.cloudflight.mixin;

import dev.cloudflight.freecam.HubFreecam;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=MultiPlayerGameMode.class,remap=false,priority=1500)
public abstract class FreecamGameModeMixin {
    @WrapMethod(method="useItemOn")
    private InteractionResult flightConsole$freecamPlace(LocalPlayer player,InteractionHand hand,BlockHitResult hit,Operation<InteractionResult> original){
        if(!HubFreecam.active())return original.call(player,hand,hit);
        if(!HubFreecam.allowed(hit))return InteractionResult.PASS;
        try{return HubFreecam.withView(()->original.call(player,hand,hit));}
        catch(RuntimeException error){HubFreecam.interactionFailed(error);return InteractionResult.PASS;}
    }
    @Inject(method="startDestroyBlock",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamBreak(BlockPos pos,Direction face,CallbackInfoReturnable<Boolean> ci){if(HubFreecam.active()&&!HubFreecam.allowed(pos))ci.setReturnValue(false);}
    @Inject(method="continueDestroyBlock",at=@At("HEAD"),cancellable=true)
    private void flightConsole$freecamContinue(BlockPos pos,Direction face,CallbackInfoReturnable<Boolean> ci){
        if(HubFreecam.active()&&!HubFreecam.allowed(pos)){((MultiPlayerGameMode)(Object)this).stopDestroyBlock();ci.setReturnValue(false);}
    }
}
