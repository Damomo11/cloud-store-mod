package dev.cloudflight.building;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class BuildProtocol {
    static Vec3 encode(BlockPos pos,BlockState wanted){
        return BuildProtocolEncoder.apply(pos,wanted,Vec3.atLowerCornerOf(pos));
    }
    static boolean isEncoded(BlockHitResult hit,BlockPos pos,BlockState wanted){
        return pos.equals(hit.getBlockPos()) && hit.getLocation().equals(encode(pos,wanted));
    }
    static Direction face(BlockState wanted){
        var support=GhastPlacement.support(wanted);
        if(support!=null)return support.getOpposite();
        var block=wanted.getBlock();
        if(block instanceof TrapDoorBlock)return wanted.getValue(TrapDoorBlock.HALF)==Half.TOP?Direction.DOWN:Direction.UP;
        if(block instanceof HopperBlock)return wanted.getValue(HopperBlock.FACING).getOpposite();
        if(block instanceof CocoaBlock)return wanted.getValue(CocoaBlock.FACING).getOpposite();
        if(block instanceof EndRodBlock || block instanceof LightningRodBlock)return wanted.getValue(EndRodBlock.FACING);
        return Direction.DOWN;
    }
    static BlockHitResult hit(BlockPos pos,BlockState wanted){
        return new BlockHitResult(encode(pos,wanted),face(wanted),pos,false);
    }
}
