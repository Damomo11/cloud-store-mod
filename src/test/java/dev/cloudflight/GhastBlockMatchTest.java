package dev.cloudflight;

import dev.cloudflight.building.GhastProjectionPlan;
import dev.cloudflight.building.GhastBlockInteraction;
import dev.cloudflight.building.GhastBlockInteraction.Kind;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.item.Items;
import dev.cloudflight.building.GhastPrinter;
import dev.cloudflight.building.GhastBuildTools;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.core.Direction;

public final class GhastBlockMatchTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        registryCoverage();
        extraInteractions();
        var single=Blocks.CHEST.defaultBlockState();var left=single.setValue(ChestBlock.TYPE,ChestType.LEFT);
        if(GhastProjectionPlan.matches(left,single)||GhastProjectionPlan.requiresRepair(left,single)
                || GhastProjectionPlan.requiresRepair(left,single.setValue(ChestBlock.FACING,single.getValue(ChestBlock.FACING).getOpposite()))
                || GhastProjectionPlan.requiresRepair(left,single.setValue(ChestBlock.TYPE,ChestType.RIGHT)))
            throw new AssertionError("partial, misoriented or mismatched double chest was confirmed or marked for mining");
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
    private static void extraInteractions(){
        for(var block:java.util.List.of(Blocks.CAMPFIRE,Blocks.SOUL_CAMPFIRE)){
            var lit=block.defaultBlockState();var dark=lit.cycle(BlockStateProperties.LIT);
            if(GhastBuildTools.adjustmentItem(lit,dark)!=Items.FIRE_CHARGE || GhastBuildTools.adjustmentItem(dark,lit)!=Items.IRON_SHOVEL)
                throw new AssertionError("missing campfire operation");
            GhastBuildTools.consumables(lit,Blocks.AIR.defaultBlockState(),(i,n)->{throw new AssertionError("new campfire already lit");});
        }
        var gate=Blocks.OAK_FENCE_GATE.defaultBlockState();
        var reverse=gate.setValue(BlockStateProperties.HORIZONTAL_FACING,gate.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite());
        if(GhastBuildTools.adjustmentItem(reverse,gate)!=Items.AIR || GhastProjectionPlan.requiresRepair(reverse,gate))
            throw new AssertionError("same-axis gate was treated as demolition");
        var costs=new java.util.HashMap<net.minecraft.world.item.Item,Long>();
        var leaves=Blocks.LEAF_LITTER.defaultBlockState();
        GhastBuildTools.consumables(leaves.setValue(BlockStateProperties.SEGMENT_AMOUNT,4),leaves,costs::put);
        var lichen=Blocks.GLOW_LICHEN.defaultBlockState().setValue(BlockStateProperties.DOWN,true);
        GhastBuildTools.consumables(lichen.setValue(BlockStateProperties.NORTH,true),lichen,costs::put);
        var water=Blocks.WATER_CAULDRON.defaultBlockState();
        GhastBuildTools.consumables(water,Blocks.CAULDRON.defaultBlockState(),costs::put);
        if(!costs.equals(java.util.Map.of(Items.LEAF_LITTER,3L,Items.GLOW_LICHEN,1L,Items.WATER_BUCKET,1L,Items.GLASS_BOTTLE,2L))
                || GhastBuildTools.adjustmentItem(water,Blocks.CAULDRON.defaultBlockState())!=Items.WATER_BUCKET
                || GhastBlockInteraction.difference(water,Blocks.LAVA_CAULDRON.defaultBlockState())!=Kind.CONTEXT)
            throw new AssertionError("missing top-up inputs or unsafe replacement "+costs);
    }
    private static void registryCoverage(){
        int blocks=0,states=0,changes=0;
        var properties=new java.util.TreeSet<String>();
        for(var block:BuiltInRegistries.BLOCK){
            blocks++;
            for(var state:block.getStateDefinition().getPossibleStates()){
                states++;
                boolean second=state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
                    || state.hasProperty(BlockStateProperties.BED_PART) && state.getValue(BlockStateProperties.BED_PART)==net.minecraft.world.level.block.state.properties.BedPart.HEAD;
                if(dev.cloudflight.building.GhastPlacement.secondary(state)!=second || state.hasProperty(BlockStateProperties.BED_PART) && !GhastPrinter.requiresLook(state))
                    throw new AssertionError("multipart item or native bed placement policy failed "+state);
                if(!GhastProjectionPlan.matches(state,state))throw new AssertionError("exact state mismatch "+state);
                for(var p:state.getProperties()){
                    changes++;properties.add(p.getName());var actual=state.cycle(p);
                    var kind=GhastBlockInteraction.difference(state,actual);
                    if(kind==Kind.USE && GhastBuildTools.adjustmentItem(state,actual)==null)
                        throw new AssertionError("interaction without an executor "+state+" versus "+actual);
                    if((kind==Kind.MATCH)!=GhastProjectionPlan.matches(state,actual)
                            || kind!=Kind.REBUILD && (GhastProjectionPlan.requiresRepair(state,actual) || GhastPrinter.protocolRejected(state,actual)))
                        throw new AssertionError("inconsistent scan/repair decision "+state+" versus "+actual+" "+kind);
                    var expected=switch(p.getName()){
                        case "facing" -> block instanceof net.minecraft.world.level.block.FenceGateBlock
                            && ((Direction)state.getValue(p)).getOpposite()==actual.getValue(p)
                            ?state.getValue(BlockStateProperties.POWERED)?Kind.CONTEXT:Kind.USE:Kind.REBUILD;
                        case "axis","hinge","half","rotation","face","orientation","vertical_direction","part","attachment","hanging" -> Kind.REBUILD;
                        case "waterlogged" -> Kind.FLUID;
                        case "power","occupied","triggered","locked","in_wall","snowy","distance","instrument","age" -> Kind.MATCH;
                        case "delay","note","inverted","copper_golem_pose" -> Kind.USE;
                        case "has_record","has_book","has_bottle_0","has_bottle_1","has_bottle_2","slot_0_occupied","slot_1_occupied",
                             "slot_2_occupied","slot_3_occupied","slot_4_occupied","slot_5_occupied","conditional" -> Kind.CONTEXT;
                        case "lit" -> !(block instanceof AbstractCandleBlock || block instanceof net.minecraft.world.level.block.CampfireBlock)?Kind.MATCH:
                            state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED)
                            && state.getValue(BlockStateProperties.LIT)?Kind.CONTEXT:Kind.USE;
                        case "powered" -> block instanceof net.minecraft.world.level.block.LeverBlock?Kind.USE:Kind.MATCH;
                        case "bloom","berries","can_summon","cracked","crafting","creaking_heart_state","disarmed","drag","dusted",
                             "enabled","extended","hatch","honey_level","hydration","leaves","moisture","natural","ominous","persistent",
                             "potent_sulfur_state","sculk_sensor_phase","short","shrieking","side_chain","signal_fire","stage","thickness",
                             "tilt","tip","trial_spawner_state","unstable","vault_state" -> Kind.MATCH;
                        case "shape" -> block instanceof StairBlock?Kind.MATCH:Kind.REBUILD;
                        case "attached" -> block instanceof net.minecraft.world.level.block.CeilingHangingSignBlock?Kind.REBUILD:Kind.MATCH;
                        case "mode" -> block==Blocks.COMPARATOR?Kind.USE:Kind.CONTEXT;
                        case "type" -> block instanceof ChestBlock && actual.getValue(ChestBlock.TYPE)==ChestType.SINGLE?Kind.CONTEXT:
                            block instanceof SlabBlock && state.getValue(SlabBlock.TYPE)==SlabType.DOUBLE?Kind.USE:Kind.REBUILD;
                        case "bottom" -> block==Blocks.SCAFFOLDING?Kind.MATCH:Kind.REBUILD;
                        case "open" -> block==Blocks.BARREL || block==Blocks.IRON_DOOR || block==Blocks.IRON_TRAPDOOR
                                || state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED)?Kind.MATCH:Kind.USE;
                        case "eye" -> state.getValue(BlockStateProperties.EYE)?Kind.USE:Kind.CONTEXT;
                        case "charges" -> (Integer)state.getValue(p)>(Integer)actual.getValue(p)?Kind.USE:Kind.CONTEXT;
                        case "bites","candles","layers","eggs","pickles","flower_amount","segment_amount" ->
                            (Integer)state.getValue(p)>(Integer)actual.getValue(p)?Kind.USE:Kind.REBUILD;
                        case "level" -> block instanceof net.minecraft.world.level.block.LiquidBlock?Kind.MATCH:
                            block==Blocks.WATER_CAULDRON || block==Blocks.POWDER_SNOW_CAULDRON && (Integer)state.getValue(p)==3
                            || block==Blocks.COMPOSTER && (Integer)actual.getValue(p)==8 && (Integer)state.getValue(p)==0?Kind.USE:Kind.CONTEXT;
                        case "north","east","south","west","up","down" -> {
                            if(block instanceof net.minecraft.world.level.block.VineBlock || block instanceof net.minecraft.world.level.block.MultifaceBlock)
                                yield Boolean.TRUE.equals(state.getValue(p))?Kind.USE:Kind.CONTEXT;
                            if(block instanceof net.minecraft.world.level.block.HugeMushroomBlock || state.getBlock().getClass().getSimpleName().equals("MossyCarpetBlock"))yield Kind.CONTEXT;
                            yield Kind.MATCH;
                        }
                        default -> throw new AssertionError("unreviewed vanilla property "+p.getName()+" on "+block);
                    };
                    if(kind!=expected)throw new AssertionError("property policy mismatch "+state+" "+p.getName()+" "+kind);
                }
            }
        }
        var lamp=Blocks.REDSTONE_LAMP.defaultBlockState();
        if(!GhastProjectionPlan.matches(lamp.cycle(BlockStateProperties.LIT),lamp)
                || GhastProjectionPlan.matches(lamp,Blocks.REDSTONE_BLOCK.defaultBlockState())
                || GhastProjectionPlan.requiresRepair(lamp.cycle(BlockStateProperties.LIT),lamp))throw new AssertionError("captured lamp was mined or wrong material accepted");
        var door=Blocks.BIRCH_DOOR.defaultBlockState();var powered=door.setValue(BlockStateProperties.POWERED,true).setValue(BlockStateProperties.OPEN,true);
        if(!GhastProjectionPlan.matches(door,powered) || GhastProjectionPlan.matches(door,powered.cycle(BlockStateProperties.DOOR_HINGE))
                || GhastBuildTools.adjustmentItem(door.cycle(BlockStateProperties.OPEN),door)!=Items.AIR || !GhastPrinter.requiresLook(door))
            throw new AssertionError("power, manual opening, native placement or intrinsic hinge confused");
        var slab=Blocks.OAK_SLAB.defaultBlockState();var wet=slab.setValue(BlockStateProperties.WATERLOGGED,true);
        if(GhastBuildTools.adjustmentItem(wet,slab)!=Items.WATER_BUCKET || GhastBuildTools.adjustmentItem(slab,wet)!=Items.BUCKET
                || GhastProjectionPlan.matches(wet,slab) || GhastProjectionPlan.requiresRepair(wet,slab))throw new AssertionError("bucket inputs or dry-state receipt lost");
        var note=Blocks.NOTE_BLOCK.defaultBlockState();var target=note.setValue(BlockStateProperties.NOTE,22);var current=note;
        for(int i=0;i<22;i++){
            var next=current.cycle(BlockStateProperties.NOTE);if(!GhastBlockInteraction.advanced(target,current,next))throw new AssertionError("acknowledged note increment exhausted retries");
            current=next;
        }
        if(GhastBlockInteraction.advanced(target,note,note.cycle(BlockStateProperties.POWERED)))throw new AssertionError("redstone noise renewed click budget");
        System.out.println("REGISTRY_INTERACTIONS_OK blocks="+blocks+" states="+states+" properties="+properties.size()+" single-property changes="+changes);
    }
}
