package dev.cloudflight;

import dev.cloudflight.building.GhastProjectionPlan;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.core.Direction;

public final class GhastBlockMatchTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var dirt=Blocks.DIRT.defaultBlockState();var grass=Blocks.GRASS_BLOCK.defaultBlockState();
        if(!GhastProjectionPlan.matches(dirt,grass))throw new AssertionError("natural grass spread requeued completed dirt");
        if(GhastProjectionPlan.matches(grass,dirt))throw new AssertionError("exposed grass was accepted as dirt");
        if(!GhastProjectionPlan.matches(grass,dirt,true))throw new AssertionError("planned cover decay was rejected");
        for(var other:new net.minecraft.world.level.block.state.BlockState[]{Blocks.AIR.defaultBlockState(),Blocks.STONE.defaultBlockState(),Blocks.ROOTED_DIRT.defaultBlockState()}) {
            if(GhastProjectionPlan.matches(dirt,other,true) || GhastProjectionPlan.matches(grass,other,true))
                throw new AssertionError("natural-ground policy accepted another material");
        }
        var stairs=Blocks.SPRUCE_STAIRS.defaultBlockState();
        if(GhastProjectionPlan.matches(stairs.setValue(StairBlock.FACING,Direction.EAST),stairs.setValue(StairBlock.FACING,Direction.WEST)))
            throw new AssertionError("wrong stair facing accepted");
        if(!GhastProjectionPlan.matches(stairs.setValue(StairBlock.SHAPE,StairsShape.STRAIGHT),stairs.setValue(StairBlock.SHAPE,StairsShape.INNER_LEFT)))
            throw new AssertionError("derived stair shape was treated as intrinsic");
        var slab=Blocks.SPRUCE_SLAB.defaultBlockState();
        if(GhastProjectionPlan.matches(slab.setValue(SlabBlock.TYPE,SlabType.DOUBLE),slab.setValue(SlabBlock.TYPE,SlabType.BOTTOM)))
            throw new AssertionError("missing half of a double slab accepted");
        System.out.println("Passed natural grass spread, covered decay, exposed grass and strict material/facing/slab checks");
    }
}
