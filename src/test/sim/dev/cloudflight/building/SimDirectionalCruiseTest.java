package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

final class SimDirectionalCruiseTest {
    private static final BlockPos FIRST=new BlockPos(0,64,0);
    private record ClickMotion(String phase,double speed){}

    static void run(int limit)throws Throwable{
        directionalLine(limit,false);directionalLine(limit,true);
        stationaryInteractions(limit);protocolEvidence(limit);
    }

    private static void directionalLine(int limit,boolean retry)throws Throwable{
        var sim=new BuildSimEngine("directional_cruise",1,limit);sim.maxDelay=2;
        var primary=new LinkedHashMap<BlockPos,BlockState>();
        for(var facing:Direction.Plane.HORIZONTAL){
            for(var block:List.of(Blocks.OAK_STAIRS,Blocks.PISTON,Blocks.OBSERVER,Blocks.CHEST,Blocks.OAK_DOOR)){
                var wanted=block.defaultBlockState();
                wanted=wanted.hasProperty(FACING)?wanted.setValue(FACING,facing):wanted.setValue(HORIZONTAL_FACING,facing);
                var pos=FIRST.east(primary.size()*4);primary.put(pos,wanted);blueprint.put(pos,wanted);
                blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
                if(wanted.hasProperty(DOUBLE_BLOCK_HALF))blueprint.put(pos.above(),wanted.setValue(DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER));
                sim.add(block.asItem(),1);
            }
        }
        blocks.put(FIRST,Blocks.SHORT_GRASS.defaultBlockState());
        var failed=FIRST.east(32);
        if(retry)sim.dropNextPlacement.add(failed);
        sim.run.cells.nativePlacementStates.addAll(primary.values());
        var clicks=new HashMap<BlockPos,List<ClickMotion>>();
        packetProbe=packet->{if(packet instanceof ServerboundUseItemOnPacket use){
            var hit=dev.cloudflight.compat.MinecraftCompat.hit(use);
            var clicked=hit.getBlockPos();var placed=clicked.equals(FIRST)?clicked:clicked.relative(hit.getDirection());
            check(primary.containsKey(placed) && !BuildProtocol.isEncoded(hit,placed,primary.get(placed)),"not a native placement click: "+hit);
            clicks.computeIfAbsent(placed,key->new ArrayList<>()).add(new ClickMotion(sim.run.phase(),ghast.getDeltaMovement().length()));
        }};
        var flyingSpeed=ghast.getAttribute(Attributes.FLYING_SPEED);double original=flyingSpeed.getBaseValue();
        flyingSpeed.setBaseValue(MEASURED_FLYING_SPEED);
        try{sim.execute();}finally{packetProbe=null;flyingSpeed.setBaseValue(original);}
        check(clicks.keySet().equals(primary.keySet()),"unplaced directional targets: "+clicks);
        var first=clicks.values().stream().map(List::getFirst).toList();
        long moving=first.stream().filter(click->click.phase().equals("cruise") && click.speed()>.02).count();
        double peak=first.stream().mapToDouble(ClickMotion::speed).max().orElseThrow();
        if(retry){
            var attempts=clicks.get(failed);
            check(sim.drops==1 && attempts.size()==2 && attempts.getFirst().phase().equals("cruise")
                && attempts.getLast().phase().equals("print") && attempts.getLast().speed()<=.02,"failed target did not retry after parking: "+attempts);
        }else{
            check(sim.count("planned_native_stop")==0 && first.stream().allMatch(click->click.phase().equals("cruise"))
                && clicks.values().stream().allMatch(attempts->attempts.size()==1),"fresh directional placement stopped or retried: "+clicks);
        }
        check(moving>=primary.size()/2 && peak>=.2 && collisions==0,"directional pass lost flight speed: "+moving+" moving, "+peak+" peak");
        System.out.printf(Locale.ROOT,"DIRECTIONAL_CRUISE_OK retry=%b confirmed=%d moving=%d/%d peak=%.3f stops=%d ticks=%d%n",
            retry,blueprint.size(),moving,primary.size(),peak,sim.count("planned_native_stop"),time);
    }

