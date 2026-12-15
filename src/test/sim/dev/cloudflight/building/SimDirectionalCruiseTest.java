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
        trapdoorBursts(limit);trapdoorEchoBeforePrediction(limit);supportRepair(limit);
        directionalLine(limit,false);directionalLine(limit,true);
        movingSwitches(limit);repeatedSwitches(limit);topUps(limit);stationaryInteractions(limit);protocolEvidence(limit);
    }

    private static void trapdoorBursts(int limit)throws Exception{
        var open=Blocks.BAMBOO_TRAPDOOR.defaultBlockState().setValue(OPEN,true);
        for(var state:List.of(open,open.cycle(OPEN),Blocks.QUARTZ_BLOCK.defaultBlockState())){
            var sim=new BuildSimEngine("trapdoor_burst",1,limit);sim.minDelay=sim.maxDelay=3;
            position(ghast.position().add(2,0,0));
            for(var pos:List.of(FIRST,FIRST.east(),FIRST.south(),FIRST.south().east()))blueprint.put(pos,state);
            sim.inventory.stock(0,new ItemStack(state.getBlock().asItem(),8));sim.park(64);
            var clock=BuildTime.clock;long[] now={clock.getAsLong()};
            try{
                BuildTime.clock=()->now[0];
                var run=sim.run;run.executor.tick();
                check(sim.attempts==(state==open?1:4),"unexpected placement burst "+state+" count="+sim.attempts);
                if(state!=open)continue;
                now[0]+=60;run.executor.tick();
                check(sim.attempts==1,"second trapdoor in one tick");
                run.ticks++;run.executor.tick();
                check(sim.attempts==2,"next trapdoor blocked after 60ms");
                run.ticks++;now[0]+=24;run.executor.tick();
                check(sim.attempts==2,"client catch-up sent two open trapdoors within 24ms");
                now[0]+=26;run.executor.tick();
                check(sim.attempts==3,"trapdoor blocked at 50ms");
            }finally{BuildTime.clock=clock;sim.run.printer.close();}
        }
        var closed=open.cycle(OPEN);var iron=Blocks.IRON_TRAPDOOR.defaultBlockState();
        check(!GhastBuildTools.cruiseAdjustment(open,closed.cycle(HORIZONTAL_FACING))
            && !GhastBuildTools.cruiseAdjustment(open,closed.cycle(POWERED))
            && !GhastBuildTools.cruiseAdjustment(iron,iron.cycle(OPEN)),"unsafe moving toggle");
        System.out.println("TRAPDOOR_BURST_OK open=1 closed=4 quartz=4 interval=50");
    }

    private static void trapdoorEchoBeforePrediction(int limit)throws Exception{
        var closed=Blocks.OAK_TRAPDOOR.defaultBlockState();var wanted=closed.cycle(OPEN);
        for(boolean settles:List.of(true,false)){
            var sim=new BuildSimEngine("trapdoor_echo",1,limit);var run=sim.run;
            blueprint.put(FIRST,wanted);blocks.put(FIRST,closed);sim.park(64);
            run.motion.workY=ghast.getY();run.transition("cruise","pending client prediction");ghast.setDeltaMovement(.2,0,0);
            run.cells.recordIntent(FIRST,run.ticks,null,true);
            // The server update can precede the acknowledgement that clears the client's prediction.
            run.ticks+=4;GhastBuilder.blockEcho(FIRST,wanted);
            run.prune();run.executor.tick();run.executor.tickEmtCompanion();
            check(sim.count("place_intent")==0 && run.cells.current.containsKey(FIRST),"retoggled a correct server state before local acknowledgement");
            if(settles){
                blocks.put(FIRST,wanted);run.prune();
                check(!run.cells.current.containsKey(FIRST),"matching client and server did not confirm");
            }else{
                run.ticks+=BuildCellLedger.RECEIPT_WINDOW;GhastBuilder.blockEcho(FIRST,closed);run.executor.tick();
                check(sim.count("place_intent")==1,"real mismatch hidden by an old successful echo");
            }
            run.printer.close();
        }
        System.out.println("TRAPDOOR_ECHO_OK delayed client update, bounded retry");
    }

    private static void supportRepair(int limit)throws Exception{
        for(var support:List.of(Blocks.STONE,Blocks.DECORATED_POT)){
            var sim=new BuildSimEngine("support_repair",1,limit);var quartz=FIRST.east();
            position(ghast.position().add(2,0,0));
            blueprint.put(FIRST,Blocks.LANTERN.defaultBlockState());blocks.put(FIRST.below(),support.defaultBlockState());
            blueprint.put(quartz,Blocks.QUARTZ_BLOCK.defaultBlockState());
            sim.inventory.stock(0,new ItemStack(Items.LANTERN));sim.inventory.stock(1,new ItemStack(Items.QUARTZ_BLOCK));
            sim.park(64);var run=sim.run;run.cells.missed.add(quartz);run.liveTarget=quartz;
            run.lastProgress=1;run.ticks=90;
            check(run.motion.continueLocalRepair()==(support==Blocks.DECORATED_POT),"wrong click reservation for "+support);
            check(run.lastProgress==1,"target selection reset watchdog");
            if(support==Blocks.DECORATED_POT){
                run.executor.tick();
                check(!run.cells.current.containsKey(FIRST) && run.cells.deferred.recorded(FIRST) && !run.cells.deferred.failed(FIRST)
                    && !run.cells.placeAttempts.containsKey(FIRST),"unsafe lantern was clicked or not queued");
                check(run.cells.placeAttempts.containsKey(quartz),"adjacent quartz still blocked");
            }
            run.printer.close();
        }
        System.out.println("SUPPORT_REPAIR_OK pot deferred, stone reserved, watchdog unchanged");
    }

    private static void movingSwitches(int limit)throws Throwable{
        var sim=new BuildSimEngine("moving_switches",1,limit);sim.minDelay=sim.maxDelay=3;
        var lever=Blocks.LEVER.defaultBlockState().setValue(ATTACH_FACE,net.minecraft.world.level.block.state.properties.AttachFace.FLOOR);
        var clicks=new ArrayList<ClickMotion>();
        for(int i=0;i<12;i++){
            var pos=FIRST.east(i*4);var wanted=lever.setValue(POWERED,i%3!=2);
            blueprint.put(pos,wanted);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
            if(i%3==0)sim.add(Items.LEVER,1);else blocks.put(pos,wanted.cycle(POWERED));
        }
        sim.run.cells.nativePlacementStates.add(lever.setValue(POWERED,true));
        packetProbe=packet->{if(packet instanceof ServerboundUseItemOnPacket use
                && blueprint.containsKey(dev.cloudflight.compat.MinecraftCompat.hit(use).getBlockPos()))
            clicks.add(new ClickMotion(sim.run.phase(),ghast.getDeltaMovement().length()));};
        try{sim.execute();}finally{packetProbe=null;}
        check(sim.toggles==12 && clicks.size()==12 && sim.count("planned_native_stop")==0 && sim.count("live_repair_planned")==0
            && clicks.stream().allMatch(click->click.phase().equals("cruise")) && clicks.stream().filter(click->click.speed()>.02).count()>=10,
            "lever line stopped, repeated or missed switches: "+clicks+" stops="+sim.count("planned_native_stop")+" repairs="+sim.count("live_repair_planned"));
        System.out.println("MOVING_SWITCHES_OK switches="+sim.toggles+" stops=0 repairs=0");
    }

    private static void repeatedSwitches(int limit)throws Exception{
        var gate=Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(HORIZONTAL_FACING,Direction.SOUTH).setValue(OPEN,true);
        var lever=Blocks.LEVER.defaultBlockState().setValue(ATTACH_FACE,net.minecraft.world.level.block.state.properties.AttachFace.FLOOR);
        for(var before:List.of(lever,Blocks.REPEATER.defaultBlockState(),Blocks.COMPARATOR.defaultBlockState(),
                Blocks.NOTE_BLOCK.defaultBlockState(),Blocks.DAYLIGHT_DETECTOR.defaultBlockState(),Blocks.OAK_TRAPDOOR.defaultBlockState(),gate)){
            var sim=new BuildSimEngine("switch_receipts",1,limit);sim.minDelay=sim.maxDelay=2;
            var wanted=before==gate?gate.setValue(HORIZONTAL_FACING,Direction.NORTH).setValue(OPEN,false)
                :before==lever?lever.cycle(POWERED):before.is(Blocks.REPEATER)?before.setValue(DELAY,4)
                :before.is(Blocks.COMPARATOR)?before.cycle(net.minecraft.world.level.block.ComparatorBlock.MODE)
                :before.is(Blocks.NOTE_BLOCK)?before.setValue(NOTE,12):before.is(Blocks.OAK_TRAPDOOR)?before.cycle(OPEN):before.cycle(INVERTED);
            int clicks=before==gate || before.is(Blocks.REPEATER)?3:before.is(Blocks.NOTE_BLOCK)?12:1;
            blueprint.put(FIRST,wanted);blocks.put(FIRST,before);blocks.put(FIRST.below(),Blocks.STONE.defaultBlockState());
            if(before==lever)for(int i=0;i<36;i++)sim.inventory.stock(i,new ItemStack(i==6?Items.STICK:Items.STONE));
            sim.park(64);
            if(before!=gate){
                sim.run.motion.workY=ghast.getY();sim.run.transition("cruise","moving switches");ghast.setDeltaMovement(.2,0,0);
                check(!sim.run.motion.stationaryPlacement(FIRST),"parked switch "+before);
            }
            for(int tick=0;tick<2*clicks+3;tick++){
                sim.run.executor.tickEmtCompanion();sim.run.executor.tickEmtCompanion();time++;sim.run.ticks++;sim.drain();
            }
            check(sim.serverState(FIRST)==wanted && sim.toggles==clicks && sim.count("place_intent")==clicks && sim.miningStarts==0,
                "wrong click count or final state "+before+" -> "+sim.serverState(FIRST)+" clicks="+sim.toggles);
            sim.run.printer.close();
        }
        System.out.println("SWITCH_RECEIPTS_OK fullInventory repeater comparator note daylight gate");
    }

    private static void topUps(int limit)throws Exception{
        for(var block:List.of(Blocks.LEAF_LITTER,Blocks.GLOW_LICHEN,Blocks.VINE,Blocks.SCULK_VEIN,Blocks.RESIN_CLUMP)){
            var sim=new BuildSimEngine("top_up",1,limit);
            var before=block.defaultBlockState();
            if(block!=Blocks.LEAF_LITTER)before=before.setValue(block==Blocks.VINE?NORTH:DOWN,true);
            var wanted=block==Blocks.LEAF_LITTER?before.setValue(SEGMENT_AMOUNT,2):before.setValue(EAST,true);
            var item=block.asItem();
            blocks.put(FIRST,before);blueprint.put(FIRST,wanted);
            for(var support:List.of(FIRST.below(),FIRST.north(),FIRST.east()))blocks.put(support,Blocks.STONE.defaultBlockState());
            sim.inventory.stock(0,new ItemStack(item,2));sim.park(64);
            check(sim.run.motion.stationaryPlacement(FIRST) && sim.run.stock.layerDemand(blueprint).equals(Map.of(item,1L)),
                "top-up demand "+block+" "+sim.run.stock.layerDemand(blueprint));
            sim.run.executor.tickEmtCompanion();time+=5;sim.drain();
            check(sim.serverState(FIRST)==wanted && sim.attempts==1 && sim.miningStarts==0,"top-up failed "+before+" -> "+sim.serverState(FIRST));
            sim.run.printer.close();
        }
        System.out.println("TOP_UP_OK litter lichen vine vein resin");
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
        var fence=Blocks.OAK_FENCE.defaultBlockState();var gate=Blocks.OAK_FENCE_GATE.defaultBlockState();
        blueprint.putAll(Map.of(FIRST,Blocks.STONE.defaultBlockState(),water,fence.setValue(WATERLOGGED,true),hand,gate.setValue(OPEN,true)));
        blocks.putAll(Map.of(FIRST,Blocks.DIRT.defaultBlockState(),water,fence,hand,gate));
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
