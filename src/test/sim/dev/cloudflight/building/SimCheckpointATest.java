package dev.cloudflight.building;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.util.Mth;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimCheckpointATest {
    static void run(int limit)throws Throwable{
        var option=Configs.Generic.EASY_PLACE_PROTOCOL;var previous=option.getOptionListValue();
        try{
            option.setOptionListValue(EasyPlaceProtocol.AUTO);
            golden(limit);
            option.setOptionListValue(EasyPlaceProtocol.NONE);
            mixedMaterials(limit);stationaryFlight(limit);
        }finally{option.setOptionListValue(previous);}
    }
    private static void park(BuildSimEngine sim,int layer){
        sim.start();var run=sim.run;while(!run.plan.done())run.plan.tick();
        run.cells.loadTargets(run.plan.targets());run.cells.advanceLayer(layer);run.layer=layer;run.showBatch(null);
        for(var phase:List.of("back","preflight","choose","arm","print"))run.transition(phase,"parked regression fixture");
        run.printer.print();
    }
    private static void golden(int limit)throws Exception{
        var sim=new BuildSimEngine("v3_golden",1,limit);var run=sim.run;
        check(run.motion.effectiveContinuous(),"non-Servux AUTO started in native mode");
        var pos=new BlockPos(-79078,146,-37763);
        var wanted=Blocks.COBBLESTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST).setValue(StairBlock.HALF,Half.TOP);
        position(Vec3.atCenterOf(pos).add(-2,1.3,0));blueprint.put(pos,wanted);sim.add(Items.COBBLESTONE_STAIRS,1);park(sim,pos.getY());
        run.motion.degradeCruise("test parked V3");
        check(!run.motion.effectiveContinuous() && run.usesAirProtocol(pos,wanted),"stopping flight disabled the protocol");
        run.executor.tick();var hit=sim.lastUse;
        check(hit!=null && hit.getBlockPos().equals(pos) && hit.getDirection()==Direction.DOWN && !hit.isInside()
            && hit.getLocation().equals(Vec3.atLowerCornerOf(pos).add(12,0,0)),"#370/#371 wire mismatch: "+hit);
        check(run.cells.v3Confirmed==0,"client click was mistaken for a receipt");
        sim.drain();check(sim.serverState(pos)==wanted && run.cells.v3Confirmed==1,"missing #376 authoritative oriented receipt");
    }
    private static void mixedMaterials(int limit)throws Exception{
        var sim=new BuildSimEngine("native_work_slot",1,limit);var run=sim.run;
        var stairs=new BlockPos(-3,64,-2);var pane=new BlockPos(-4,64,2);var dirt=new BlockPos(0,64,2);
        var adjust=new BlockPos(-5,64,-1);var slab=Blocks.OAK_SLAB.defaultBlockState();
        var stones=List.of(new BlockPos(-1,64,-1),new BlockPos(-1,64,0),new BlockPos(0,64,-1),new BlockPos(0,64,0));
        var stone=Blocks.STONE.defaultBlockState();
        blueprint.put(stairs,Blocks.COBBLESTONE_STAIRS.defaultBlockState().setValue(StairBlock.HALF,Half.TOP));blocks.put(stairs.below(),stone);
        blueprint.put(pane,Blocks.GLASS_PANE.defaultBlockState());blueprint.put(dirt,Blocks.DIRT.defaultBlockState());blocks.put(dirt.below(),stone);
        blueprint.put(adjust,slab.setValue(SlabBlock.TYPE,SlabType.DOUBLE));blocks.put(adjust,slab);
        for(var side:Direction.values())blocks.put(adjust.relative(side),stone);
        for(var pos:stones){blueprint.put(pos,stone);blocks.put(pos.below(),stone);}
        rider.getInventory().setSelectedSlot(5);
        sim.inventory.stock(9,new ItemStack(Items.COBBLESTONE_STAIRS));sim.inventory.stock(23,new ItemStack(Items.GLASS_PANE));
        sim.inventory.stock(12,new ItemStack(Items.STONE,4));sim.inventory.stock(13,new ItemStack(Items.DIRT));
        sim.inventory.stock(14,new ItemStack(Items.OAK_SLAB));
        park(sim,64);var eye=rider.getEyePosition();
        var order=List.of(adjust,stairs,pane,stones.getFirst(),dirt,stones.get(1),stones.get(2),stones.get(3));
        run.cells.current=new LinkedHashMap<>();for(var pos:order)run.cells.current.put(pos,blueprint.get(pos));
        for(var pos:List.of(stairs,pane,adjust))check(!GhastBuilder.nativePlacement(pos,blueprint.get(pos)) && !run.usesAirProtocol(pos,blueprint.get(pos))
            && !run.motion.toggleVisible(Map.entry(pos,blueprint.get(pos)),eye),"non-executable native target advertised: "+pos);
        run.executor.tick();
        check(sim.inventory.swaps==1 && sim.count("native_click_unavailable")==2 && sim.count("place_packet")==4
            && sim.count("place_intent")==4 && sim.inventory.slots.getItem(9).is(Items.COBBLESTONE_STAIRS)
            && run.cells.intentTick.keySet().equals(Set.copyOf(stones)),"#444/#445 or lost same-material throughput: "+sim.journal.events);
        var intent=sim.journal.lastIntent;var last=stones.getLast();
        check(last.toShortString().equals(intent.get("target")) && last.below().toShortString().equals(intent.get("clicked")) && "UP".equals(intent.get("face"))
            && Boolean.TRUE.equals(intent.get("nativePlacement")) && Integer.valueOf(5).equals(intent.get("slot")) && "minecraft:stone".equals(intent.get("item")),"incomplete intent: "+intent);
        sim.drain();run.prune();run.ticks++;sim.vetoUse=true;run.executor.tick();
        check(sim.vetoes==1 && sim.inventory.swaps==2 && !run.cells.placeAttempts.containsKey(dirt) && sim.count("place_intent")==4 && sim.count("place_packet")==4,"veto recorded a phantom attempt");
        sim.vetoUse=false;run.ticks++;run.executor.tick();sim.drain();run.prune();
        check(run.cells.current.keySet().equals(Set.of(stairs,pane,adjust)),"unexpected unbuilt candidates: "+run.cells.current);
        run.ticks=5;run.lastProgress=run.ticks;run.lastPlace=BuildTime.now();run.motion.print(GhastEquipment.read(rider));
        check(!run.phase().equals("print") && sim.count("print_stalled")==0 && sim.count("print_no_click_face")==1,"#487: no face and no outstanding receipt, but still parked");
        run.transition("arm","next retry stand");run.transition("print","retry settled outside a native face");run.motion.retryTarget=stairs;run.motion.print(GhastEquipment.read(rider));
        check(run.phase().equals("fly") && stairs.equals(run.motion.repairTarget),"settled native retry did not seek a different stand");
        sim.inventory.stock(0,new ItemStack(Items.GLASS));sim.inventory.stock(1,new ItemStack(Items.IRON_BLOCK));
        check(run.executor.selectSlot(Items.GLASS) && !run.executor.selectSlot(Items.IRON_BLOCK) && !run.executor.selectSlot(Items.GLASS_PANE)
            && rider.getInventory().getSelectedSlot()==0,"second material switch after hotbar selection");
    }
    private static void stationaryFlight(int limit)throws Throwable{
        var sim=new BuildSimEngine("native_stations",1,limit);var run=sim.run;var stone=Blocks.STONE.defaultBlockState();
        for(var pos:List.of(new BlockPos(0,64,0),new BlockPos(15,64,0),new BlockPos(15,64,14),new BlockPos(-2,64,14))){
            blueprint.put(pos,stone);blocks.put(pos.below(),stone);
        }
        sim.add(Items.STONE,4);sim.start();check(!run.motion.continuous,"native fixture did not start parked");
        int legs=0;double total=0,max=0;Vec3 start=null;
        while(time<limit && GhastBuilder.active()){
            boolean flying=run.phase().equals("fly");float before=ghast.getYRot();
            if(flying && start==null){start=ghast.position();total=0;}
            sim.tick();
            if(flying){
                total+=Math.abs(Mth.wrapDegrees(ghast.getYRot()-before));
                if(!run.phase().equals("fly")){
                    if(ghast.position().distanceTo(start)>2){legs++;max=Math.max(max,total);}
                    start=null;
                }else check(GhastBuilder.cameraMotion()!=null,"native travel lost its display velocity");
            }
        }
        check(sim.machine.state()==GhastBuildMachine.State.COMPLETE && sim.nativeClicks==4 && legs>=3 && max<90 && collisions==0 && sim.count("print_stalled")==0,
            "native flight: legs="+legs+" maxYaw="+max+" collisions="+collisions+" events="+sim.journal.events);
        System.out.printf(Locale.ROOT,"Checkpoint A: #370/#371/#376, 1 SWAP / 4 placements, no phantom intent or empty stall; %d native legs, max |yaw| sum %.1f°, %d collisions PASS%n",legs,max,collisions);
    }
}
