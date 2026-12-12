package dev.cloudflight.building;

import java.util.Set;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;

/** Decide what can change a placed block. The same decision gates scanning, the printer and mining. */
public final class GhastBlockInteraction {
    private GhastBlockInteraction() {}
    // A structural correction comes before water and other in-place interactions. Recheck after each server reply.
    public enum Kind { MATCH, CONTEXT, USE, FLUID, REBUILD }
    private static final Set<String> DIRECTIONS=Set.of("north","south","east","west","up","down");

    public static Kind difference(BlockState wanted,BlockState actual){
        if(wanted==actual)return Kind.MATCH;
        if(actual.getBlock() instanceof AbstractCauldronBlock && wanted.getBlock() instanceof AbstractCauldronBlock
                && !actual.is(wanted.getBlock())){
            if(actual.is(Blocks.CAULDRON) && (wanted.is(Blocks.WATER_CAULDRON)
                    || wanted.is(Blocks.POWDER_SNOW_CAULDRON) && wanted.getValue(LayeredCauldronBlock.LEVEL)==3))return Kind.USE;
            return Kind.CONTEXT; // Never break a filled cauldron or replace its contents with another fluid.
        }
        if(!actual.is(wanted.getBlock()))return Kind.REBUILD;
        var result=Kind.MATCH;
        for(var property:wanted.getProperties()){
            if(wanted.getValue(property).equals(actual.getValue(property)))continue;
            var kind=change(wanted,actual,property);
            if(kind==Kind.REBUILD)return kind;
            if(kind.ordinal()>result.ordinal())result=kind;
        }
        return result;
    }

