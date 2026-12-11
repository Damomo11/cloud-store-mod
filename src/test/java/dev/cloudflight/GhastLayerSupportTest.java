package dev.cloudflight;

import dev.cloudflight.building.GhastProjectionPlan;
import dev.cloudflight.building.GhastPrinter;
import dev.cloudflight.building.GhastPlacement;
import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastBuildMachine;
import dev.cloudflight.building.GhastMiningGuard;
import java.lang.reflect.Proxy;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class GhastLayerSupportTest {
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static Object field(Object owner,String name)throws Exception {
        var field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);
    }
    public static void main(String[] args)throws Exception {
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        Map<BlockPos,BlockState> actual=new HashMap<>();
        var world=(LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},(proxy,method,values)->{
            if(method.getName().equals("getBlockState"))return actual.getOrDefault(values[0],Blocks.AIR.defaultBlockState());
            if(method.getName().equals("getBlockEntity"))return null;
            if(method.getName().equals("hasChunkAt"))return true;
            throw new UnsupportedOperationException(method.getName());
        });
        var lantern=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        check(GhastPlacement.support(lantern)==net.minecraft.core.Direction.UP && GhastPlacement.faceOnly(lantern),"hanging lantern lost its real upper support click");
        check(GhastPlacement.support(Blocks.SOUL_LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true))==net.minecraft.core.Direction.UP,"soul hanging lantern missed native support clicks");
        check(GhastPlacement.support(Blocks.LANTERN.defaultBlockState())==net.minecraft.core.Direction.DOWN,"standing lantern lost its lower support click");
        for(var chest:List.of(Blocks.CHEST,Blocks.TRAPPED_CHEST))
            check(GhastPrinter.requiresLook(chest.defaultBlockState()),"a client version omitted native chest orientation and joining");
        NavigableMap<Integer,Map<BlockPos,BlockState>> remaining=new TreeMap<>();
        Map<BlockPos,BlockState> lights=new LinkedHashMap<>(),support=new LinkedHashMap<>();
        for(int z:new int[]{-37746,-37741,-37709,-37704}) {
            var pos=new BlockPos(-78998,77,z);
            lights.put(pos,lantern);support.put(pos.above(),Blocks.STONE.defaultBlockState());
            check(!lantern.canSurvive(world,pos),"captured hanging lantern unexpectedly survived without upper support");
        }
        remaining.put(77,lights);remaining.put(78,support);
        check(GhastProjectionPlan.buildableLayer(remaining,77,world,Set.of()).orElseThrow()==78,"unfinished lantern layer blocked its future support layer");
        check(remaining.get(77).size()==4 && remaining.get(78).size()==4,"selecting support discarded pending blocks");
        var ordinary=new BlockPos(-78990,77,-37746);lights.put(ordinary,Blocks.STONE.defaultBlockState());
        check(GhastProjectionPlan.buildableLayer(remaining,77,world,Set.of()).orElseThrow()==77,"ordinary work on the lower layer was skipped");
        lights.remove(ordinary);
        actual.putAll(support);
        check(GhastProjectionPlan.buildableLayer(remaining,78,world,Set.of()).orElseThrow()==77,"newly supported lower-layer work was left behind while climbing");
        remaining.remove(78);
        check(GhastProjectionPlan.buildableLayer(remaining,77,world,Set.of()).orElseThrow()==77 && lights.size()==4,"confirmed upper support did not return the retained lanterns to construction");
        try {GhastProjectionPlan.buildableLayer(remaining,77,world,lights.keySet());throw new AssertionError("supported failed work was treated as a support dependency");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("77"),"blocked layer was not identified");}
        remaining.put(78,support);
        try {GhastProjectionPlan.buildableLayer(remaining,77,world,lights.keySet());throw new AssertionError("deferred lower layer allowed construction to climb");}
        catch(IllegalStateException expected){}
        remaining.remove(78);
        actual.clear();
        check(GhastProjectionPlan.buildableLayer(remaining,77,world,Set.of()).isEmpty() && lights.size()==4,"unsupported targets were discarded while selecting the next layer");

        var anvilPos=new BlockPos(4,77,4);
        check(!GhastProjectionPlan.hasSupport(world,anvilPos,Blocks.ANVIL.defaultBlockState()),"floating anvil was considered printable");
        actual.put(anvilPos.below(),Blocks.STONE.defaultBlockState());
        check(GhastProjectionPlan.hasSupport(world,anvilPos,Blocks.ANVIL.defaultBlockState()),"supported anvil was rejected");
        var bases=dev.cloudflight.building.GhastTargetWorld.externalBases(List.of(new net.minecraft.world.phys.AABB(-17,168,-2,1,170,1)),-1,-1);
        check(bases.size()==32 && bases.contains(new BlockPos(-16,167,-1)) && !bases.contains(new BlockPos(-17,167,-1)),"external foundation crossed a negative chunk boundary");
        check(bases.stream().allMatch(p->p.getY()==167),"foundation context overwrote selected source cells");
        var regions=List.of(new net.minecraft.world.phys.AABB(0,10,0,2,12,2),new net.minecraft.world.phys.AABB(1,9,1,2,10,2));
        var multi=dev.cloudflight.building.GhastTargetWorld.externalBases(regions,0,0);
        check(!multi.contains(new BlockPos(1,9,1)) && multi.contains(new BlockPos(1,8,1)) && multi.size()==4,"another selected region was replaced by actual-world context");
        var bad=lights.keySet().iterator().next();actual.put(bad,Blocks.STONE.defaultBlockState());
        check(GhastProjectionPlan.canWork(world,bad,lantern),"missing support prevented removal of a wrong block");
        check(GhastProjectionPlan.buildableLayer(remaining,77,world,Set.of()).orElseThrow()==77,"repair work was skipped for a higher layer");
        actual.remove(bad);
        var constructor=GhastBuilder.class.getDeclaredConstructor();constructor.setAccessible(true);
        var controller=constructor.newInstance();var cells=field(controller,"cells");
        @SuppressWarnings("unchecked")var pending=(NavigableMap<Integer,Map<BlockPos,BlockState>>)field(cells,"targets");
        var lower=new BlockPos(1,77,1);var active=new BlockPos(1,80,1);var above=new BlockPos(1,81,1);
        for(var pos:List.of(lower,active,above))pending.put(pos.getY(),new LinkedHashMap<>(Map.of(pos,Blocks.STONE.defaultBlockState())));
        var advance=GhastBuilder.class.getDeclaredMethod("advanceLayer",int.class);advance.setAccessible(true);advance.invoke(controller,80);
        var target=GhastBuilder.class.getDeclaredMethod("targetAt",BlockPos.class);target.setAccessible(true);
        check(target.invoke(controller,lower)==null && target.invoke(controller,active)!=null && target.invoke(controller,above)==null,
            "printing window lost pending lower work or admitted a future layer");
        var visible=GhastBuilder.class.getDeclaredMethod("nearby",net.minecraft.world.phys.Vec3.class,net.minecraft.world.phys.Vec3.class,double.class);visible.setAccessible(true);
        try(var entries=(java.util.stream.Stream<?>)visible.invoke(controller,net.minecraft.world.phys.Vec3.atCenterOf(active),null,6.2)){
            check(entries.count()==1,"visible receipt bookkeeping did not cover lower and active layers");
        }
        @SuppressWarnings("unchecked")var deferred=(Set<BlockPos>)field(cells,"deferredPlacement");
        @SuppressWarnings("unchecked")var attempts=(Map<BlockPos,Integer>)field(cells,"placeAttempts");
        deferred.add(lower);attempts.put(lower,9);
        advance.invoke(controller,81);
        check(deferred.isEmpty() && !attempts.containsKey(lower) && pending.get(77).containsKey(lower),
            "advancing failed to release a deferred target or discarded its missing-block record");
        var resumeLayer=GhastBuilder.class.getDeclaredField("resumeLayer");resumeLayer.setAccessible(true);resumeLayer.setInt(controller,81);
        var reconcile=GhastBuilder.class.getDeclaredMethod("reconcileDeferred");reconcile.setAccessible(true);reconcile.invoke(controller);
        var ledger=(dev.cloudflight.building.GhastDeferredWork)field(cells,"deferred");
        check(ledger.completedThrough()==80&&ledger.failed(lower)&&ledger.failed(active)&&!ledger.failed(above),
            "saved working Y did not suppress unregistered old-layer work or skipped the active layer");
        var instance=GhastBuilder.class.getDeclaredField("instance");instance.setAccessible(true);var previous=instance.get(null);
        var running=GhastBuilder.class.getDeclaredField("running");running.setAccessible(true);boolean wasRunning=running.getBoolean(null);
        try {
            instance.set(null,controller);
            var rejected=Blocks.OAK_STAIRS.defaultBlockState();
            var remember=GhastBuilder.class.getDeclaredMethod("rememberNative",BlockPos.class,BlockState.class);remember.setAccessible(true);
            remember.invoke(controller,new BlockPos(41,80,40),rejected);
            check(GhastBuilder.nativePlacement(new BlockPos(40,80,40),rejected),"a known rejected state repeated protocol placement at another position");
            check(!GhastBuilder.nativePlacement(new BlockPos(40,80,40),rejected.cycle(BlockStateProperties.HORIZONTAL_FACING)),"one rejected orientation forced the entire block type into fallback");
            check(!GhastBuilder.nativePlacement(new BlockPos(40,80,40),Blocks.STONE.defaultBlockState()),"protocol fallback affected unrelated ordinary blocks");
            running.setBoolean(null,true);
            var machine=(GhastBuildMachine)field(controller,"machine");
            for(var state:List.of(GhastBuildMachine.State.SCAN,GhastBuildMachine.State.BACK,
                    GhastBuildMachine.State.PREFLIGHT,GhastBuildMachine.State.CHOOSE,
                    GhastBuildMachine.State.ARM,GhastBuildMachine.State.CRUISE))
                machine.move(state,false,"stationary guard regression",java.time.Instant.now(),System.nanoTime());
            check(machine.prints(true,false),"stationary correction gate disabled ordinary continuous printing");
            check(!GhastBuilder.stationaryPrinting() && !GhastMiningGuard.safe(active),"cruising admitted mining before a stationary work stop");
            machine.move(GhastBuildMachine.State.SETTLE,false,"braking",java.time.Instant.now(),System.nanoTime());
            check(!GhastBuilder.stationaryPrinting() && !GhastMiningGuard.safe(active),"braking admitted mining before settling completed");
            machine.move(GhastBuildMachine.State.PRINT,false,"stationary",java.time.Instant.now(),System.nanoTime());
            check(GhastBuilder.stationaryPrinting(),"stationary work stop could not enter its correction path");
            machine.move(GhastBuildMachine.State.CRUISE,false,"resume",java.time.Instant.now(),System.nanoTime());
            check(!GhastBuilder.stationaryPrinting() && !GhastMiningGuard.safe(active),"resuming movement left the mining gate open");
            machine.move(GhastBuildMachine.State.PAUSED,false,"takeover",java.time.Instant.now(),System.nanoTime());
            check(!GhastBuilder.stationaryPrinting() && !GhastMiningGuard.safe(active),"player takeover left the mining gate open");
        } finally {running.setBoolean(null,wasRunning);instance.set(null,previous);}
        System.out.println("Passed captured four hanging lanterns, upper support selection, lower-layer priority and retained completion evidence");
    }
}
