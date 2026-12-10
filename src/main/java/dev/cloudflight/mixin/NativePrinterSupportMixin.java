package dev.cloudflight.mixin;

import dev.cloudflight.building.*;
import me.aleksilassila.litematica.printer.enums.BlockMatchResult;
import me.aleksilassila.litematica.printer.guide.*;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import me.aleksilassila.litematica.printer.printer.action.Action;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Click the real support; only floor/ceiling attachments also depend on player yaw. */
@Pseudo
@Mixin(targets={"me.aleksilassila.litematica.printer.guide.DefaultGuide",
    "me.aleksilassila.litematica.printer.guide.guides.LadderGuide",
    "me.aleksilassila.litematica.printer.guide.guides.TorchGuide",
    "me.aleksilassila.litematica.printer.guide.guides.AmethystGuide",
    "me.aleksilassila.litematica.printer.guide.guides.LanternGuide",
    "me.aleksilassila.litematica.printer.guide.guides.BannerGuide",
    "me.aleksilassila.litematica.printer.guide.guides.SkullGuide",
    "me.aleksilassila.litematica.printer.guide.guides.SignGuide",
    "me.aleksilassila.litematica.printer.guide.guides.TripWireHookGuide"},remap=false)
public abstract class NativePrinterSupportMixin extends Guide {
    protected NativePrinterSupportMixin(SchematicBlockContext context){super(context);}
    @Inject(method="onBuildActionMissingBlock",at=@At("HEAD"),cancellable=true)
    private void flightConsole$support(BlockMatchResult match,CallbackInfoReturnable<Result> ci){
        if(!GhastBuilder.active())return;
        var mapFace=GhastBuilder.mapSupport(blockPos);
        if(mapFace!=null){ci.setReturnValue(Result.success(new Action().setSides(mapFace).setRequiresSupport()));return;}
        var side=GhastPlacement.supportAt(level,blockPos,requiredState);if(side==null)return;
        var action=new Action().setSides(side).setRequiresSupport();
        if(requiredState.getBlock() instanceof LanternBlock && side==Direction.UP){
            var player=Minecraft.getInstance().player;
            if(player!=null && player.level()==level && player.getEyePosition().y>blockPos.getY()+1){
                var hit=GhastPlacement.lanternSideHit(player,player.getEyePosition(),blockPos,requiredState,player.blockInteractionRange()-.15);
                if(hit!=null){
                    var face=hit.getDirection();var center=Vec3.atCenterOf(hit.getBlockPos())
                        .add(face.getStepX()*.5,face.getStepY()*.5,face.getStepZ()*.5);
                    var offset=hit.getLocation().subtract(center).yRot(-((face.toYRot()+90f)%360f)).scale(2);
                    action.setSides(face.getOpposite(),offset);
                }
            }
        }
        if(!GhastPlacement.faceOnly(requiredState))action.setLookDirection(
            requiredState.getValue(BlockStateProperties.HORIZONTAL_FACING),side).setNeedWaitModifyLook();
        ci.setReturnValue(Result.success(action));
    }
}