    private static void stationaryInteractions(int limit)throws Exception{
        var sim=new BuildSimEngine("stationary_interactions",1,limit);var water=FIRST.east();var hand=water.east();
        var fence=Blocks.OAK_FENCE.defaultBlockState();var trapdoor=Blocks.OAK_TRAPDOOR.defaultBlockState();
        blueprint.putAll(Map.of(FIRST,Blocks.STONE.defaultBlockState(),water,fence.setValue(WATERLOGGED,true),hand,trapdoor.setValue(OPEN,true)));
        blocks.putAll(Map.of(FIRST,Blocks.DIRT.defaultBlockState(),water,fence,hand,trapdoor));
        sim.inventory.stock(0,new ItemStack(Items.WATER_BUCKET));sim.inventory.stock(1,new ItemStack(Items.IRON_SHOVEL));
        sim.park(64);sim.run.motion.workY=ghast.getY();ghast.setDeltaMovement(.2,0,0);
        for(var phase:List.of("cruise","print")){
            sim.run.transition(phase,"test moving guard");
            for(var pos:blueprint.keySet())check(sim.run.motion.stationaryPlacement(pos) && !GhastBuilder.contains(pos),"moving interaction escaped: "+pos);
            sim.run.executor.tick();sim.drain();
            check(sim.run.cells.placeAttempts.isEmpty() && sim.miningStarts==0 && sim.buckets==0 && sim.toggles==0,"interaction sent while moving");
        }
        sim.run.printer.close();System.out.println("STATIONARY_INTERACTIONS_OK mining fluid empty-hand");
    }

    private static void protocolEvidence(int limit)throws Exception{
        var sim=new BuildSimEngine("directional_learning",1,limit);
        position(ghast.position().add(16,0,0));var first=FIRST.east(16);
        var wanted=Blocks.OAK_STAIRS.defaultBlockState();var wrong=wanted.cycle(HORIZONTAL_FACING);
        var historical=first.west(6);var second=first.east();var third=second.east();
        for(var pos:List.of(historical,first,second,third)){
            blueprint.put(pos,wanted);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
        }
        blocks.put(historical,wrong);sim.inventory.stock(0,new ItemStack(Items.OAK_STAIRS,16));sim.park(64);
        var run=sim.run;run.seedNativeRepairs();GhastBuilder.blockEcho(historical,wrong);
        check(run.cells.replacements.contains(historical) && run.cells.nativePlacement.isEmpty() && run.cells.nativePlacementStates.isEmpty()
            && run.usesAirProtocol(first,wanted),"scan or unsolicited echo trained V3 fallback");
        for(var pos:List.of(first,second)){
            run.cells.current=new LinkedHashMap<>(Map.of(pos,wanted));run.ticks++;
            run.executor.tick();sim.drain();
            check(sim.serverState(pos)==wrong && run.cells.nativePlacement.contains(pos),"did not learn from sent V3 and wrong-state echo: "+pos);
            GhastBuilder.blockEcho(pos,wrong);
            check(run.usesAirProtocol(third,wanted)==pos.equals(first),"whole-state fallback needs two distinct sent V3 rejections");
        }
        check(sim.count("printer_protocol_rejected")==2 && run.cells.nativePlacementStates.equals(Set.of(wanted)),"wrong distinct evidence count");
        check(!GhastBuilder.nativePlacement(third,wrong) && !GhastBuilder.nativePlacement(third,Blocks.STONE.defaultBlockState()),
            "rejected orientation forced other states to use native placement");
        run.printer.close();System.out.println("V3_CAUSAL_OK scannedWrong=1 inherited=0 distinctRejections=2 fallbackThreshold=2");
    }
}