    private static Kind change(BlockState wanted,BlockState actual,Property<?> property){
        var block=wanted.getBlock();
        return switch(property.getName()){
            // Simulation, growth, redstone, neighboring supports and occupancy update these after a click.
            case "age","stage","berries","bloom","can_summon","cracked","crafting","creaking_heart_state",
                 "disarmed","distance","drag","dusted","enabled","extended","hatch","honey_level","hydration",
                 "in_wall","instrument","leaves","locked","moisture","natural","occupied","ominous","persistent",
                 "potent_sulfur_state","power","sculk_sensor_phase","short","shrieking","side_chain","signal_fire",
                 "snowy","tilt","tip","trial_spawner_state","triggered","unstable","vault_state" -> Kind.MATCH;
            case "powered" -> block instanceof LeverBlock?Kind.USE:Kind.MATCH;
            case "lit" -> {
                if(!(block instanceof AbstractCandleBlock || block instanceof CampfireBlock))yield Kind.MATCH;
                if(wanted.getValue(BlockStateProperties.LIT) && wanted.hasProperty(BlockStateProperties.WATERLOGGED)
                        && wanted.getValue(BlockStateProperties.WATERLOGGED))yield Kind.CONTEXT;
                yield Kind.USE;
            }
            case "open" -> block instanceof BarrelBlock || wanted.is(Blocks.IRON_DOOR) || wanted.is(Blocks.IRON_TRAPDOOR)
                    || wanted.hasProperty(BlockStateProperties.POWERED) && (wanted.getValue(BlockStateProperties.POWERED)
                    || actual.getValue(BlockStateProperties.POWERED))?Kind.MATCH:Kind.USE;
            case "attached" -> block instanceof TripWireBlock || block instanceof TripWireHookBlock?Kind.MATCH:Kind.REBUILD;
            case "thickness" -> Kind.MATCH;
            case "bottom" -> block instanceof ScaffoldingBlock?Kind.MATCH:Kind.REBUILD;
            case "level" -> {
                if(block instanceof LiquidBlock)yield Kind.MATCH;
                int to=number(wanted,property),from=number(actual,property);
                if(block instanceof ComposterBlock && from==8 && to==0
                        || block instanceof LayeredCauldronBlock && (to==3 || wanted.is(Blocks.WATER_CAULDRON)))yield Kind.USE;
                yield Kind.CONTEXT;
            }
            case "shape" -> block instanceof StairBlock?Kind.MATCH:Kind.REBUILD;
            case "type" -> block instanceof ChestBlock && actual.getValue(ChestBlock.TYPE)==ChestType.SINGLE?Kind.CONTEXT:
                block instanceof SlabBlock && wanted.getValue(SlabBlock.TYPE)==SlabType.DOUBLE?Kind.USE:Kind.REBUILD;
            case "facing" -> {
                if(!(block instanceof FenceGateBlock) || GhastBuildTools.fenceGateRebuild(wanted,actual))yield Kind.REBUILD;
                yield actual.getValue(FenceGateBlock.POWERED) || wanted.getValue(FenceGateBlock.POWERED)?Kind.CONTEXT:Kind.USE;
            }
            case "half","hinge","axis","rotation","face","orientation","part","hanging","vertical_direction","attachment" -> Kind.REBUILD;
            case "north","south","east","west","up","down" -> {
                if(wanted.is(Blocks.REDSTONE_WIRE))yield wireToggle(wanted,actual)?Kind.USE:Kind.MATCH;
                if(block instanceof CrossCollisionBlock || block instanceof WallBlock || block instanceof TripWireBlock
                        || block instanceof ChorusPlantBlock || block instanceof FireBlock)yield Kind.MATCH;
                if(multiface(wanted))yield Boolean.TRUE.equals(wanted.getValue(property))?Kind.USE:Kind.CONTEXT;
                yield Kind.CONTEXT; // Mushroom faces and carpet edges may require neighbors or a different build order.
            }
            case "waterlogged" -> Kind.FLUID;
            case "note","delay","inverted","copper_golem_pose" -> Kind.USE;
            case "has_book","has_record","has_bottle_0","has_bottle_1","has_bottle_2","slot_0_occupied","slot_1_occupied",
                 "slot_2_occupied","slot_3_occupied","slot_4_occupied","slot_5_occupied","conditional" -> Kind.CONTEXT;
            case "mode" -> block instanceof ComparatorBlock?Kind.USE:Kind.CONTEXT;
            case "charges" -> number(wanted,property)>number(actual,property)?Kind.USE:Kind.CONTEXT;
            case "eye" -> wanted.getValue(EndPortalFrameBlock.HAS_EYE)?Kind.USE:Kind.CONTEXT;
            case "bites" -> number(wanted,property)>number(actual,property)?Kind.USE:Kind.REBUILD;
            case "candles","layers","eggs","pickles","flower_amount","segment_amount" ->
                number(wanted,property)>number(actual,property)?Kind.USE:Kind.REBUILD;
            // Block-entity contents and editor-only settings cannot be inferred from their boolean flags.
            default -> Kind.CONTEXT;
        };
    }
    private static int number(BlockState state,Property<?> property){return ((Number)state.getValue(property)).intValue();}
    static boolean multiface(BlockState state){
        return state.getBlock() instanceof MultifaceBlock || state.getBlock() instanceof VineBlock;
    }
    static int missingFaces(BlockState wanted,BlockState actual){
        int count=0;
        for(var p:wanted.getProperties())if(DIRECTIONS.contains(p.getName()) && Boolean.TRUE.equals(wanted.getValue(p))
                && (!actual.is(wanted.getBlock()) || Boolean.FALSE.equals(actual.getValue(p))))count++;
        return count;
    }
    private static boolean wireToggle(BlockState wanted,BlockState actual){
        boolean dot=true,cross=true,wasDot=true,wasCross=true;
        for(var p:wanted.getProperties())if(DIRECTIONS.contains(p.getName())){
            dot&=wanted.getValue(p)==RedstoneSide.NONE;cross&=wanted.getValue(p)==RedstoneSide.SIDE;
            wasDot&=actual.getValue(p)==RedstoneSide.NONE;wasCross&=actual.getValue(p)==RedstoneSide.SIDE;
        }
        return dot&&wasCross || cross&&wasDot;
    }
    /** Only acknowledged progress earns more clicks. Natural updates and alternating wrong placements do not. */
    public static boolean advanced(BlockState wanted,BlockState before,BlockState after){
        if(before==null || before==after || !before.is(wanted.getBlock()) || !after.is(wanted.getBlock()))return false;
        int prior=0,next=0;
        for(var p:wanted.getProperties()){
            if(before.getValue(p).equals(after.getValue(p)))continue;
            prior+=remaining(wanted,before,p);next+=remaining(wanted,after,p);
        }
        return next<prior;
    }
    private static int remaining(BlockState wanted,BlockState actual,Property<?> p){
        if(wanted.getValue(p).equals(actual.getValue(p)))return 0;
        var kind=change(wanted,actual,p);
        if(kind!=Kind.USE && kind!=Kind.FLUID)return 0;
        if(!(wanted.getValue(p) instanceof Number))return 1;
        int delta=number(wanted,p)-number(actual,p);
        return p.getName().equals("note") || p.getName().equals("delay")?Math.floorMod(delta,p.getPossibleValues().size()):Math.abs(delta);
    }
    public static String outstanding(BlockState wanted,BlockState actual){
        return wanted.getProperties().stream().filter(p->!wanted.getValue(p).equals(actual.getValue(p)) && change(wanted,actual,p)!=Kind.MATCH)
            .map(p->p.getName()+"="+actual.getValue(p)+"→"+wanted.getValue(p)).collect(java.util.stream.Collectors.joining(", "));
    }
}
