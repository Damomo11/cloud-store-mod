package dev.cloudflight.building;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimRouteRegressionTest {
    static void run(int limit)throws Throwable{
        doubleChests(limit);
        eave(63,false,limit);eave(69,false,limit);eave(63,true,limit);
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
