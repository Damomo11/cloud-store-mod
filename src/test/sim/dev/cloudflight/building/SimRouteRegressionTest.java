package dev.cloudflight.building;

import java.util.Map;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimRouteRegressionTest {
    static void run(int limit)throws Throwable{
        SimCheckpointATest.run(limit);
        unsupportedProtocol(limit);
        locallySilentProtocol(limit);
        interruptedProtocol(limit);
        interactiveSupports(limit);
        blockedRetry(limit);
        doubleChests(limit);
        protectedSite(limit);
        eave(63,false,limit);eave(69,false,limit);eave(63,true,limit);
    }
    private static void unsupportedProtocol(int limit)throws Throwable{
        var sim=new BuildSimEngine("v3_silent",1,limit);sim.v3Supported=false;sim.minDelay=1;sim.maxDelay=4;
        var first=new BlockPos(0,64,0);var stone=Blocks.STONE.defaultBlockState();
        var layers=List.of(Blocks.STONE,Blocks.OAK_LOG,Blocks.DIRT,Blocks.COBBLESTONE);
        for(int layer=0;layer<layers.size();layer++)blueprint.put(first.above(layer),layers.get(layer).defaultBlockState());
        blocks.put(first.below(),stone);sim.execute();
        check(sim.silentRejects==3*BuildCellLedger.MAX_SILENT_V3 && sim.nativeClicks==4 && sim.count("printer_protocol_silent")==1
            && sim.count("printer_protocol_silent_cell")==2 && sim.count("cruise_degraded_to_stationary")==1 && !sim.run.motion.continuous && sim.delivered==4,"silent V3 did not fall back across layers: "+sim.journal.events);
    }
    private static void locallySilentProtocol(int limit)throws Throwable{
        var sim=new BuildSimEngine("v3_silent_cell",1,limit);sim.minDelay=1;sim.maxDelay=4;
        var first=new BlockPos(0,64,0);var special=first.above();var stone=Blocks.STONE.defaultBlockState();
        blocks.put(first.below(),stone);blueprint.put(first,stone);blueprint.put(special,Blocks.OAK_LOG.defaultBlockState());blueprint.put(special.above(),stone);
        sim.silentV3Cells.add(special);sim.execute();
        check(sim.silentRejects==BuildCellLedger.MAX_SILENT_V3 && sim.nativeClicks==1 && sim.count("printer_protocol_silent_cell")==1
            && sim.run.motion.continuous && sim.count("cruise_degraded_to_stationary")==0,"one silent cell disabled V3 for the build: "+sim.journal.events);
    }
    private static void interruptedProtocol(int limit)throws Throwable{
        var sim=new BuildSimEngine("v3_silent_streak",1,limit);var first=new BlockPos(0,64,0);
        var layers=List.of(Blocks.STONE,Blocks.OAK_LOG,Blocks.DIRT,Blocks.BIRCH_LOG,Blocks.COBBLESTONE,Blocks.ANDESITE,Blocks.GRANITE,Blocks.STONE);
        blocks.put(first.below(),Blocks.STONE.defaultBlockState());
        for(int layer=0;layer<layers.size();layer++){
            var pos=first.above(layer);var block=layers.get(layer);blueprint.put(pos,block.defaultBlockState());
            if(block!=Blocks.STONE && block!=Blocks.BIRCH_LOG)sim.silentV3Cells.add(pos);
        }
        sim.execute();
        check(sim.silentRejects==5*BuildCellLedger.MAX_SILENT_V3 && sim.nativeClicks==6 && sim.count("printer_protocol_silent_cell")==4
            && !sim.run.motion.continuous && sim.count("cruise_degraded_to_stationary")==1,"expected V3 success to reset two silent cells, then global fallback on the third: "+sim.journal.events);
    }
    private static void interactiveSupports(int limit)throws Throwable{
        var sim=new BuildSimEngine("interactive_supports",1,limit);sim.interceptScreens=true;sim.run.motion.continuous=false;
        var stone=Blocks.STONE.defaultBlockState();var chest=Blocks.CHEST.defaultBlockState();
        var plain=new BlockPos(0,64,0);var torch=plain.east(3);var sign=plain.east(6);var blocked=plain.east(9);
        var wallTorch=Blocks.WALL_TORCH.defaultBlockState().setValue(net.minecraft.world.level.block.WallTorchBlock.FACING,Direction.NORTH);
        blueprint.put(plain,stone);blueprint.put(torch,wallTorch);blueprint.put(sign,Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.WallSignBlock.FACING,Direction.NORTH));
        blueprint.put(blocked,stone);
        for(var pos:java.util.List.of(plain,torch,sign)){blocks.put(pos.below(),chest);blocks.put(pos.south(),stone);}
        blocks.put(blocked.below(),Blocks.BARREL.defaultBlockState());
        sim.execute(Set.of(blocked));
        check(sim.openedScreens==0 && sim.nativeClicks==3 && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel")),"unsafe support click or whole build paused: "+sim.journal.lastFault);

        var probe=new BuildSimEngine("unguarded_chest_click",1,limit);probe.interceptScreens=true;blueprint.put(plain,stone);blocks.put(plain.below(),chest);probe.add(Items.STONE,1);probe.start();
        var hit=new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(plain.below()).add(0,.5,0),Direction.UP,plain.below(),false);
        probe.use(hit,net.minecraft.world.InteractionHand.MAIN_HAND);probe.drain();
        check(probe.openedScreens==1 && dev.cloudflight.compat.MinecraftCompat.screen(mc)!=null && probe.serverState(plain).isAir() && probe.inventory.slots.countItem(Items.STONE)==1,"control click did not open the chest GUI");
    }
    private static void protectedSite(int limit)throws Throwable{
        var sim=new BuildSimEngine("protected_site",1,limit);
        var chestPos=new BlockPos(0,64,0);var barrelPos=chestPos.east();var boxPos=chestPos.east(2);
        var stale=chestPos.east(3);var rotated=chestPos.east(4);var frameBase=chestPos.east(5);var free=chestPos.east(6);
        var chest=Blocks.CHEST.defaultBlockState();var box=Blocks.SHULKER_BOX.defaultBlockState();var stone=Blocks.STONE.defaultBlockState();
        var existing=Map.of(chestPos,chest,barrelPos,Blocks.BARREL.defaultBlockState(),boxPos,box,stale,Blocks.DIRT.defaultBlockState(),rotated,chest,frameBase,Blocks.OAK_PLANKS.defaultBlockState());
        existing.forEach((pos,state)->{blueprint.put(pos,stone);blocks.put(pos,state);});blueprint.put(free,stone);
        blueprint.put(rotated,chest.setValue(ChestBlock.FACING,chest.getValue(ChestBlock.FACING).getOpposite()));
        blueprint.keySet().forEach(pos->blocks.put(pos.below(),stone));
        var storedChest=new ChestBlockEntity(chestPos,chest);storedChest.setItem(2,new ItemStack(Items.DIAMOND,19));blockEntities.put(chestPos,storedChest);
        var storedBox=new ShulkerBoxBlockEntity(boxPos,box);storedBox.setItem(7,new ItemStack(Items.EMERALD,53));blockEntities.put(boxPos,storedBox);
        blockEntities.put(stale,new ChestBlockEntity(stale,chest));
        frames.add(new ItemFrame(mc.level,frameBase.above(),Direction.UP));
        sim.execute(existing.keySet());
        check(sim.mining==0 && sim.miningStarts==0 && sim.miningContinues==0 && sim.serverState(free)==stone,"protected site mined or stopped other construction");
        existing.forEach((pos,state)->check(sim.serverState(pos)==state && blocks.get(pos)==state,"protected block changed: "+pos));
        check(blockEntities.get(chestPos)==storedChest && storedChest.getItem(2).is(Items.DIAMOND) && storedChest.getItem(2).getCount()==19
            && blockEntities.get(boxPos)==storedBox && storedBox.getItem(7).is(Items.EMERALD) && storedBox.getItem(7).getCount()==53,"stored contents changed");
        check("CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel")) && sim.run.cells.deferred.entries().stream().allMatch(entry->
            entry.reason().contains(entry.pos().equals(frameBase)?"展示框":"容器或方块实体") && entry.reason().contains("人工确认")),"missing property-protection ledger: "+sim.run.cells.deferred.entries());
    }
    private static void blockedRetry(int limit)throws Throwable{
        var sim=new BuildSimEngine("blocked_retry",1,limit);var stone=Blocks.STONE.defaultBlockState();
        var cached=Set.of(new BlockPos(16,64,0),new BlockPos(18,64,0));var upper=new BlockPos(2,66,0);
        for(var pos:cached){blueprint.put(pos,stone);sim.run.cells.deferred.defer(pos,stone.toString(),"上一层延后",false);}
        sim.run.cells.deferred.completed(65);sim.run.cells.deferred.beginRetry();sim.run.cells.deferred.retryHeight(ghast.getY());
        for(var pos:BlockPos.betweenClosed(-4,65,-2,-1,65,1))
            if(pos.getX()==-4 || pos.getX()==-1 || pos.getZ()==-2 || pos.getZ()==1)blocks.put(pos.immutable(),stone);
        var trim=Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN,true).setValue(TrapDoorBlock.FACING,Direction.EAST);
        blocks.put(new BlockPos(-3,65,-1),trim);blocks.put(new BlockPos(-3,65,0),trim);
        var ascent=new Vec3(ghast.getX(),upper.getY()+1.3,ghast.getZ());
        check(!sim.run.flight.clearPath(ghast,ghast.position(),ascent) && sim.run.flight.clearEntry(ghast,ascent),"expected a tight but clear vertical exit");
        blueprint.put(upper,stone);blocks.put(upper.below(),stone);sim.add(Items.STONE,3);
        sim.execute(cached);
        check(sim.count("retry_start_blocked")==cached.size() && collisions==0 && sim.serverState(upper)==stone
            && sim.run.cells.deferred.entries().stream().allMatch(entry->entry.state().equals("unverified")),
            "sealed retry lost its unverified cells or failed to build above them: "+sim.run.cells.deferred.entries());
    }
    private static void doubleChests(int limit)throws Throwable{
        var sim=new BuildSimEngine("paired_storage",1,limit);sim.maxDelay=2;
        var single=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.EAST);
        var left=single.setValue(ChestBlock.TYPE,ChestType.LEFT);var right=single.setValue(ChestBlock.TYPE,ChestType.RIGHT);
        for(int row=0;row<6;row++){
            var first=new BlockPos(row,64,0);var second=first.relative(ChestBlock.getConnectedDirection(left));
            blueprint.put(first,left);blueprint.put(second,right);
            blocks.put(first.below(),Blocks.STONE.defaultBlockState());blocks.put(second.below(),Blocks.STONE.defaultBlockState());
        }
        sim.execute();
        check(sim.nativeClicks==blueprint.size()&&sim.mining==0&&sim.count("horizontal_retry_checked")<=blueprint.size(),"double chests rebuilt first halves or repeatedly searched them");
    }
    private static void eave(double fromY,boolean dynamic,int limit)throws Throwable{
        var sim=new BuildSimEngine(dynamic?"changed_entry":fromY<65?"under_eave":"over_eave",2,limit);
        position(new Vec3(-2,fromY,0));var target=new BlockPos(4,64,0);
        blueprint.put(target,Blocks.STONE.defaultBlockState());blocks.put(target.below(),Blocks.STONE.defaultBlockState());
        if(!dynamic){
            for(int column=-4;column<=-1;column++)for(int depth=-2;depth<=2;depth++)blocks.put(new BlockPos(column,67,depth),Blocks.STONE.defaultBlockState());
            sim.execute();
            check(sim.count("layer_entry_detour")>0&&sim.count("flight_collision_stop")==0,"clipped eave or skipped the two-leg entry");
            return;
        }
        sim.start();boolean inserted=false,removed=false;var roof=new BlockPos(-2,67,0);
        while(time<limit && GhastBuilder.active()){
            sim.tick();
            if(!inserted&&sim.run.enteringLayer){sim.run.routeRound=3;sim.echo(roof,Blocks.STONE.defaultBlockState());inserted=true;}
            if(!removed&&sim.count("flight_collision_stop")>0){sim.echo(roof,Blocks.AIR.defaultBlockState());removed=true;}
        }
        check(removed&&sim.count("flight_recovery_wait")==1&&sim.count("layer_entry_detour")>0
            &&sim.machine.state()==GhastBuildMachine.State.COMPLETE&&sim.serverState(target)==blueprint.get(target),"changed entry retried the failed column or lost the layer: "+sim.run.status);
    }
}
