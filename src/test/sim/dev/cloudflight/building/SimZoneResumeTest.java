package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import com.google.gson.*;
import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import dev.cloudflight.building.GhastProjectionPlan.ZonePass;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class SimZoneResumeTest {
    private static final int LOW=64;
    private static final ZoneId NEAR=new ZoneId(0,0),FAR=new ZoneId(1,0);
    private static final BlockPos WATER=new BlockPos(30,LOW,30),CHEST=new BlockPos(32,LOW,30);
    private static final BlockPos FIRST_RETRY=new BlockPos(33,LOW,29),SECOND_RETRY=new BlockPos(35,LOW,29);

    static void run(int limit)throws Throwable {
        retainedCounts();partialView(limit);
        activeWork(limit);pendingOrder(limit);startLayer(limit,false,false);startLayer(limit,false,true);startLayer(limit,true,true);migrateLegacy(limit);
        System.out.println("ZONE_RESUME_OK: work, zone_transit, seam, deferred_retry, unresolved original, legacy and explicit start; closed ledgers");
    }
    private static void retainedCounts(){
        var ledger=new GhastDeferredWork();
        var a=new BlockPos(-1,LOW,-64);var b=new BlockPos(-64,LOW,-1);var zone=ZoneId.of(a);
        ledger.defer(a,"stone","waiting",false);ledger.defer(a,"stone","failed",true);
        ledger.keepOnLayer(b,"stone");ledger.unverified(a.above(),"stone","unverified");
        ledger.defer(a.east(),"stone","other zone",true);
        check(ledger.retainedIn(LOW,zone)==2 && ledger.retainedIn(LOW+1,zone)==1,"replaced or pending entry counted incorrectly");
        var restored=GhastDeferredWork.read(ledger.snapshot());
        restored.resolved(a);restored.resolved(a);restored.resolved(b);
        check(restored.retainedIn(LOW,zone)==0 && restored.retainedIn(LOW+1,zone)==1
            && restored.retainedIn(LOW,ZoneId.of(a.east()))==1,"restored counts drifted across a zone boundary");
    }
    private static void partialView(int limit)throws Exception {
        var sim=fixture(limit,"zone_partial_view");
        var far=stone(157,LOW,29);var high=stone(29,LOW+1,29);blocks.put(high,blueprint.get(high));
        // ClientLevel on 26.3 reports even absent chunks as present.
        World.assumeLoaded=true;
        try{
            sim.start();var plan=sim.run.plan;while(!plan.done())plan.tick();
            check(mc.level.hasChunkAt(far)&&!mc.level.getChunkSource().hasChunk(9,1),"invalid partial-view fixture");
            check(plan.preflightUnverifiedZones()==1 && plan.materialStart()==LOW,"unseen lower zone skipped at auto start");
            check(!plan.chunksReady(ZoneId.of(far)) && plan.chunksReady(NEAR),"zone readiness ignored client cache");
            viewRadius=-1;
            var whole=new GhastProjectionPlan();while(!whole.done())whole.tick();
            check(whole.materialStart()==LOW+1,"fully observed floor failed to advance");
            viewRadius=4;whole.materialScope(null,false);
            check(whole.materialStart()==LOW,"cache eviction during indexing skipped a lower floor");
        }finally{World.assumeLoaded=false;}
    }
    private static BuildSimEngine fixture(int limit,String name)throws Exception {
        var sim=new BuildSimEngine(name,1,limit);
        sim.journal.snapshot=Files.createTempDirectory("zoning-").resolve("checkpoint.json");
        position(new Vec3(29.5,LOW+2,29.5));viewRadius=4;
        return sim;
    }
    private static BlockPos stone(int x,int y,int z){
        var pos=new BlockPos(x,y,z);blueprint.put(pos,Blocks.STONE.defaultBlockState());
        if(y==LOW)blocks.put(pos.below(),Blocks.STONE.defaultBlockState());return pos;
    }
    private static void waitFor(BuildSimEngine sim,BooleanSupplier done,String label)throws Throwable {
        while(!done.getAsBoolean() && time<sim.limit && GhastBuilder.active())sim.tick();
        check(done.getAsBoolean(),label+": "+sim.run.phase()+" "+sim.run.status+" "+sim.journal.lastFault+" "+sim.journal.events);
    }
    private static JsonObject saved(BuildSimEngine sim)throws Exception{
        return JsonParser.parseString(Files.readString(sim.journal.snapshot)).getAsJsonObject();
    }
    private static BuildZoneCheckpoint restart(BuildSimEngine sim)throws Exception {
        if(GhastBuilder.active())GhastBuilder.pause("玩家按下停止");
        var checkpoint=saved(sim);var zone=BuildZoneCheckpoint.read(checkpoint);
        check(zone!=null,"missing zoning in real checkpoint payload");
        sim.newSession();sim.run.restoreCheckpoint(checkpoint,sim.journal.snapshot.getParent(),null,false);
        check(sim.run.confirmed==zone.verified(),"a partial zone leaked into persisted confirmations");
        sim.run.beginCheckpointWork();return zone;
    }
    private static void restored(BuildSimEngine sim,BuildZoneCheckpoint before)throws Throwable {
        waitFor(sim,()->sim.run.savedZoning==null,"restoring the indexed frontier");
        check(sim.run.zoning().equals(before) && sim.run.confirmed==before.verified(),"restored frontier drifted");
    }
    private static void finish(BuildSimEngine sim,long total,long retained)throws Throwable{
        waitFor(sim,()->sim.run.phase().equals("complete"),"finish");
        check(sim.run.totalTargets==total && sim.run.confirmed+retained==total && sim.run.cells.deferred.failures()==retained
            && sim.run.plan.unverifiedZones()==0,"ledger did not close");
        check(sim.run.zoning().verified()==sim.run.confirmed && sim.run.zoning().validate(sim.run.plan,sim.run.cells.deferred,total)==0,"terminal checkpoint invalid");
        check(sim.journal.zones.stream().filter(event->event.containsKey("zone"))
            .map(event->List.of(event.get("layer"),event.get("zone"))).distinct().count()==sim.count("zone_completed"),"zone committed twice");
        check(sim.journal.zones.stream().filter(event->event.containsKey("zone")).mapToInt(event->(int)event.get("layer")).boxed().sorted().toList()
            .equals(sim.journal.zones.stream().filter(event->event.containsKey("zone")).map(event->(int)event.get("layer")).toList()),"layer barrier violated");
    }
    private static void activeWork(int limit)throws Throwable {
        var sim=fixture(limit,"zone_resume_work");sim.add(Items.STONE,128);sim.add(Items.LANTERN,16);sim.add(Items.TORCH,16);
        for(var x:List.of(29,93,94,95,96,97,98))stone(x,LOW,29);
        var lantern=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        for(var pos:List.of(FIRST_RETRY,SECOND_RETRY,new BlockPos(93,LOW,30))){
            blueprint.put(pos,lantern);stone(pos.getX(),LOW+1,pos.getZ());blocks.put(pos.above().east(),Blocks.STONE.defaultBlockState());
        }
        stone(64,LOW,31);
        blueprint.put(new BlockPos(63,LOW,31),Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING,Direction.WEST));
        blueprint.put(WATER,Blocks.WATER.defaultBlockState());blueprint.put(CHEST,Blocks.STONE.defaultBlockState());blocks.put(CHEST,Blocks.CHEST.defaultBlockState());
        sim.start();
        waitFor(sim,()->sim.run.phase().equals("zone_transit")&&FAR.equals(sim.run.activeZone)&&sim.run.verifiedBlocks==0,"transit after a hung seam");
        sim.tick();
        checkDiagnostics(sim);
        var transit=restart(sim);check(transit.pass()==ZonePass.WORK&&transit.seams().contains(NEAR)&&transit.active().equals(FAR),"wrong transit/seam snapshot");
        restored(sim,transit);

        waitFor(sim,()->sim.run.layer==LOW && FAR.equals(sim.run.activeZone) && sim.run.confirmed>sim.run.verifiedBlocks && !sim.run.cells.current.isEmpty(),"partially confirmed active zone");
        var work=restart(sim);restored(sim,work);
        waitFor(sim,()->sim.run.zonePass==ZonePass.SEAM && NEAR.equals(sim.run.activeZone),"seam resume fixture");
        var seam=restart(sim);check(seam.completed().contains(FAR)&&seam.verified()>0,"completed neighbor lost");restored(sim,seam);
        waitFor(sim,()->sim.run.zonePass==ZonePass.RETRY,"scheduled upper-layer retry");
        sim.echo(FIRST_RETRY,lantern);
        waitFor(sim,()->sim.run.zonePass==ZonePass.RETRY && NEAR.equals(sim.run.activeZone) && sim.run.zoneScanned
            && sim.run.confirmed>sim.run.verifiedBlocks && sim.run.cells.targets.getOrDefault(LOW,Map.of()).containsKey(SECOND_RETRY),"partially confirmed deferred retry");
        var retry=restart(sim);check(retry.layer()==LOW+1 && retry.pass()==ZonePass.RETRY && sim.run.cells.deferred.retryScheduled(FIRST_RETRY),
            "did not persist the provisional retry confirmation in the original cohort");restored(sim,retry);
        finish(sim,blueprint.size(),2);
        for(var cell:blueprint.entrySet())if(!Set.of(WATER,CHEST).contains(cell.getKey()))
            check(sim.serverState(cell.getKey())==cell.getValue(),"skipped cell "+cell.getKey());
        var summary=saved(sim).getAsJsonObject("retainedSummary");
        check(summary.get("不支持自动放置").getAsLong()==1 && summary.get("保护禁拆").getAsLong()==1,"classified actual simulation ledger incorrectly");
    }
    private static void checkDiagnostics(BuildSimEngine sim)throws Exception{
        BuildProjects.store=new BuildProjectData(sim.journal.snapshot.resolveSibling("projects.json"));
        BuildProjects.project=BuildProjects.store.create("分区诊断","a".repeat(24)+"/"+UUID.randomUUID(),"overworld",sim.run.plan.fingerprint(),
            new JsonObject(),"b".repeat(64),sim.run.mountId.toString());
        try{
            GhastBuilder.pause("等待分区 1,0 区块加载超时");
            String hud=String.join("\n",GhastBuilder.progress());var remote=GhastBuilder.remoteStatus();
            check(hud.contains("层 Y64")&&hud.contains("本轮第 2/2 区 (1,0)")&&hud.contains("已确认")&&hud.contains("本区待施工")&&hud.contains("远区待核对")
                &&hud.contains("不支持自动放置 1 格")&&hud.contains("保护禁拆 1 格"),"HUD lost zoning or retained categories: "+hud);
            check(remote.get("majorFailure").getAsBoolean()&&remote.get("layer").getAsInt()==LOW&&remote.get("activeZone").getAsString().equals("1,0")
                &&remote.get("zoneIndex").getAsInt()==2&&remote.get("zoneTotal").getAsInt()==2&&remote.get("unverifiedZones").getAsLong()==4
                &&remote.get("failureStep").getAsString().contains("分区转场")&&remote.get("failureReason").getAsString().contains("层 Y64 · 本轮第 2/2 区 (1,0)"),"QQ lost zone fault context: "+remote);
        }finally{BuildProjects.project=null;BuildProjects.store=null;}
    }
    private static void pendingOrder(int limit)throws Throwable {
        var sim=fixture(limit,"zone_resume_order");var near=stone(29,LOW,29);blocks.put(near,blueprint.get(near));stone(93,LOW,29);stone(94,LOW,29);
        sim.start();waitFor(sim,()->GhastBuilder.pendingOrder()&&sim.withdrawPosts>0,"an original order submitted in far zone");
        int submissions=sim.withdrawPosts,previousReads=sim.statusReads.size();String id=sim.orders.keySet().iterator().next();
        var original=restart(sim);check(original.active().equals(FAR)&&original.completed().contains(NEAR)&&original.verified()==1 && sim.run.phase().equals("back"),"original did not take priority over zoning scan");
        int scans=sim.count("projection_scanned");
        waitFor(sim,()->!sim.run.reconciling,"original receipt not settled");
        check(sim.count("projection_scanned")==scans && sim.withdrawPosts==submissions && sim.statusReads.subList(previousReads,sim.statusReads.size()).stream()
            .anyMatch(status->id.equals(status.get("requestId").getAsString())),"restarted without first checking original order");
        restored(sim,original);finish(sim,3,0);
        check(sim.withdrawPosts==submissions && sim.orders.size()==1 && sim.delivered==2,"original order reposted or its materials lost");
    }
    private static void startLayer(int limit,boolean explicit,boolean built)throws Throwable {
        var sim=fixture(limit,explicit?"zone_explicit_layer":"zone_legacy_checkpoint");sim.add(Items.STONE,128);
        var low=stone(29,LOW,29);var high=stone(93,LOW+1,29);blocks.put(high.below(),Blocks.STONE.defaultBlockState());if(built)blocks.put(high,blueprint.get(high));
        sim.start();
        var legacy=new JsonObject();legacy.addProperty("phase","paused");legacy.addProperty("layer",LOW+1);legacy.addProperty("mainLayer",LOW+1);
        sim.newSession();sim.run.startLayer=explicit?LOW+1:null;
        sim.run.restoreCheckpoint(explicit?null:legacy,sim.journal.snapshot.getParent(),null,false);sim.run.beginCheckpointWork();
        if(explicit){var beforeIndex=restart(sim);check(beforeIndex.indexPending()&&beforeIndex.startLayer()==LOW+1,"initial checkpoint did not protect the selected start layer");}
        waitFor(sim,()->sim.run.zonePass!=null,"initial zoning state");
        check(sim.run.layer==(built?LOW+1:LOW) && sim.run.plan.unverifiedZones()==(built?1:2)
            && sim.run.plan.previewDemand().getOrDefault(Items.STONE,0L)==(built?0:2),"wrong cold start layer, scope or material count");
        if(explicit){var state=restart(sim);check(state.startLayer()==LOW+1,"missing explicit start");restored(sim,state);}
        check(sim.count("explicit_start_layer")== (explicit?1:0),"wrong explicit start event count");
        finish(sim,explicit?1:2,built&&!explicit?1:0);
        check(sim.serverState(low).isAir()==built,"low gap ignored without evidence or repaired below a verified start");

        var result=saved(sim);var zoning=result.getAsJsonObject("zoning");zoning.addProperty("size",32);
        try{BuildZoneCheckpoint.read(result);throw new AssertionError("accepted invalid size");}
        catch(IllegalStateException invalid){check(invalid.getMessage().contains("分区续建存档"),invalid.toString());}
        zoning.addProperty("size",64);zoning.addProperty("verifiedBlocks",0);
        try{BuildZoneCheckpoint.read(result).validate(sim.run.plan,sim.run.cells.deferred,sim.run.totalTargets);throw new AssertionError("accepted corrupt verified count");}
        catch(IllegalStateException invalid){check(invalid.getMessage().contains("账本"),invalid.toString());}
    }
    private static void migrateLegacy(int limit)throws Throwable {
        var sim=fixture(limit,"zone_migrate_verified_legacy");sim.add(Items.STONE,128);
        var built=stone(29,LOW,29);blocks.put(built,blueprint.get(built));
        var retained=stone(30,LOW,29);
        stone(29,LOW+1,29);var far=stone(93,LOW+1,29);blocks.put(far.below(),Blocks.STONE.defaultBlockState());
        var retainedLedger=new GhastDeferredWork();retainedLedger.defer(retained,blueprint.get(retained).toString(),"人工遗留",true);retainedLedger.completed(LOW);
        BuildProjects.legacyResume=plan->{
            check(BuildZoneCheckpoint.migrateLegacy(plan,LOW+1,4,retainedLedger,NEAR)==null,"unexplained legacy lower-layer holes were treated as built");
            return BuildZoneCheckpoint.migrateLegacy(plan,LOW+1,3,retainedLedger,NEAR);
        };
        try{
            sim.start();
            waitFor(sim,()->sim.count("legacy_zone_resume")==1,"legacy zone resume");
            check(sim.run.layer==LOW+1&&sim.run.totalTargets==4&&sim.run.verifiedBlocks==1&&sim.run.remainingBlocks()==3
                &&sim.run.cells.deferred.failed(retained),"legacy frontier, confirmed count or retained positions were lost");
            var slice=sim.run.plan.materialSlice(1,null,sim.run.zoning());
            check(slice.scopedTargets()==1&&slice.startZone().contains("Y65 第 1/2 区 (0,0)"),"material slice restarted at the first layer or lost its zone number");
            var before=restart(sim);restored(sim,before);
            check(sim.count("legacy_zone_resume")==1,"a saved zoned frontier was migrated again");
            finish(sim,4,1);
            check(sim.serverState(retained).isAir(),"historical retained position was printed again");
        }finally{BuildProjects.legacyResume=null;}
    }
}
