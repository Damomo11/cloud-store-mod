package dev.cloudflight.building;

import static dev.cloudflight.building.GhastBuilder.MC;
import java.time.Instant;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.Vec3;

/** Capture primitives on the client thread. Do not read any world or inventory state on the writer. */
final class BuildDebugTrace {
    private final GhastBuildJournal journal;
    private long start,previous,decisionEnd;
    private String before;
    private int candidates;
    private final Map<String,Integer> reasons=new LinkedHashMap<>();
    private final List<String> examples=new ArrayList<>();

    BuildDebugTrace(GhastBuildJournal journal){this.journal=journal;}
    void begin(String phase){
        before=phase;previous=start;start=System.nanoTime();decisionEnd=0;
        candidates=-1;reasons.clear();examples.clear();
    }
    void decided(){decisionEnd=System.nanoTime();}
    void candidates(int count){candidates=count;}
    void skipped(BlockPos pos,String reason){
        reasons.merge(reason,1,Integer::sum);
        if(examples.size()<6)examples.add(pos.toShortString()+" "+reason);
    }
    private static List<Double> xyz(Vec3 v){return List.of(v.x,v.y,v.z);}
    void end(GhastBuilder run){
        long now=System.nanoTime();
        try{
            var row=new LinkedHashMap<String,Object>();
            row.put("at",Instant.now().toString());row.put("tick",run.ticks);
            row.put("phaseBefore",before);row.put("phase",run.phase());row.put("phaseTicks",run.age);
            if(previous!=0)row.put("intervalUs",(start-previous)/1000);
            row.put("logicUs",(now-start)/1000);
            if(decisionEnd!=0){
                row.put("decisionUs",(decisionEnd-start)/1000);
                row.put("executorUs",(now-decisionEnd)/1000);
            }
            row.put("layer",run.layer);if(run.activeZone!=null)row.put("zone",run.activeZone.key());
            row.put("retryLayer",run.retryingLayer);row.put("confirmed",run.confirmed);
            row.put("remainingHere",run.cells.current.size());row.put("ticksSinceProgress",run.ticks-run.lastProgress);
            row.put("stopIndex",run.motion.stop);row.put("stops",run.motion.route.size());
            row.put("routeRound",run.routeRound);row.put("confirmationWaits",run.confirmationWaits);
            if(Double.isFinite(run.motion.workY))row.put("workY",run.motion.workY);
            if(run.flight.goal()!=null)row.put("goal",xyz(run.flight.goal()));
            if(run.flight.activeWaypoint()!=null)row.put("waypoint",xyz(run.flight.activeWaypoint()));
            if(run.liveTarget!=null)row.put("target",run.liveTarget.toShortString());
            if(run.priorityTarget!=null)row.put("priority",run.priorityTarget.toShortString());
            if(run.motion.retryTarget!=null)row.put("retryTarget",run.motion.retryTarget.toShortString());
            row.put("printerEnabled",run.printer!=null && run.printer.enabled);
            row.put("continuous",run.motion.continuous);
            if(run.visibleBatch!=null)row.put("visible",run.visibleBatch.size());
            if(run.stock.supply!=null){
                row.put("supplyStage",run.stock.supply.stage());
                row.put("orderPending",run.stock.supply.pending());
            }
            if(candidates>=0)row.put("candidates",candidates);
            if(!reasons.isEmpty()){row.put("skipped",Map.copyOf(reasons));row.put("examples",List.copyOf(examples));}
            var player=MC.player;
            if(player!=null){
                if(run.ticks%20==0){
                    row.put("fps",MC.getFps());
                    var info=player.connection==null?null:player.connection.getPlayerInfo(player.getUUID());
                    if(info!=null)row.put("pingMs",info.getLatency());
                }
                row.put("player",xyz(player.position()));row.put("yaw",player.getYRot());row.put("pitch",player.getXRot());
                var mount=player.getVehicle();
                if(mount!=null && mount.getUUID().equals(run.mountId)){
                    row.put("mount",xyz(mount.position()));row.put("velocity",xyz(mount.getDeltaMovement()));
                    row.put("mountYaw",mount.getYRot());
                    if(run.flight.goal()!=null)row.put("distance",mount.position().distanceTo(run.flight.goal()));
                }
                var stack=player.getMainHandItem();
                row.put("slot",player.getInventory().getSelectedSlot());
                row.put("item",BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());row.put("count",stack.getCount());
                var input=player.input.keyPresses;
                row.put("keys",(input.forward()?"W":"")+(input.backward()?"S":"")+(input.left()?"A":"")+
                    (input.right()?"D":"")+(input.jump()?"J":"")+(input.shift()?"C":""));
            }
            String error=journal.debugFrame(row);
            if(!error.isEmpty())stop(run,error);
        }catch(Exception problem){stop(run,problem.getClass().getSimpleName());}
    }
    private static void stop(GhastBuilder run,String reason){
        run.debug=null;
        GhastBuilder.report("建造 Debug 已停止 · "+reason+"，常规施工记录继续保留");
    }
}
