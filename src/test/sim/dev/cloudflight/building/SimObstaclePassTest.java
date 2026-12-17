package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;

final class SimObstaclePassTest {
    // Y80 west gallery: two five-high walls, fifteen bays and the sixty logged targets.
    static void run(int limit)throws Throwable{
        gallery(limit,85.3,1,4);
        gallery(limit,81.3,3,5);
        mountWidth(1f);
        try {
            gallery(limit,85.3,1,4);
            gallery(limit,81.3,3,5);
        } finally {mountWidth(1.4f);}
        remaining(limit);
    }
    private static void gallery(int limit,double initial,int min,int max)throws Throwable{
        var sim=new BuildSimEngine("trier_gallery",1,limit);
        sim.minDelay=min;sim.maxDelay=max;
        var speed=ghast.getAttribute(Attributes.FLYING_SPEED);var old=speed.getBaseValue();
        speed.setBaseValue(MEASURED_FLYING_SPEED);
        position(new Vec3(24.5,initial,-8.5));
        for(int z:new int[]{0,6})for(int x=0;x<64;x++){
            var base=new BlockPos(x,80,z);
            if(x%8<5){
                for(int y=0;y<=4;y++)blocks.put(base.above(y),Blocks.CHERRY_PLANKS.defaultBlockState());
            }else if(z==0 || x/8!=4){
                var dir=z==0?Direction.SOUTH:Direction.NORTH;
                var trim=base.relative(dir);
                var state=(x%8==6?Blocks.OAK_TRAPDOOR:Blocks.DARK_OAK_TRAPDOOR).defaultBlockState()
                    .setValue(TrapDoorBlock.OPEN,true).setValue(TrapDoorBlock.HALF,Half.TOP).setValue(TrapDoorBlock.FACING,dir);
                blueprint.put(trim,state);
                blocks.put(trim.below(),Blocks.STONE.defaultBlockState());
                for(int y=1;y<=4;y++)blocks.put(trim.above(y),state);
                if(x%8==6){
                    blueprint.put(base,Blocks.LANTERN.defaultBlockState());
                    blocks.put(base.below(),Blocks.STONE.defaultBlockState());
                }
            }
        }
        sim.add(Items.LANTERN,15);sim.add(Items.OAK_TRAPDOOR,15);sim.add(Items.DARK_OAK_TRAPDOOR,30);
        int[] moving={0};
        sim.journal.observe=(event,data)->{
            if(event.equals("place_intent") && sim.run.phase().equals("cruise") && ghast.getDeltaMovement().length()>.02)moving[0]++;
        };
        try{sim.execute();}finally{speed.setBaseValue(old);}
        System.out.println("GALLERY ticks="+time+" moving="+moving[0]+" stops="+sim.count("planned_native_stop")
            +" blocked="+sim.count("route_point_blocked")+" retry="+sim.count("horizontal_retry_route")+" hits="+collisions);
        if(initial<82)check(sim.count("sweep_over_obstacle")>0 && ghast.getY()<82,"low pass did not return after a local lift");
        check(blueprint.size()==60 && collisions==0 && moving[0]>=24 && sim.count("planned_native_stop")<12,"gallery reverted to individual stands");
    }

    private static void remaining(int limit)throws Throwable{
        var sim=new BuildSimEngine("grouped_remaining",1,limit);
        var stone=Blocks.STONE.defaultBlockState();
        for(int x=2;x<=23;x++){
            var p=new BlockPos(x,64,0);blueprint.put(p,stone);blocks.put(p.below(),stone);
        }
        sim.add(Items.STONE,22);
        int[] sent={0};
        sim.journal.observe=(event,data)->{
            if(event.equals("state_transition") && "arm".equals(data.get("phase"))){
                sim.run.finishingLayer=true;sim.run.motion.workY=ghast.getY();
            }
            if(event.equals("place_intent") && sim.run.phase().equals("cruise"))sent[0]++;
        };
        sim.execute();
        check(sim.count("grouped_remainder_pass")>0 && sent[0]>=18 && collisions==0 && sim.count("planned_native_stop")<=1,
            "remaining work not swept in groups: "+sent[0]+" "+sim.journal.events);
        System.out.println("GROUPED_REMAINDER_OK cruise="+sent[0]);
    }
}
