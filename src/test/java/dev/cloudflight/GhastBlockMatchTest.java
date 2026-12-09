package dev.cloudflight;

import dev.cloudflight.building.GhastProjectionPlan;
import dev.cloudflight.building.GhastPrinter;
import dev.cloudflight.building.GhastBuildTools;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.core.Direction;

public final class GhastBlockMatchTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var bed=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_bed"));
        for(var facing:Direction.Plane.HORIZONTAL)
            if(!GhastPrinter.requiresLook(bed.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.FACING,facing)))
                throw new AssertionError("first bed placement did not use native facing");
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
        if(!GhastPrinter.protocolRejected(stairs.setValue(StairBlock.FACING,Direction.WEST),stairs.setValue(StairBlock.FACING,Direction.SOUTH)))
            throw new AssertionError("server-confirmed wrong stair direction did not request native fallback");
        if(GhastPrinter.protocolRejected(stairs,stairs.setValue(StairBlock.SHAPE,StairsShape.INNER_LEFT)))
            throw new AssertionError("derived stair shape triggered native fallback");
        for(var actual:new net.minecraft.world.level.block.state.BlockState[]{Blocks.AIR.defaultBlockState(),Blocks.STONE.defaultBlockState(),stairs})
            if(GhastPrinter.protocolRejected(stairs,actual))throw new AssertionError("air, another material or correct state was classified as a direction failure");
        for(var half:new SlabType[]{SlabType.BOTTOM,SlabType.TOP})
            if(GhastPrinter.protocolRejected(slab.setValue(SlabBlock.TYPE,SlabType.DOUBLE),slab.setValue(SlabBlock.TYPE,half)))
                throw new AssertionError("expected double-slab intermediate state triggered fallback");
        if(!GhastPrinter.protocolRejected(slab.setValue(SlabBlock.TYPE,SlabType.BOTTOM),slab.setValue(SlabBlock.TYPE,SlabType.TOP)))
            throw new AssertionError("wrong final slab half did not request fallback");
        var white=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:white_candle"));
        var red=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_candle"));
        for(int count=1;count<=4;count++) {
            var unlit=white.defaultBlockState().setValue(CandleBlock.CANDLES,count);
            var lit=unlit.setValue(AbstractCandleBlock.LIT,true);
            if(GhastProjectionPlan.matches(lit,unlit))throw new AssertionError("unlit candle was marked complete");
            if(!GhastBuildTools.wantsIgnition(lit) || !GhastBuildTools.ignitionRequired(lit,unlit))
                throw new AssertionError("correct candle cluster did not request ignition supplies");
            if(GhastPrinter.protocolRejected(lit,unlit) || GhastPrinter.protocolRejected(lit,unlit.setValue(CandleBlock.CANDLES,1)))
                throw new AssertionError("ordinary candle stacking or ignition was classified as rejected orientation");
            if(GhastBuildTools.ignitionRequired(lit,lit) || GhastBuildTools.wantsIgnition(unlit))
                throw new AssertionError("candle requested unnecessary ignition");
            if(GhastBuildTools.ignitionRequired(lit,unlit.setValue(CandleBlock.CANDLES,count%4+1))
                    || GhastBuildTools.ignitionRequired(lit,red.defaultBlockState()))
                throw new AssertionError("wrong candle count or color skipped ordinary placement");
        }
        var cake=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:white_candle_cake")).defaultBlockState();
        if(!GhastBuildTools.ignitionRequired(cake.setValue(AbstractCandleBlock.LIT,true),cake)
                || GhastBuildTools.wantsIgnition(Blocks.STONE.defaultBlockState()))
            throw new AssertionError("candle cake or ordinary block ignition policy failed");
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.IRON_TRAPDOOR,Blocks.OAK_TRAPDOOR}){
            var trap=block.defaultBlockState().setValue(TrapDoorBlock.FACING,Direction.WEST).setValue(TrapDoorBlock.HALF,Half.TOP);
            if(!GhastBuildTools.trapdoorRebuild(trap,trap.setValue(TrapDoorBlock.FACING,Direction.SOUTH))
                    || !GhastBuildTools.trapdoorRebuild(trap,trap.setValue(TrapDoorBlock.HALF,Half.BOTTOM)))
                throw new AssertionError("wrong trapdoor orientation or half was silently skipped");
            for(var actual:new net.minecraft.world.level.block.state.BlockState[]{trap,trap.cycle(TrapDoorBlock.OPEN),trap.cycle(TrapDoorBlock.POWERED),Blocks.AIR.defaultBlockState(),Blocks.STONE.defaultBlockState()})
                if(GhastBuildTools.trapdoorRebuild(trap,actual))throw new AssertionError("ordinary toggle, redstone or another block requested trapdoor rebuild");
        }
        var northDoor=Blocks.CHERRY_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING,net.minecraft.core.Direction.NORTH);
        if(!dev.cloudflight.building.GhastBuildTools.doorRebuild(northDoor,northDoor.setValue(net.minecraft.world.level.block.DoorBlock.FACING,net.minecraft.core.Direction.WEST)))throw new AssertionError("wrong door facing did not rebuild");
        if(dev.cloudflight.building.GhastBuildTools.doorRebuild(northDoor,northDoor.setValue(net.minecraft.world.level.block.DoorBlock.OPEN,true)))throw new AssertionError("ordinary door opening unnecessarily rebuilt it");
        if(!GhastProjectionPlan.requiresRepair(northDoor,northDoor.setValue(net.minecraft.world.level.block.DoorBlock.FACING,Direction.WEST)))throw new AssertionError("wrong door required spare target material before removal");
        if(GhastProjectionPlan.requiresRepair(slab.setValue(SlabBlock.TYPE,SlabType.DOUBLE),slab.setValue(SlabBlock.TYPE,SlabType.BOTTOM)))throw new AssertionError("double-slab top-up was treated as material-free repair");
        var cluster=white.defaultBlockState();
        if(GhastProjectionPlan.requiresRepair(cluster.setValue(AbstractCandleBlock.LIT,true),cluster))throw new AssertionError("ignition bypassed fire-charge material requirement");
        var placedTrap=Blocks.CHERRY_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING,Direction.EAST).setValue(TrapDoorBlock.HALF,Half.TOP);
        var openTrap=placedTrap.setValue(TrapDoorBlock.OPEN,true);
        if(!GhastBuildTools.toggleOnly(openTrap,placedTrap) || GhastProjectionPlan.requiresRepair(openTrap,placedTrap))
            throw new AssertionError("captured correctly oriented closed trapdoor was permitted to be mined instead of clicked");
        if(GhastPrinter.protocolRejected(openTrap,placedTrap))throw new AssertionError("ordinary trapdoor opening disabled batch protocol printing");
        if(GhastBuildTools.toggleOnly(openTrap,placedTrap.setValue(TrapDoorBlock.FACING,Direction.WEST))
                || !GhastProjectionPlan.requiresRepair(openTrap,placedTrap.setValue(TrapDoorBlock.FACING,Direction.WEST)))
            throw new AssertionError("wrong trapdoor direction escaped guarded reconstruction");
        if(GhastBuildTools.toggleOnly(openTrap,placedTrap.setValue(TrapDoorBlock.WATERLOGGED,true)))
            throw new AssertionError("a waterlogged mismatch was treated as an open/close click");
        var gate=Blocks.CHERRY_FENCE_GATE.defaultBlockState();
        if(!GhastBuildTools.toggleOnly(gate.cycle(net.minecraft.world.level.block.FenceGateBlock.OPEN),gate)
                || GhastProjectionPlan.requiresRepair(gate.cycle(net.minecraft.world.level.block.FenceGateBlock.OPEN),gate))
            throw new AssertionError("gate opening was allowed to enter the destroy queue");
        for(var wantedFacing:Direction.Plane.HORIZONTAL)for(var actualFacing:Direction.Plane.HORIZONTAL){
            var wanted=gate.setValue(net.minecraft.world.level.block.FenceGateBlock.FACING,wantedFacing);
            var actual=gate.setValue(net.minecraft.world.level.block.FenceGateBlock.FACING,actualFacing);
            boolean perpendicular=wantedFacing!=actualFacing && wantedFacing.getOpposite()!=actualFacing;
            for(boolean open:new boolean[]{false,true})for(boolean inWall:new boolean[]{false,true})
                if(GhastBuildTools.fenceGateRebuild(wanted,actual.setValue(net.minecraft.world.level.block.FenceGateBlock.OPEN,open)
                        .setValue(net.minecraft.world.level.block.FenceGateBlock.IN_WALL,inWall))!=perpendicular)
                    throw new AssertionError("gate repair must rebuild perpendicular axes and preserve native opening/reversing and derived wall state");
        }
        if(GhastBuildTools.fenceGateRebuild(gate,Blocks.STONE.defaultBlockState())
                || GhastBuildTools.fenceGateRebuild(Blocks.STONE.defaultBlockState(),gate))
            throw new AssertionError("gate repair classified an unrelated block");
        System.out.println("Passed natural ground, strict material/facing/slab matching and native fallback rejection/intermediate-state checks");
    }
}
