package dev.cloudflight.building;

import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

/** Native support clicks and camera alignment are separate placement requirements. */
public final class GhastPlacement {
    private GhastPlacement(){}
    /** Direction from the target cell to its required supporting block. */
    public static Direction support(BlockState state){
        var block=state.getBlock();
        if(block instanceof FaceAttachedHorizontalDirectionalBlock)return switch(state.getValue(BlockStateProperties.ATTACH_FACE)){
            case FLOOR->Direction.DOWN;
            case CEILING->Direction.UP;
            case WALL->state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        };
        if(block instanceof LadderBlock || block instanceof WallTorchBlock || block instanceof WallSignBlock
                || block instanceof WallBannerBlock || block instanceof WallSkullBlock || block instanceof TripWireHookBlock)
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        if(block instanceof AmethystClusterBlock)return state.getValue(BlockStateProperties.FACING).getOpposite();
        if(block instanceof LanternBlock)return state.getValue(BlockStateProperties.HANGING)?Direction.UP:Direction.DOWN;
        return null;
    }
    public static Direction supportAt(BlockGetter world,BlockPos pos,BlockState wanted){
        var side=support(wanted);if(side==null)return null;
        var neighbor=pos.relative(side);var actual=world.getBlockState(neighbor);
        return !actual.canBeReplaced() && !actual.getShape(world,neighbor).isEmpty()?side:null;
    }
    public static boolean faceOnly(BlockState state){
        return support(state)!=null && (!(state.getBlock() instanceof FaceAttachedHorizontalDirectionalBlock)
            || state.getValue(BlockStateProperties.ATTACH_FACE)==AttachFace.WALL);
    }
    public static boolean stationary(BlockState wanted,BlockState actual,boolean nativePlacement){
        return !actual.isAir() && !actual.canBeReplaced() || nativePlacement && !faceOnly(wanted);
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
