package dev.cloudflight.building;

import net.minecraft.world.level.block.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.BlockState;

/** Additional supplies for the printer's ordinary block interactions. */
public final class GhastBuildTools {
    private GhastBuildTools() {}
    public static boolean wantsIgnition(BlockState wanted){
        return wanted.getBlock() instanceof AbstractCandleBlock && wanted.getValue(AbstractCandleBlock.LIT);
    }
    public static boolean ignitionRequired(BlockState wanted,BlockState actual){
        return wantsIgnition(wanted) && actual.is(wanted.getBlock()) && !actual.getValue(AbstractCandleBlock.LIT)
            && (!(wanted.getBlock() instanceof CandleBlock) || wanted.getValue(CandleBlock.CANDLES).equals(actual.getValue(CandleBlock.CANDLES)));
    }
    public static boolean toggleOnly(BlockState wanted,BlockState actual){
        var open=net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN;
        return actual.is(wanted.getBlock()) && wanted.hasProperty(open) && wanted.getValue(open)!=actual.getValue(open)
            && wanted.setValue(open,actual.getValue(open))==actual;
    }
    /** The simple, single-cell actions whose inputs the builder can plan before arriving. Null delegates to EMT. */
    public static Item adjustmentItem(BlockState wanted,BlockState actual){
        if(!actual.is(wanted.getBlock()))return null;
        var kind=GhastBlockInteraction.difference(wanted,actual);
        if(kind==GhastBlockInteraction.Kind.FLUID)return wanted.getValue(BlockStateProperties.WATERLOGGED)?Items.WATER_BUCKET:Items.BUCKET;
        if(kind!=GhastBlockInteraction.Kind.USE)return null;
        var block=wanted.getBlock();
        if(block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock
                || block instanceof RepeaterBlock || block instanceof ComparatorBlock || block instanceof LeverBlock
                || block instanceof NoteBlock || block instanceof DaylightDetectorBlock || block instanceof CakeBlock
                || block instanceof CopperGolemStatueBlock || wanted.is(Blocks.REDSTONE_WIRE))return Items.AIR;
        if(block instanceof RespawnAnchorBlock)return Items.GLOWSTONE;
        if(block instanceof EndPortalFrameBlock)return Items.ENDER_EYE;
        if(ignitionRequired(wanted,actual))return Items.FIRE_CHARGE;
        if(block instanceof CandleBlock && wanted.getValue(CandleBlock.CANDLES)>actual.getValue(CandleBlock.CANDLES))return block.asItem();
        if(block instanceof AbstractCandleBlock)return Items.AIR;
        if(block instanceof SlabBlock || block instanceof SnowLayerBlock || block instanceof TurtleEggBlock
                || block instanceof SeaPickleBlock || block instanceof FlowerBedBlock)return block.asItem();
        return null;
    }
    public static void consumables(BlockState wanted,BlockState actual,java.util.function.BiConsumer<Item,Long> add){
        boolean same=actual.is(wanted.getBlock());
        if(wantsIgnition(wanted) && (!same || !actual.getValue(AbstractCandleBlock.LIT)))add.accept(Items.FIRE_CHARGE,1L);
        if(wanted.hasProperty(BlockStateProperties.WATERLOGGED)){
            boolean wet=actual.getFluidState().isSource() && actual.getFluidState().getType()==net.minecraft.world.level.material.Fluids.WATER;
            if(wanted.getValue(BlockStateProperties.WATERLOGGED)!=wet)add.accept(wet?Items.BUCKET:Items.WATER_BUCKET,1L);
        }
        if(wanted.getBlock() instanceof EndPortalFrameBlock && wanted.getValue(EndPortalFrameBlock.HAS_EYE)
                && (!same || !actual.getValue(EndPortalFrameBlock.HAS_EYE)))add.accept(Items.ENDER_EYE,1L);
        if(wanted.getBlock() instanceof RespawnAnchorBlock){
            long charges=wanted.getValue(RespawnAnchorBlock.CHARGE)-(same?actual.getValue(RespawnAnchorBlock.CHARGE):0);
            if(charges>0)add.accept(Items.GLOWSTONE,charges);
        }
    }
    public static boolean trapdoorRebuild(BlockState wanted,BlockState actual){
        return wanted.getBlock() instanceof TrapDoorBlock && actual.is(wanted.getBlock())
            && (wanted.getValue(TrapDoorBlock.FACING)!=actual.getValue(TrapDoorBlock.FACING)
                || wanted.getValue(TrapDoorBlock.HALF)!=actual.getValue(TrapDoorBlock.HALF));
    }
    public static boolean doorRebuild(BlockState wanted,BlockState actual){
        return wanted.getBlock() instanceof DoorBlock && actual.is(wanted.getBlock())
            && (wanted.getValue(DoorBlock.FACING)!=actual.getValue(DoorBlock.FACING)
                || wanted.getValue(DoorBlock.HINGE)!=actual.getValue(DoorBlock.HINGE)
                || wanted.getValue(DoorBlock.HALF)!=actual.getValue(DoorBlock.HALF));
    }
    public static boolean fenceGateRebuild(BlockState wanted,BlockState actual){
        return wanted.getBlock() instanceof FenceGateBlock && actual.is(wanted.getBlock())
            && wanted.getValue(FenceGateBlock.FACING).getAxis()!=actual.getValue(FenceGateBlock.FACING).getAxis();
    }
}
