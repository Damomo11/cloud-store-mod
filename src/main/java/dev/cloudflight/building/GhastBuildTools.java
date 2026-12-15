package dev.cloudflight.building;

import net.minecraft.world.level.block.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.BlockState;

/** Additional supplies for the printer's ordinary block interactions. */
public final class GhastBuildTools {
    private GhastBuildTools() {}
    static boolean openTrapdoor(BlockState wanted){
        return wanted!=null && wanted.getBlock() instanceof TrapDoorBlock && !wanted.is(Blocks.IRON_TRAPDOOR)
            && wanted.getValue(TrapDoorBlock.OPEN) && !wanted.getValue(TrapDoorBlock.POWERED);
    }
    /** A single in-place interaction. The executor also checks trapdoor clearance before clicking. */
    static boolean cruiseAdjustment(BlockState wanted,BlockState actual){
        if(wanted==null || wanted==actual || !actual.is(wanted.getBlock()))return false;
        var block=wanted.getBlock();
        return (block instanceof TrapDoorBlock && toggleOnly(wanted,actual)
                || block instanceof LeverBlock || block instanceof RepeaterBlock || block instanceof ComparatorBlock
                || block instanceof NoteBlock || block instanceof DaylightDetectorBlock || block instanceof CopperGolemStatueBlock
                || wanted.is(Blocks.REDSTONE_WIRE)) && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.USE;
    }
    public static boolean wantsIgnition(BlockState wanted){
        return (wanted.getBlock() instanceof AbstractCandleBlock || wanted.getBlock() instanceof CampfireBlock)
            && wanted.getValue(BlockStateProperties.LIT);
    }
    public static boolean ignitionRequired(BlockState wanted,BlockState actual){
        return wantsIgnition(wanted) && actual.is(wanted.getBlock()) && !actual.getValue(BlockStateProperties.LIT)
            && (!actual.hasProperty(BlockStateProperties.WATERLOGGED) || !actual.getValue(BlockStateProperties.WATERLOGGED))
            && (!(wanted.getBlock() instanceof CandleBlock) || wanted.getValue(CandleBlock.CANDLES).equals(actual.getValue(CandleBlock.CANDLES)));
    }
    public static boolean toggleOnly(BlockState wanted,BlockState actual){
        var open=net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN;
        return actual.is(wanted.getBlock()) && wanted.hasProperty(open) && wanted.getValue(open)!=actual.getValue(open)
            && wanted.setValue(open,actual.getValue(open))==actual;
    }
    /** Null means the executor has no safe in-place interaction for this difference. */
    public static Item adjustmentItem(BlockState wanted,BlockState actual){
        var kind=GhastBlockInteraction.difference(wanted,actual);
        if(kind==GhastBlockInteraction.Kind.FLUID)return wanted.getValue(BlockStateProperties.WATERLOGGED)?Items.WATER_BUCKET:Items.BUCKET;
        if(kind!=GhastBlockInteraction.Kind.USE)return null;
        var block=wanted.getBlock();
        if(block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock
                || block instanceof RepeaterBlock || block instanceof ComparatorBlock || block instanceof LeverBlock
                || block instanceof NoteBlock || block instanceof DaylightDetectorBlock || block instanceof CakeBlock
                || block instanceof CopperGolemStatueBlock || block instanceof ComposterBlock || wanted.is(Blocks.REDSTONE_WIRE))return Items.AIR;
        if(block instanceof LayeredCauldronBlock){
            if(wanted.is(Blocks.POWDER_SNOW_CAULDRON))return Items.POWDER_SNOW_BUCKET;
            return actual.is(Blocks.CAULDRON) || wanted.getValue(LayeredCauldronBlock.LEVEL)>actual.getValue(LayeredCauldronBlock.LEVEL)
                ?Items.WATER_BUCKET:Items.GLASS_BOTTLE;
        }
        if(block instanceof RespawnAnchorBlock)return Items.GLOWSTONE;
        if(block instanceof EndPortalFrameBlock)return Items.ENDER_EYE;
        if(ignitionRequired(wanted,actual))return Items.FIRE_CHARGE;
        if(block instanceof CampfireBlock)return !wanted.getValue(CampfireBlock.LIT)?Items.IRON_SHOVEL:null;
        if(block instanceof CandleBlock && wanted.getValue(CandleBlock.CANDLES)>actual.getValue(CandleBlock.CANDLES))return block.asItem();
        if(block instanceof AbstractCandleBlock)return Items.AIR;
        if(block instanceof SlabBlock || block instanceof SnowLayerBlock || block instanceof TurtleEggBlock
                || block instanceof SeaPickleBlock || block instanceof FlowerBedBlock || block instanceof LeafLitterBlock
                || GhastBlockInteraction.multiface(wanted))return block.asItem();
        return null;
    }
    public static void consumables(BlockState wanted,BlockState actual,java.util.function.BiConsumer<Item,Long> add){
        boolean same=actual.is(wanted.getBlock());
        // Campfires are already lit when placed on dry land.
        if(wantsIgnition(wanted) && (same?!actual.getValue(BlockStateProperties.LIT):wanted.getBlock() instanceof AbstractCandleBlock))
            add.accept(Items.FIRE_CHARGE,1L);
        if(GhastBlockInteraction.multiface(wanted)){
            int count=GhastBlockInteraction.missingFaces(wanted,actual);
            if(count>0)add.accept(wanted.getBlock().asItem(),(long)count);
        }
        if(wanted.getBlock() instanceof LeafLitterBlock){
            int count=wanted.getValue(BlockStateProperties.SEGMENT_AMOUNT)-(same?actual.getValue(BlockStateProperties.SEGMENT_AMOUNT):0);
            if(count>0)add.accept(wanted.getBlock().asItem(),(long)count);
        }
        if(wanted.getBlock() instanceof LayeredCauldronBlock && (same || actual.isAir() || actual.is(Blocks.CAULDRON))){
            int from=same?actual.getValue(LayeredCauldronBlock.LEVEL):0,to=wanted.getValue(LayeredCauldronBlock.LEVEL);
            if(wanted.is(Blocks.WATER_CAULDRON)){
                if(from<to){add.accept(Items.WATER_BUCKET,1L);from=3;}
                if(from>to)add.accept(Items.GLASS_BOTTLE,(long)(from-to));
            }else if(to==3 && from<to)add.accept(Items.POWDER_SNOW_BUCKET,1L);
        }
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
