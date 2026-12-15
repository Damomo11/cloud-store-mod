package dev.cloudflight.building;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimLayerOptimizationTest {
    static void run(int limit)throws Throwable{
        flightGuards(limit);
        for(int delay=0;delay<=3;delay++){
            // Relative displacements and initial velocities of three empty Y94 legs.
            emptyFlight(limit,delay,383,-25.17716,17.79051,0,0);
            emptyFlight(limit,delay,868,-26.98213,.02423,-.30402,-.00851);
            emptyFlight(limit,delay,15808,23.62677,0,-.08206,.02523);
        }
        // At four ticks of input lag a second braking pulse used to arrive before the first was observed.
        double turn=Math.toRadians(-161.90355+140);
        for(int delay=4;delay<=5;delay++)emptyFlight(limit,delay,140,-Math.sin(turn)*32,Math.cos(turn)*32,0,0);
        SimObstaclePassTest.run(limit);
        sharedSearch();
        columnSupport(limit);
        supportBeforeWork(limit);
        flyToStand(limit,false);flyToStand(limit,true);
        for(int delay=0;delay<=3;delay++)descend(limit,delay);
        heightPlans();
        SimDirectionalCruiseTest.run(limit);
    }

    private static void flightGuards(int limit)throws Throwable{
        var sim=new BuildSimEngine("empty_guards",1,limit);
        var flight=sim.run.flight;var start=new Vec3(0,66,.7);var goal=start.add(12,0,-12);
        position(start);flight.followPass(start,goal);
        flight.glide(ghast,.34,false,false);
        check(rider.getYRot()==0,"printing leg rotated the passenger");
        flight.glide(ghast,.34,false,true);
        check(rider.getYRot()!=0,"empty leg never turned");
        var left=flight.cameraMotion(new Vec3(.1,0,-.2));var right=flight.cameraMotion(new Vec3(.2,0,-.1));
        check(left.distanceTo(right)<1e-6 && left.dot(goal.subtract(start))>0,"camera followed instantaneous side corrections");
        rider.setYRot(15);ghast.setYRot(15);position(start);
        goal=start.add(24,0,0);
        blocks.put(new BlockPos(8,66,2),Blocks.STONE.defaultBlockState());
        check(flight.clearPath(ghast,start,goal),"invalid narrow route fixture");
        flight.transitTarget(ghast,goal);flight.glide(ghast,.4,true);
        check(rider.getYRot()==15,"narrow exit turned the seat");
    }

    private static void emptyFlight(int limit,int delay,int leg,double dx,double dz,double vx,double vz)throws Throwable{
        var sim=new BuildSimEngine("empty_leg",1,limit);sim.minDelay=sim.maxDelay=delay;
        var start=new Vec3(0,66,0);var goal=start.add(dx,0,dz);var axis=goal.subtract(start).normalize();
        var speed=ghast.getAttribute(Attributes.FLYING_SPEED);double previous=speed.getBaseValue();
        speed.setBaseValue(MEASURED_FLYING_SPEED);
        rider.setYRot(-161.90355f);ghast.setYRot(serverYaw=-161.90364f);position(start);ghast.setDeltaMovement(vx,0,vz);
        var flight=sim.run.flight;boolean transfer=leg!=15808;
        if(transfer)flight.transitTarget(ghast,goal);else flight.route(List.of(goal));
        int changes=0,backward=0;double error=0;boolean done=false;
        while(!done && time<250) {
            var before=rider.input.keyPresses;time++;
            done=transfer?flight.glide(ghast,.4,true):flight.move(ghast);
            var keys=rider.input.keyPresses;
            if(!keys.equals(before))changes++;
            if(keys.backward())backward++;
            physics();
            var offset=ghast.position().subtract(start);
            error=Math.max(error,offset.subtract(axis.scale(axis.dot(offset))).length());
        }
        long arrival=time;
        for(int tick=0;tick<20;tick++){time++;physics();}
        speed.setBaseValue(previous);
        System.out.printf(Locale.ROOT,"EMPTY_LEG leg=%d delay=%d ticks=%d changes=%d backward=%d cross=%.3f end=%.3f collisions=%d%n",
            leg,delay,arrival,changes,backward,error,ghast.position().distanceTo(goal),collisions);
        check(done && collisions==0 && ghast.position().distanceTo(goal)<.2,"unstable empty flight "+leg);
        check(changes<=20 && backward<35 && arrival<150 && error<.7,"empty flight oscillated or stalled "+leg);
    }

    private static void sharedSearch(){
        var start=new Vec3(0,12,0);var box=new net.minecraft.world.phys.AABB(-15,0,-10,20,30,10);
        java.util.function.BiPredicate<Vec3,Vec3> wall=(a,b)->Math.max(a.x,b.x)<3 || Math.min(a.x,b.x)>4;
        var first=new GhastHorizontalRoute.Search(start,new Vec3(10,12,0),box,1);
        while(!first.done())first.tick(wall,p->p.x>8);
        check(first.outcome()==GhastHorizontalRoute.Outcome.NO_PATH && first.visited()>100,"disconnected scene not searched");
        var next=new GhastHorizontalRoute.Search(start,new Vec3(12,12,1),box,1);next.resumeFrom(first);
        while(!next.done())next.tick(wall,p->p.x>10);
        check(next.reused() && next.visited()==0 && next.outcome()==GhastHorizontalRoute.Outcome.NO_PATH,"repeated component flood");
        var changed=new GhastHorizontalRoute.Search(start,new Vec3(12,12,1),box,1);changed.resumeFrom(next);changed.invalidate();
        while(!changed.done())changed.tick((a,b)->true,p->p.x>10);
        check(!changed.reused() && changed.outcome()==GhastHorizontalRoute.Outcome.FOUND,"stale wall after update");
        var pair=new GhastHorizontalRoute.Search(start,new Vec3(12,12,0),box,3);
        var common=new Vec3(13,12,0);pair.shared(common);
        while(!pair.done())pair.tick((a,b)->true,p->p.x>=9);
        check(pair.result().equals(List.of(common)),"shared stand not preferred");
    }
    private static void columnSupport(int limit)throws Throwable{
        var sim=new BuildSimEngine("column_support",1,limit);
        var low=new BlockPos(6,64,2);var head=low.above();
        var sand=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_concrete_powder")).defaultBlockState();
        blueprint.put(low,sand);blueprint.put(head,sand);
        var door=low.east(4);blocks.put(door.below(),Blocks.STONE.defaultBlockState());blocks.put(door.above(),Blocks.STONE.defaultBlockState());
        check(!GhastProjectionPlan.canWork(mc.level,door,Blocks.OAK_DOOR.defaultBlockState()),"occupied upper half allowed");
        blocks.remove(door.above());
        check(GhastProjectionPlan.canWork(mc.level,door,Blocks.OAK_DOOR.defaultBlockState()),"door still blocked after upper cleared");
        blueprint.put(head.east(2).above(),Blocks.STONE.defaultBlockState());
        sim.execute(Set.of(low,head));
        check(sim.count("gravity_support_missing")==1 && sim.debited==1 && sim.run.cells.deferred.entries().stream()
            .allMatch(e->e.reason().contains(low.toShortString())),"lost column dependency or charged unsupported powder");
    }

    private static void supportBeforeWork(int limit)throws Throwable{
        var sim=new BuildSimEngine("layer_support_filter",1,limit);sim.maxDelay=2;
        position(ghast.position().add(0,0,16));
        var plain=new BlockPos(0,64,16);var wall=plain.east(3);
        var wallTorch=wall.north();var ladder=wall.south();var lantern=plain.east(7);
        var sign=plain.east(9);var floatingTorch=plain.east(12);
        var stone=Blocks.STONE.defaultBlockState();
        var torch=Blocks.WALL_TORCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH);
        var rung=Blocks.LADDER.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.SOUTH);
        var hanging=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        blueprint.putAll(Map.of(plain,stone,wall,stone,wallTorch,torch,ladder,rung,lantern,hanging,lantern.above(),stone,
            sign,Blocks.OAK_HANGING_SIGN.defaultBlockState(),sign.above(),stone,floatingTorch,Blocks.TORCH.defaultBlockState()));
        blocks.put(plain.below(),stone);blocks.put(wall.below(),stone);

        var wet=Blocks.WATER.defaultBlockState();
        var view=new LayerProjectedView(mc.level,plain.getY(),Map.of(plain,stone,wall,stone,lantern,wet,lantern.above(),stone,floatingTorch,wet),
            floatingTorch::equals,plain);
        check(view.getBlockState(plain).isAir() && view.getBlockState(floatingTorch).isAir() && view.getFluidState(floatingTorch).isEmpty()
            && view.getBlockState(lantern.above()).isAir() && view.getBlockState(plain.below())==stone
            && view.getFluidState(lantern)==wet.getFluidState(),"layer view leaked its overlay across a floor, self or a permanent failure");
        check(new LayerProjectedView(mc.level,plain.getY(),null,ignored->false,plain).getBlockState(wall).isAir(),"missing layer did not delegate");

        var deferred=Set.of(lantern,sign,floatingTorch);
        var ordinary=Set.of(plain,wall,wallTorch,ladder);
        boolean sawWork=false,sawStop=false,sawRetry=false;
        sim.start();
        while(time<limit && GhastBuilder.active()){
            sim.tick();
            if(sim.run.layer==plain.getY() && !sim.run.retryingLayer && sim.run.motion.workRoute!=null){
                var work=sim.run.motion.workRoute;
                check(deferred.stream().noneMatch(pos->work.owner(pos)>=0),"unsupported target acquired a layer waypoint");
                if(!sawWork){
                    check(ordinary.stream().allMatch(pos->work.owner(pos)>=0),"projected side supports were also deferred");
                    check(sim.run.stock.currentWindow.equals(Map.of(Items.STONE,2L,Items.TORCH,1L,Items.LADDER,1L)),
                        "wrong first-layer material window: "+sim.run.stock.currentWindow);
                    check(sim.count("route_planned")==0 && sim.count("placement_deferred")==deferred.size()
                        && sim.run.cells.deferred.entries().stream().allMatch(entry->deferred.contains(entry.pos())
                            && entry.state().equals("waiting") && entry.reason().contains("当前层施工期间")),"support was not deferred before planning");
                    sawWork=true;
                }
                if(sim.count("route_planned")>0)sawStop=true;
                check(!sim.run.stock.currentWindow.containsKey(Items.LANTERN) && !sim.run.stock.currentWindow.containsKey(Items.OAK_HANGING_SIGN)
                    && sim.run.stock.currentWindow.getOrDefault(Items.TORCH,0L)<=1,"unsupported target entered the first layer's demand");
            }
            if(sim.run.retryingLayer){
                check(sim.serverState(lantern.above())==stone && sim.serverState(sign.above())==stone,"retry started before real ceiling support");
                check(ordinary.stream().allMatch(pos->sim.run.plan.matchesAt(pos,blueprint.get(pos),sim.serverState(pos))),"same-layer target was not built before retry");
                sawRetry=true;
            }
        }
        check(sim.machine.state()==GhastBuildMachine.State.COMPLETE && sawWork && sawStop && sawRetry && collisions==0,
            "support-filter replay did not complete: "+sim.run.status+" "+sim.journal.lastFault);
        for(var pos:List.of(lantern,sign))check(sim.run.plan.matchesAt(pos,blueprint.get(pos),sim.serverState(pos)),
            "upper support did not restore "+pos+": "+sim.serverState(pos)+" ledger="+sim.run.cells.deferred.entries()+" events="+sim.journal.events);
        check(sim.run.cells.deferred.failures()==1 && sim.run.cells.deferred.failed(floatingTorch) && sim.serverState(floatingTorch).isAir(),
            "permanently unsupported torch escaped the retry ledger");
        System.out.printf(Locale.ROOT,"LAYER_SUPPORT_OK earlyDeferred=%d servedOnLayer=%d hangingRetried=2 residual=1 collisions=%d%n",
            deferred.size(),ordinary.size(),collisions);
    }

    private static void flyToStand(int limit,boolean wide)throws Throwable{
        var sim=new BuildSimEngine("fast_park",1,limit);sim.maxDelay=2;
        var start=new Vec3(0,66,0);var goal=start.add(0,0,35);
        var flyingSpeed=ghast.getAttribute(Attributes.FLYING_SPEED);
        double originalSpeed=flyingSpeed.getBaseValue();
        flyingSpeed.setBaseValue(MEASURED_FLYING_SPEED);
        position(start);
        if(wide)sim.run.flight.route(List.of(goal));else sim.run.flight.followPass(start,goal);
        double cruise=0,furthest=start.z;
        boolean settled=false;
        while(time<Math.min(limit,250) && !settled){
            time++;settled=sim.run.flight.glide(ghast,GhastFlight.CRUISE_SPEED,true);physics();
            if(ghast.getZ()>10 && ghast.getZ()<25)cruise=Math.max(cruise,ghast.getDeltaMovement().horizontalDistance());
            furthest=Math.max(furthest,ghast.getZ());
        }
        long arrival=time;
        for(int coast=0;coast<30;coast++){time++;physics();furthest=Math.max(furthest,ghast.getZ());}
        flyingSpeed.setBaseValue(originalSpeed);
        check(cruise>=.28 && settled && ghast.position().distanceTo(goal)<.2 && collisions==0 && furthest<=goal.z+1e-6,
            "35-block parking: wide="+wide+" speed="+cruise+" ticks="+arrival+" end="+ghast.position()+" overshoot="+(furthest-goal.z)+" collisions="+collisions);
        System.out.printf(Locale.ROOT,"ROUTE_CRUISE_OK wide=%b peak=%.3f blocks/tick ticks=%d endError=%.3f overshoot=0 collisions=%d%n",
            wide,cruise,arrival,ghast.position().distanceTo(goal),collisions);
    }

    private static void descend(int limit,int delay)throws Throwable{
        var sim=new BuildSimEngine("vertical_microstep",1,limit);sim.minDelay=sim.maxDelay=delay;
        var start=new Vec3(0,66.4,0);var goal=start.add(0,-.4,0);
        position(start);blocks.put(new BlockPos(0,64,0),Blocks.STONE.defaultBlockState());
        sim.run.flight.route(List.of(goal));
        boolean settled=false;
        while(time<Math.min(limit,30) && !settled){time++;settled=sim.run.flight.move(ghast);physics();}
        long arrival=time;
        for(int coast=0;coast<30;coast++){time++;physics();}
        check(settled && ghast.position().distanceTo(goal)<.2 && collisions==0,
            "0.4-block descent: ticks="+arrival+" delay="+delay+" end="+ghast.position()+" collisions="+collisions);
        System.out.printf(Locale.ROOT,"VERTICAL_MICROSTEP_OK delay=%d ticks=%d endError=%.3f collisions=%d%n",
            delay,arrival,ghast.position().distanceTo(goal),collisions);
    }

    private static void heightPlans(){
        var start=new LayerRoute.Point(-4,.5);
        var strip=new ArrayList<BlockPos>();for(int column=0;column<72;column++)strip.add(new BlockPos(column,64,0));
        var obstacles=Set.of(strip.get(12),strip.get(31),strip.get(53));
        double lift=.5;
        var high=new LayerWorkRoute(strip,start,4,true,Set.of(),obstacles,3,3.5,lift,0);
        check(!high.raised.isEmpty() && high.raised.stream().allMatch(Boolean::booleanValue) && strip.stream().allMatch(pos->high.owner(pos)>=0),
            "scattered obstacles did not choose a single high plane: "+high.raised);
        double entryCost=high.remainingSeconds(start,0,Set.of(),0)-high.remainingSeconds(start,0,Set.of(),lift);
        check(entryCost>lift,"estimated entry did not include settling and re-acceleration");

        var field=new ArrayList<BlockPos>();
        for(int column=0;column<80;column++)for(int row=0;row<30;row++)field.add(new BlockPos(column,64,row));
        var corner=Set.of(new BlockPos(0,64,0));
        var local=new LayerWorkRoute(field,new LayerRoute.Point(-6,.5),4,true,corner,corner,4.5,2.5,lift,0);
        check(local.raised.contains(false) && local.raised.contains(true) && !local.raised.getLast()
            && field.stream().allMatch(pos->local.owner(pos)>=0),"isolated corner did not use a local rise or lost coverage: "+local.raised);
        System.out.printf(Locale.ROOT,"HEIGHT_PLANS_OK uniformLegs=%d uniformSwitches=0 entryCost=%.2f seconds isolatedLowLegs=%d isolatedHighLegs=%d%n",
            high.raised.size(),entryCost,Collections.frequency(local.raised,false),Collections.frequency(local.raised,true));
    }
}
