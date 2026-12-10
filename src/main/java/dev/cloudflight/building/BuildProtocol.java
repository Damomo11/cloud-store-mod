package dev.cloudflight.building;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class BuildProtocol {
    static Vec3 encode(BlockPos pos,BlockState wanted){
        return fi.dy.masa.litematica.util.EasyPlaceUtils.applyPlacementProtocolV3(pos,wanted,Vec3.atLowerCornerOf(pos));
    }
}
