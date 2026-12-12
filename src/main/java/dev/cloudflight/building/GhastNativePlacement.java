package dev.cloudflight.building;

import dev.cloudflight.mixin.NativePrinterBlockItemAccessor;
import java.util.*;
import java.util.function.Supplier;
import me.aleksilassila.litematica.printer.printer.action.Action;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.*;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

/** After an orientation rejection, ask the actual BlockItem what this support click would place. */
public final class GhastNativePlacement {
    private GhastNativePlacement(){}
    record Click(BlockHitResult hit,float yaw,float pitch){}
    private static void look(LocalPlayer player,float yaw,float pitch,float headYaw){
        player.setYRot(yaw);player.setXRot(pitch);player.setYHeadRot(headYaw);
    }
    private static void sendLook(LocalPlayer player,float yaw,float pitch){
        player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw,pitch,player.onGround(),player.horizontalCollision));
    }
    public static <T> T useAimed(LocalPlayer player,float yaw,float pitch,Supplier<T> action){
        float originalYaw=player.getYRot(),originalPitch=player.getXRot(),originalHead=player.getYHeadRot();
        try{
            look(player,yaw,pitch,yaw);sendLook(player,yaw,pitch);
            return action.get();
        }finally{
            look(player,originalYaw,originalPitch,originalHead);sendLook(player,originalYaw,originalPitch);
        }
    }
    static Click click(LocalPlayer player,BlockPos pos,BlockState wanted,BlockItem item){
        return click(player,player.getEyePosition(),pos,wanted,item,player.getMainHandItem());
    }
    static Click click(LocalPlayer player,Vec3 eye,BlockPos pos,BlockState wanted,BlockItem item,ItemStack stack){
        var world=player.level();var reach=player.blockInteractionRange();
        var actual=world.getBlockState(pos);boolean faces=GhastBlockInteraction.multiface(wanted);
        float yaw=player.getYRot(),pitch=player.getXRot(),head=player.getYHeadRot();
        try{
            int looks=wanted.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.ROTATION_16)?28:20;
            java.util.function.Function<BlockHitResult,Click> tryHit=hit->{
                for(int pose=-1;pose<looks;pose++){
                    float aim=pose<0?yaw:pose<12?pose%4*90:looks==28?(pose-12)*22.5f:(pose-12)*45+22.5f;
                    look(player,aim,pose<0?pitch:pose<4||pose>=12?0:pose<8?80:-80,aim);
                    var context=item.updatePlacementContext(new BlockPlaceContext(player,InteractionHand.MAIN_HAND,stack,hit));
                    if(context==null || !pos.equals(context.getClickedPos()) || !context.canPlace())continue;
                    var placed=((NativePrinterBlockItemAccessor)item).flightConsole$placementState(context);
                    if(faces && placed!=null && (GhastBlockInteraction.missingFaces(placed,wanted)>0
                            || GhastBlockInteraction.missingFaces(wanted,placed)>=GhastBlockInteraction.missingFaces(wanted,actual)))continue;
                    if(placed!=null && GhastBlockInteraction.difference(wanted,placed)!=GhastBlockInteraction.Kind.REBUILD)
                        return new Click(hit,player.getYRot(),player.getXRot());
                }
                return null;
            };
            if(!actual.isAir() && (actual.canBeReplaced() || faces && actual.is(wanted.getBlock()))
                    && (!GhastPlacement.interactiveSupport(player,pos) || GhastPlacement.bypassesSupport(player)))
                for(var face:Direction.values()){
                    var click=GhastPlacement.placementHit(world,player,eye,pos,face,reach,tryHit);
                    if(click!=null)return click;
                }
            java.util.function.Function<Direction,Click> trySide=side->GhastPlacement.placementHit(world,player,eye,pos.relative(side),side.getOpposite(),reach,tryHit);
            var interactive=EnumSet.noneOf(Direction.class);
            for(var side:Direction.values()){
                var neighbor=pos.relative(side);
                if(!GhastPlacement.nativeSide(wanted,side) || !world.hasChunkAt(neighbor) || world.getBlockState(neighbor).canBeReplaced())continue;
                if(GhastPlacement.interactiveSupport(player,neighbor)){interactive.add(side);continue;}
                var click=trySide.apply(side);
                if(click!=null)return click;
            }
            if(!interactive.isEmpty())for(var side:Direction.values()){
                var neighbor=pos.relative(side);
                if(GhastPlacement.nativeSide(wanted,side) || !world.hasChunkAt(neighbor) || world.getBlockState(neighbor).canBeReplaced() || GhastPlacement.interactiveSupport(player,neighbor))continue;
                var click=trySide.apply(side);if(click!=null)return click;
            }
            var lantern=GhastPlacement.lanternSideHit(player,eye,pos,wanted,reach);
            if(lantern!=null){var click=tryHit.apply(lantern);if(click!=null)return click;}
            if(GhastPlacement.bypassesSupport(player))for(var side:interactive){var click=trySide.apply(side);if(click!=null)return click;}
            return null;
        }finally{look(player,yaw,pitch,head);}
    }
    public static Action select(LocalPlayer player,BlockPos pos,BlockState wanted,Action action){
        var items=action.getRequiredItems(wanted.getBlock());
        if(items==null || items.length!=1 || !(items[0] instanceof BlockItem item))return action;
        var stack=player.getMainHandItem().is(item)?player.getMainHandItem():item.getDefaultInstance();
        var level=player.level();
        var sides=new ArrayList<Direction>();
        boolean blocked=false;
        for(var side:action.getSides().keySet()){
            if(!GhastPlacement.nativeSide(wanted,side))continue;
            var support=pos.relative(side);
            if(level.hasChunkAt(support) && !level.getBlockState(support).canBeReplaced()
                    && !level.getBlockState(support).getShape(level,support).isEmpty()){
                if(GhastPlacement.interactiveSupport(player,support) && !GhastPlacement.bypassesSupport(player))blocked=true;
                else sides.add(side);
            }
        }
        // Some servers support placement in empty space. Keep its bounded retry when there is no real face.
        if(sides.isEmpty())return blocked?null:action;
        sides.sort(Comparator.comparing(side->GhastPlacement.interactiveSupport(player,pos.relative(side))));
        var offsets=new EnumMap<Direction,Vec3>(action.getSides());
        float yaw=player.getYRot(),pitch=player.getXRot(),head=player.getYHeadRot();
        try{
            // First test the guide unchanged. Then try the four horizontal directions and vertical camera angles.
            boolean rotation=wanted.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.ROTATION_16);
            int looks=rotation?28:12;
            for(int pose=-1;pose<looks;pose++){
                if(pose>=12)action.setLookRotation(pose-12);
                else if(pose>=0){
                    var facing=Direction.from2DDataValue(pose%4);
                    action.setLookDirection(facing,pose<4?facing:pose<8?Direction.UP:Direction.DOWN);
                }
                var look=action.getPlayerLook();
                if(look==null)look(player,yaw,pitch,head);else look(player,look.yaw(),look.pitch(),look.yaw());
                for(var side:sides){
                    var facing=look==null?side.getOpposite():Direction.fromYRot(look.yaw());
                    float turn=(facing.toYRot()+90f)%360f;
                    var guideOffset=offsets.get(side).yRot(turn).scale(.5);
                    for(var offset:List.of(guideOffset,Vec3.ZERO,new Vec3(0,.25,0),new Vec3(0,-.25,0))){
                        if(side.getAxis().isVertical() && offset.y!=0)continue;
                        var hitPos=Vec3.atCenterOf(pos).add(new Vec3(side.getStepX()*.5,side.getStepY()*.5,side.getStepZ()*.5)).add(offset);
                        if(player.getEyePosition().distanceToSqr(hitPos)>player.blockInteractionRange()*player.blockInteractionRange())continue;
                        var hit=new BlockHitResult(hitPos,side.getOpposite(),pos.relative(side),false);
                        var context=item.updatePlacementContext(new BlockPlaceContext(player,InteractionHand.MAIN_HAND,stack,hit));
                        if(context==null || !pos.equals(context.getClickedPos()) || !context.canPlace())continue;
                        var placed=((NativePrinterBlockItemAccessor)item).flightConsole$placementState(context);
                        if(placed!=null && placed.is(wanted.getBlock()) && GhastBlockInteraction.difference(wanted,placed)!=GhastBlockInteraction.Kind.REBUILD)
                            return action.setSides(side,offset.yRot(-turn).scale(2)).setRequiresSupport();
                    }
                }
            }
            return null;
        }finally{look(player,yaw,pitch,head);}
    }
}
