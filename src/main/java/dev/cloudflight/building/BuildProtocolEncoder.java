package dev.cloudflight.building;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class BuildProtocolEncoder {
    static Vec3 apply(BlockPos pos,BlockState wanted,Vec3 hit){
        return fi.dy.masa.litematica.util.EasyPlaceUtils.applyPlacementProtocolV3(pos,wanted,hit);
    }
}
