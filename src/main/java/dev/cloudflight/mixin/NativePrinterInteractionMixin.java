package dev.cloudflight.mixin;

import dev.cloudflight.building.*;
import java.util.Optional;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import me.aleksilassila.litematica.printer.enums.BlockMatchResult;
import me.aleksilassila.litematica.printer.guide.*;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import me.aleksilassila.litematica.printer.printer.action.*;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Align EMT's guide selection with the work that can actually change this installed block. */
@Pseudo
@Mixin(targets="me.aleksilassila.litematica.printer.guide.Guides",remap=false)
public abstract class NativePrinterInteractionMixin {
    @Inject(method="buildAction",at=@At("HEAD"),cancellable=true)
    private void flightConsole$adjust(SchematicBlockContext ctx,CallbackInfoReturnable<Optional<Action>> ci){
        if(!GhastBuilder.active() || GhastBuilder.stripActive() || !ctx.currentState.is(ctx.requiredState.getBlock()))return;
        var kind=GhastBlockInteraction.difference(ctx.requiredState,ctx.currentState);
        if(kind==GhastBlockInteraction.Kind.MATCH || kind==GhastBlockInteraction.Kind.CONTEXT || kind==GhastBlockInteraction.Kind.FLUID){
            ci.setReturnValue(Optional.empty());return;
        }
        if(kind!=GhastBlockInteraction.Kind.USE)return;
        var item=GhastBuildTools.adjustmentItem(ctx.requiredState,ctx.currentState);
        // Keep dedicated stacking, support-face, and tool guides. These ordinary clicks work in place.
        if(item==Items.AIR || item==Items.GLOWSTONE || item==Items.ENDER_EYE)
            ci.setReturnValue(Optional.of(new ClickAction().setItem(item)));
    }
    @WrapOperation(method="buildAction",at=@At(value="INVOKE",target="Lme/aleksilassila/litematica/printer/guide/Guide;buildAction(Lme/aleksilassila/litematica/printer/enums/BlockMatchResult;)Lme/aleksilassila/litematica/printer/guide/Result;"))
    private Result flightConsole$guardDefaultRepair(Guide guide,BlockMatchResult match,Operation<Result> original){
        if(!GhastBuilder.active() || GhastBuilder.stripActive() || match!=BlockMatchResult.WRONG_STATE)return original.call(guide,match);
        var kind=GhastBlockInteraction.difference(guide.requiredState,guide.currentState);
        if(guide instanceof DefaultGuide && kind!=GhastBlockInteraction.Kind.REBUILD)return Result.SKIP;
        var result=original.call(guide,match);
        // RailGuide owns its neighbor checks and bounded rail-shape repair.
        if(result.skipOtherGuide() && kind==GhastBlockInteraction.Kind.REBUILD && !(guide.requiredState.getBlock() instanceof net.minecraft.world.level.block.BaseRailBlock))
            return Result.PASS;
        return result;
    }
    @Inject(method="buildAction",at=@At("RETURN"),cancellable=true)
    private void flightConsole$validateAction(SchematicBlockContext ctx,CallbackInfoReturnable<Optional<Action>> ci){
        if(!GhastBuilder.active())return;
        var action=ci.getReturnValue();
        if(action.isEmpty() && ctx.requiredState.is(ctx.currentState.getBlock())
                && GhastBlockInteraction.difference(ctx.requiredState,ctx.currentState)==GhastBlockInteraction.Kind.USE){
            GhastBuilder.unavailableInteraction(ctx.blockPos,ctx.requiredState,ctx.currentState,
                "当前现场缺少可执行的交互 · "+GhastBlockInteraction.outstanding(ctx.requiredState,ctx.currentState));
        }else if(action.isPresent() && !(action.get() instanceof ClickAction) && ctx.currentState.canBeReplaced()
                && GhastBuilder.checkingNativePlacement(ctx.blockPos)){
            var candidate=GhastNativePlacement.select(ctx.client.player,ctx.blockPos,ctx.requiredState,action.get());
            if(candidate==null)GhastBuilder.unavailableInteraction(ctx.blockPos,ctx.requiredState,ctx.currentState,"原生放置试算未找到可以得到目标状态的支撑面和朝向");
            ci.setReturnValue(Optional.ofNullable(candidate));
        }
    }
}
