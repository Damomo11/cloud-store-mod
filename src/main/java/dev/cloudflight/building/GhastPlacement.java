package dev.cloudflight.building;

import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

/** Native support clicks and camera alignment are separate placement requirements. */
public final class GhastPlacement {
    private GhastPlacement(){}
    static boolean clientAllowsV3(){
        var protocol=fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.getOptionListValue();
        return protocol==fi.dy.masa.litematica.util.EasyPlaceProtocol.AUTO || protocol==fi.dy.masa.litematica.util.EasyPlaceProtocol.V3;
    }
    /** Doors, tall plants and beds create their other cell in the same placement. */
    public static boolean secondary(BlockState state){
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==DoubleBlockHalf.UPPER
            || state.hasProperty(BedBlock.PART) && state.getValue(BedBlock.PART)==BedPart.HEAD;
    }
    /** Vanilla chooses a door hinge from neighboring occupancy and the clicked half of the block. */
    public static Map<Direction,Vec3> doorSides(BlockState wanted){
        var facing=wanted.getValue(DoorBlock.FACING);
        var hinge=wanted.getValue(DoorBlock.HINGE)==DoorHingeSide.RIGHT?facing.getClockWise():facing.getCounterClockWise();
        // EMT rotates its local modifier with this yaw and halves it when sending the support click.
        float rotation=(facing.toYRot()+90f)%360f;
        var offset=new Vec3(hinge.getStepX()*.5,0,hinge.getStepZ()*.5).yRot(-rotation);
        var sides=new EnumMap<Direction,Vec3>(Direction.class);
        sides.put(Direction.DOWN,offset);sides.put(facing,offset);sides.put(facing.getOpposite(),offset);
        sides.put(hinge,Vec3.ZERO);
        return sides;
    }
    /** Direction from the target cell to its required supporting block. */
    public static Direction support(BlockState state){
        var block=state.getBlock();
        if(block instanceof FaceAttachedHorizontalDirectionalBlock)return switch(state.getValue(BlockStateProperties.ATTACH_FACE)){
            case FLOOR->Direction.DOWN;
            case CEILING->Direction.UP;
            case WALL->state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        };
        if(block instanceof LadderBlock || block instanceof WallTorchBlock || block instanceof RedstoneWallTorchBlock
                || block instanceof BaseCoralWallFanBlock || block instanceof WallSignBlock
                || block instanceof WallBannerBlock || block instanceof WallSkullBlock || block instanceof TripWireHookBlock)
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        if(block instanceof AmethystClusterBlock)return state.getValue(BlockStateProperties.FACING).getOpposite();
        if(block instanceof LanternBlock)return state.getValue(BlockStateProperties.HANGING)?Direction.UP:Direction.DOWN;
        return null;
    }
    static boolean nativeItem(BlockState state){
        return state.getBlock().asItem() instanceof StandingAndWallBlockItem || state.hasProperty(BlockStateProperties.ROTATION_16);
    }
    static boolean interactiveSupport(LocalPlayer player,BlockPos pos){
        var level=player.level();var state=level.getBlockState(pos);var block=state.getBlock();
        return block instanceof AbstractChestBlock || block instanceof BarrelBlock || block instanceof HopperBlock
            || block instanceof ShulkerBoxBlock || block instanceof AbstractFurnaceBlock || block instanceof DispenserBlock
            || block instanceof BrewingStandBlock || block instanceof CraftingTableBlock || block instanceof AnvilBlock
            || block instanceof EnchantingTableBlock || block instanceof LecternBlock || block instanceof DoorBlock
            || block instanceof TrapDoorBlock || block instanceof FenceGateBlock || block instanceof ButtonBlock
            || block instanceof LeverBlock || block instanceof DiodeBlock || block instanceof NoteBlock || block instanceof BellBlock
            || block instanceof CopperGolemStatueBlock || block instanceof CandleCakeBlock || state.is(Blocks.REDSTONE_WIRE)
            || block instanceof BedBlock || block instanceof DaylightDetectorBlock || block instanceof SignBlock
            || block instanceof ChiseledBookShelfBlock || block instanceof DecoratedPotBlock || block instanceof JukeboxBlock
            || block instanceof CakeBlock || block instanceof FlowerPotBlock || block instanceof RespawnAnchorBlock
            || state.getMenuProvider(level,pos)!=null;
    }
    static boolean bypassesSupport(LocalPlayer player){return !player.isPassenger() && player.isSecondaryUseActive();}
    static boolean interactiveLanternSupport(LocalPlayer player,BlockPos pos,BlockState wanted){
        if(!(wanted.getBlock() instanceof LanternBlock) || !player.isPassenger())return false;
        var base=pos.relative(support(wanted));
        return player.level().hasChunkAt(base) && interactiveSupport(player,base);
    }
    static boolean onlyInteractiveSupports(LocalPlayer player,BlockPos pos){
        if(bypassesSupport(player))return false;
        var world=player.level();boolean found=false;
        for(var side:Direction.values()){
            var neighbor=pos.relative(side);if(!world.hasChunkAt(neighbor))return false;
            var support=world.getBlockState(neighbor);
            if(support.canBeReplaced() || support.getShape(world,neighbor).isEmpty())continue;
            if(!interactiveSupport(player,neighbor))return false;
            found=true;
        }
        return found;
    }
    static boolean nativeSide(BlockState state,Direction side){
        var required=support(state);if(required!=null)return required==side;
        if(state.getBlock() instanceof WallHangingSignBlock)return side.getAxis()==state.getValue(WallHangingSignBlock.FACING).getClockWise().getAxis();
        if(state.getBlock() instanceof CeilingHangingSignBlock)return side==Direction.UP;
        return !(state.getBlock().asItem() instanceof StandingAndWallBlockItem item) || !state.is(item.getBlock()) || side==Direction.DOWN;
    }
    public static Direction supportAt(BlockGetter world,BlockPos pos,BlockState wanted){
        var side=support(wanted);if(side==null)return null;
        var neighbor=pos.relative(side);var actual=world.getBlockState(neighbor);
        return !actual.canBeReplaced() && !actual.getShape(world,neighbor).isEmpty()?side:null;
    }
    /** Trace to the actual outline. The centre of a closed bottom trapdoor is empty air. */
    public static BlockHitResult visibleHit(BlockGetter world,LocalPlayer player,Vec3 eye,BlockPos pos,Direction face,double reach){
        for(var local:world.getBlockState(pos).getShape(world,pos).toAabbs()){
            var box=local.move(pos);var center=box.getCenter();
            if(face==null){
                var hit=trace(world,player,eye,center,pos,null,reach);
                if(hit!=null)return hit;
                continue;
            }
            var normal=new Vec3(face.getStepX(),face.getStepY(),face.getStepZ());
            var surface=center.add(normal.multiply(box.getXsize(),box.getYsize(),box.getZsize()).scale(.5));
            if(eye.subtract(surface).dot(normal)<=0)continue;
            // The mouth of a recess can expose only the edge of a neighbour's face.
            var inside=surface.subtract(normal.scale(.001));
            for(double offset:new double[]{0,-.42,.42}){
                var aim=inside.add(face.getAxis()==Direction.Axis.Z?box.getXsize()*offset:0,0,
                    face.getAxis()==Direction.Axis.X?box.getZsize()*offset:0);
                var hit=trace(world,player,eye,aim,pos,face,reach);
                if(hit!=null)return hit;
                if(face.getAxis().isVertical())break;
            }
        }
        return null;
    }
    static <T> T placementHit(BlockGetter world,LocalPlayer player,Vec3 eye,BlockPos pos,Direction face,double reach,java.util.function.Function<BlockHitResult,T> accept){
        var normal=Vec3.atLowerCornerOf(face.getUnitVec3i());
        for(var shape:world.getBlockState(pos).getShape(world,pos).toAabbs()){
            var box=shape.move(pos);
            var surface=box.getCenter().add(normal.multiply(box.getXsize(),box.getYsize(),box.getZsize()).scale(.5));
            if(eye.subtract(surface).dot(normal)<=0)continue;
            for(double across:new double[]{0,-.36,.36})for(double vertical:new double[]{0,-.36,.36}){
                var aim=surface.subtract(normal.scale(.001)).add(face.getStepX()==0?across*box.getXsize():0,
                    face.getStepY()==0?vertical*box.getYsize():0,face.getStepZ()==0?(face.getStepY()==0?across:vertical)*box.getZsize():0);
                var hit=trace(world,player,eye,aim,pos,face,reach);
                if(hit!=null){var result=accept.apply(hit);if(result!=null)return result;}
            }
        }
        return null;
    }
    private static BlockHitResult trace(BlockGetter world,LocalPlayer player,Vec3 eye,Vec3 aim,BlockPos pos,Direction face,double reach){
        var hit=world.clip(new ClipContext(eye,aim,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        return hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(pos) && (face==null || hit.getDirection()==face)
            && hit.getLocation().distanceToSqr(eye)<=reach*reach?hit:null;
    }
    /** A click on a real side wall can hang a lantern if vanilla resolves it to the wanted state. */
    public static BlockHitResult lanternSideHit(LocalPlayer player,Vec3 eye,BlockPos pos,BlockState wanted,double reach){
        var world=player.level();
        if(!(wanted.getBlock() instanceof LanternBlock lantern) || !wanted.getValue(BlockStateProperties.HANGING)
                || !world.hasChunkAt(pos) || !world.getBlockState(pos).canBeReplaced() || !wanted.canSurvive(world,pos))return null;
        var stack=lantern.asItem().getDefaultInstance();
        for(var side:Direction.Plane.HORIZONTAL){
            var neighbor=pos.relative(side);
            if(!world.hasChunkAt(neighbor) || world.getBlockState(neighbor).canBeReplaced()
                || interactiveSupport(player,neighbor) && !bypassesSupport(player))continue;
            var hit=visibleHit(world,player,eye,neighbor,side.getOpposite(),reach);
            if(hit==null)continue;
            var ctx=new BlockPlaceContext(player,InteractionHand.MAIN_HAND,stack,hit);
            if(!ctx.getClickedPos().equals(pos) || !ctx.canPlace())continue;
            var placed=lantern.getStateForPlacement(ctx);
            if(placed!=null && placed.getValue(BlockStateProperties.HANGING))return hit;
        }
        return null;
    }
    public static boolean faceOnly(BlockState state){
        return support(state)!=null && (!(state.getBlock() instanceof FaceAttachedHorizontalDirectionalBlock)
            || state.getValue(BlockStateProperties.ATTACH_FACE)==AttachFace.WALL);
    }
    public static boolean stationary(BlockState actual){
        return !actual.isAir() && !actual.canBeReplaced();
    }
    /** Stop requirement for native callers without per-click aim. The cruise coordinator tests the actual cell instead. */
    public static boolean stationary(BlockState wanted,BlockState actual,boolean nativePlacement){
        return stationary(actual) || nativePlacement && !faceOnly(wanted);
    }
    /** EMT's ordinary V3 air placement queues a ranged click, without a mouse-ray requirement. */
    public static boolean rangeOnly(boolean continuous,boolean nativePlacement,BlockState actual){
        return continuous&&!nativePlacement&&(actual.isAir()||actual.canBeReplaced());
    }
    public static boolean rebuild(BlockState wanted,BlockState actual){
        return support(wanted)!=null && actual.is(wanted.getBlock())
            && (support(wanted)!=support(actual) || !faceOnly(wanted)
                && wanted.getValue(BlockStateProperties.HORIZONTAL_FACING)!=actual.getValue(BlockStateProperties.HORIZONTAL_FACING));
    }
}
