package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

import com.google.gson.*;
import dev.cloudflight.building.BuildProjectData.ZonePolicy;
import java.nio.file.Files;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

final class SimZonePolicyTest {
    private static final int LOW=64;
    private static final String SCOPE="a".repeat(24)+"/00000000-0000-4000-8000-000000000001";

    static void run(int limit)throws Throwable {
        try{
            quota(limit,new ZonePolicy(false,4,false,17),1);
            quota(limit,new ZonePolicy(false,4,true,2),2);
            quota(limit,ZonePolicy.DEFAULT,0);
            sharedQuota(limit,false);
            sharedQuota(limit,true);
            layerQuota(limit,1);
            layerQuota(limit,2);
            layerSeamAndRetry(limit);
            materialScopes(limit);
            materialEdits(limit);
            resumeAfterEdit(limit,true);resumeAfterEdit(limit,false);
        }finally{BuildProjects.project=null;BuildProjects.store=null;}
        System.out.println("ZONE_POLICY_OK single/fixed/unlimited runs, durable pauses, cross-layer material windows and bounded conserved receipts");
    }
    private static BuildSimEngine fixture(int limit)throws Exception {
        BuildProjects.project=null;BuildProjects.store=null;
        var sim=new BuildSimEngine("zone_policy",1,limit);
        sim.journal.snapshot=Files.createTempDirectory("zone-policy-").resolve("checkpoint.json");
        position(new Vec3(29.5,LOW+2,29.5));viewRadius=4;return sim;
    }
    private static void sharedQuota(int limit,boolean layers)throws Throwable{
        var sim=fixture(limit);sim.buildStore=true;
        for(int i=0;i<4;i++)target(30+64*i,LOW+(layers?i:0),29,Blocks.STONE);
        var policy=ZonePolicy.DEFAULT.withBuild(layers,false,0).withMaterials(false,layers,4);
        start(sim,policy);
        waitFor(sim,()->!GhastBuilder.active(),"shared quota");
        check(sim.run.phase().equals("paused") && sim.run.confirmed==1 && sim.delivered==1 && sim.withdrawPosts==1,
            "shared order exceeded "+(layers?"layer":"zone")+" quota: delivered="+sim.delivered+" status="+sim.run.status);
    }
    private static void target(int blockX,int height,int blockZ,Block block){
        var pos=new BlockPos(blockX,height,blockZ);blueprint.put(pos,block.defaultBlockState());
        blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
    }
    private static void start(BuildSimEngine sim,ZonePolicy policy)throws Exception {
        sim.start();
        BuildProjects.store=new BuildProjectData(sim.journal.snapshot.resolveSibling("projects.json"));
        var project=BuildProjects.store.create("分块策略测试",SCOPE,"overworld",sim.run.plan.fingerprint(),new JsonObject(),"b".repeat(64),sim.run.mountId.toString());
        BuildProjects.store.setZonePolicy(project.id(),policy);BuildProjects.project=project;
        sim.run.resetZonePolicy();
    }
    private static JsonObject saved(BuildSimEngine sim)throws Exception {
        return JsonParser.parseString(Files.readString(sim.journal.snapshot)).getAsJsonObject();
    }
    private static void waitFor(BuildSimEngine sim,BooleanSupplier done,String label)throws Throwable {
        while(!done.getAsBoolean()&&GhastBuilder.active()&&time<sim.limit)sim.tick();
        check(done.getAsBoolean(),label+": "+sim.run.phase()+" "+sim.run.status+" "+sim.journal.lastFault+" "+sim.journal.events);
    }
    private static void restart(BuildSimEngine sim,JsonObject checkpoint)throws Exception {
        sim.newSession();
        BuildProjects.store=new BuildProjectData(sim.journal.snapshot.resolveSibling("projects.json"));
        sim.run.resetZonePolicy();
        sim.run.startLayer=BuildProjects.store.startLayer(BuildProjects.project.id());
        check(sim.run.sessionCompletedZones==0,"continued run inherited an old quota count");
        sim.run.restoreCheckpoint(checkpoint,sim.journal.snapshot.getParent(),null,false);sim.run.beginCheckpointWork();
    }
    private static void complete(BuildSimEngine sim)throws Exception {
        var zoning=BuildZoneCheckpoint.read(saved(sim));
        check(sim.run.phase().equals("complete")&&sim.run.confirmed==blueprint.size()&&sim.run.totalTargets==blueprint.size()
            &&zoning.unverified()==0&&zoning.verified()==blueprint.size()&&!GhastBuilder.pendingOrder(),"final zoning did not balance");
        check(blueprint.entrySet().stream().allMatch(entry->sim.serverState(entry.getKey())==entry.getValue()),"unexpected server state at completion");
    }
    private static void quota(int limit,ZonePolicy policy,int expectedQuota)throws Throwable {
        var sim=fixture(limit);
        for(int blockX:List.of(29,93,157))target(blockX,LOW,29,Blocks.STONE);
        sim.add(Items.STONE,3);start(sim,policy);
        check(sim.run.zoneRunQuota==expectedQuota,"wrong effective quota");
        int pauses=0,processed=0;
        while(true){
            waitFor(sim,()->!GhastBuilder.active(),"quota round "+pauses);
            if(sim.run.phase().equals("complete"))break;
            pauses++;
            var checkpoint=saved(sim);var zoning=BuildZoneCheckpoint.read(checkpoint);processed+=expectedQuota;
            var remote=GhastBuilder.remoteStatus();
            check(expectedQuota>0&&checkpoint.get("phase").getAsString().equals("paused")&&sim.run.phase().equals("paused")
                &&zoning.completed().size()==processed&&zoning.verified()==processed&&zoning.active()==null&&sim.count("zone_completed")==processed
                &&sim.run.sessionCompletedZones==expectedQuota&&sim.run.mount().getDeltaMovement().lengthSqr()<=.001225
                &&!remote.get("majorFailure").getAsBoolean()&&!GhastBuilder.pendingOrder()&&!checkpoint.has("unresolvedOrder"),
                "not a durable, settled, planned pause: "+checkpoint+" "+remote);
            check(GhastBuilder.progress().contains("本轮 "+expectedQuota+"/"+expectedQuota+" 区"),"quota HUD omitted round progress");
            restart(sim,checkpoint);
        }
        check(pauses==(expectedQuota==0?0:2/expectedQuota)&&sim.count("zone_completed")==3,"missed a pause or counted a resumed zone twice");
        complete(sim);
    }
    private static void layerSeamAndRetry(int limit)throws Throwable {
        var sim=fixture(limit);
        var torch=new BlockPos(63,LOW,29);var lantern=new BlockPos(29,LOW,29);
        target(64,LOW,29,Blocks.STONE);
        blueprint.put(torch,Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING,net.minecraft.core.Direction.WEST));
        blueprint.put(lantern,Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HANGING,true));
        blueprint.put(lantern.above(),Blocks.STONE.defaultBlockState());
        target(96,LOW+2,29,Blocks.BRICKS);
        start(sim,ZonePolicy.DEFAULT.withBuild(true,false,0).withMaterials(false,true,1));
        waitFor(sim,()->!GhastBuilder.active(),"seam pause");
        check(sim.run.phase().equals("paused") && sim.serverState(torch).is(Blocks.WALL_TORCH)
            && sim.serverState(lantern).isAir(),"layer paused before seam or skipped the deferred support");
        restart(sim,saved(sim));
        waitFor(sim,()->!GhastBuilder.active(),"retry pause");
        check(sim.run.phase().equals("paused") && sim.serverState(lantern).is(Blocks.LANTERN)
            && sim.count("deferred_retry_zone_completed")==1 && BuildZoneCheckpoint.read(saved(sim)).layer()==LOW+2,
            "layer quota interrupted or double-counted a deferred retry");
        restart(sim,saved(sim));waitFor(sim,()->!GhastBuilder.active(),"finish after retry");complete(sim);
    }
    private static void layerQuota(int limit,int quota)throws Throwable {
        var sim=fixture(limit);
        target(29,LOW,29,Blocks.STONE);target(30,LOW,29,Blocks.STONE);
        blocks.put(new BlockPos(30,LOW,29),Blocks.STONE.defaultBlockState());
        target(93,LOW,29,Blocks.COBBLESTONE);
        target(96,LOW+1,29,Blocks.BRICKS);
        target(95,LOW+3,29,Blocks.POLISHED_ANDESITE);
        var policy=ZonePolicy.DEFAULT.withBuild(true,quota!=1,quota).withMaterials(false,true,1);
        start(sim,policy);
        waitFor(sim,()->sim.run.zonePass!=null,"layer index");
        var first=sim.run.plan.materialSlice(1,null,null,true);
        check(first.demand().equals(Map.of(Items.STONE,1L,Items.COBBLESTONE,1L)) && first.selectedZones()==2,
            "first layer did not include both zones or charged for an existing block: "+first);
        check(sim.run.stock.allDemand().equals(first.demand()),"preflight expanded the layer range");
        waitFor(sim,()->!GhastBuilder.active(),"layer pause");
        var checkpoint=saved(sim);var zoning=BuildZoneCheckpoint.read(checkpoint);
        check(sim.run.phase().equals("paused")&&sim.run.sessionCompletedLayers==quota && zoning.layer()==LOW+quota
            && zoning.active()==null && zoning.completed().isEmpty() && zoning.verified()==2+quota && !GhastBuilder.pendingOrder()
            && sim.count("zone_completed")==quota+1 && !GhastBuilder.remoteStatus().get("majorFailure").getAsBoolean()
            && sim.run.mount().getDeltaMovement().lengthSqr()<=.001225 && GhastBuilder.progress().contains("本轮 "+quota+"/"+quota+" 层"),
            "not a settled layer checkpoint: "+checkpoint);
        check(sim.delivered==quota+1 && sim.debited==sim.delivered,"one-floor supply fetched a later layer");
        var next=sim.run.plan.materialSlice(1,null,zoning,true);
        check(next.demand().equals(Map.of(quota==1?Items.BRICKS:Items.POLISHED_ANDESITE,1L)),"empty layer or completed floor charged: "+next);
        var both=sim.run.plan.materialSlice(2,null,zoning,true);
        check(both.demand().size()==3-quota && both.summary().contains("Y67"),"layer lookahead did not skip empty height");
        restart(sim,checkpoint);
        check(sim.run.zonePolicy.equals(policy) && sim.run.sessionCompletedLayers==0,"layer settings did not survive restart");
        waitFor(sim,()->!GhastBuilder.active(),"resume layer");
        if(quota==1){
            check(sim.run.phase().equals("paused")&&sim.run.sessionCompletedLayers==1,"second single layer did not pause");
            restart(sim,saved(sim));waitFor(sim,()->!GhastBuilder.active(),"last layer");
        }
        complete(sim);
        check(sim.delivered==4&&sim.debited==4,"layer resume duplicated supply");
    }
    private static void resumeAfterEdit(int limit,boolean omit)throws Throwable {
        var sim=fixture(limit);
        var near=new BuildZoneGrid.ZoneId(0,0);var far=new BuildZoneGrid.ZoneId(1,0);
        target(30,LOW,29,Blocks.STONE);
        target(92,LOW,29,Blocks.DIAMOND_ORE);
        target(95,LOW,29,Blocks.DIAMOND_ORE);
        target(30,LOW+1,29,Blocks.COBBLESTONE);
        target(91,LOW+1,29,Blocks.STONE);
        target(94,LOW+1,29,Blocks.DIAMOND_ORE);
        target(155,LOW+1,29,Blocks.DIAMOND_ORE);
        target(92,LOW+2,29,Blocks.OAK_PLANKS);
        blocks.put(new BlockPos(30,LOW+1,29),Blocks.COBBLESTONE.defaultBlockState());
        blocks.put(new BlockPos(92,LOW,29),Blocks.DIAMOND_ORE.defaultBlockState());
        start(sim,ZonePolicy.DEFAULT);
        var plan=sim.run.plan;while(!plan.done())plan.tick();
        var id=BuildProjects.project.id();
        BuildProjects.store.startLayer(id,LOW);
        var ledger=new GhastDeferredWork();ledger.completed(LOW);
        ledger.defer(new BlockPos(95,LOW,29),"diamond","failed",true);
        var saved=new BuildZoneCheckpoint(LOW+1,GhastProjectionPlan.ZonePass.WORK,far,Set.of(near),Set.of(),
            BuildZoneGrid.orderForLayer(near,plan.zonesAt(LOW+1)),Set.of(),3,plan.unverifiedFrom(LOW+1,Set.of(near)),LOW,false);
        saved.validate(plan,ledger,plan.targetsFrom(LOW));
        var checkpoint=new JsonObject();checkpoint.addProperty("projectId",id);checkpoint.addProperty("projection",plan.fingerprint());
        checkpoint.addProperty("layer",saved.layer());checkpoint.add("zoning",new Gson().toJsonTree(saved.fields()));
        checkpoint.add("deferredWork",ledger.snapshot());
        var rules=omit?BuildMaterialRules.change(new JsonObject(),"minecraft:diamond_ore",BuildMaterialRules.OMIT)
            :BuildMaterialRules.change(new JsonObject(),"minecraft:oak_planks","minecraft:birch_planks");
        BuildProjects.store.materialRules(id,rules);BuildProjects.project=BuildProjects.store.get(id);
        var pending=checkpoint.deepCopy();pending.addProperty("unresolvedOrder",true);
        try{new GhastBuilder().restoreCheckpoint(pending,sim.journal.snapshot.getParent(),null,false);throw new AssertionError("changed pending order accepted");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("原单"),"wrong pending order error");}
        restart(sim,checkpoint);
        GhastBuilder.checkpoint();
        var during=saved(sim);
        check(!BuildProjects.project.sameMaterials(during) && BuildZoneCheckpoint.read(during).equals(saved),
            "pause during reindex saved old progress with new material rules");
        restart(sim,during);
        waitFor(sim,()->sim.run.zonePass!=null,"material edit restore");
        var next=sim.run.zoning();
        check(next.layer()==LOW+1 && far.equals(next.active()) && next.completed().equals(Set.of(near)),
            "material edit lost layer, active zone or completed work: "+next);
        check(next.verified()==(omit?2:3) && sim.run.cells.deferred.size()==(omit?0:1),"omitted target still credited or deferred");
        check(next.order().size()==(omit?2:3) && next.unverified()==(omit?2:3),"zone accounting after edit "+next);
        next.validate(sim.run.plan,sim.run.cells.deferred,sim.run.totalTargets);
        var demand=sim.run.plan.previewDemand();
        check(demand.getOrDefault(Items.STONE,0L)==1 && !demand.containsKey(Items.COBBLESTONE)
            && demand.getOrDefault(Items.DIAMOND_ORE,0L)==(omit?0:2)
            && demand.getOrDefault(omit?Items.OAK_PLANKS:Items.BIRCH_PLANKS,0L)==1,"completed work in material bill "+demand);
        GhastBuilder.checkpoint();
        var updated=saved(sim);
        check(BuildProjects.project.sameMaterials(updated),"new checkpoint lost material rules");
        restart(sim,updated);waitFor(sim,()->sim.run.zonePass!=null,"second material resume");
        check(sim.run.zoning().equals(next) && sim.run.plan.previewDemand().equals(demand),"second resume lost progress");
        if(omit){
            BuildProjects.store.materialRules(id,new JsonObject());BuildProjects.project=BuildProjects.store.get(id);
            restart(sim,updated);waitFor(sim,()->sim.run.zonePass!=null,"reintroducing omitted targets");
            check(sim.run.layer==LOW && sim.run.zoning().completed().equals(Set.of(near))
                && !sim.run.zoning().completed().contains(far),"restored targets silently skipped");
        }
        GhastBuilder.pause("测试结束");
    }
    private static void materialEdits(int limit)throws Throwable {
        var rules=BuildMaterialRules.change(new JsonObject(),"minecraft:diamond_ore",BuildMaterialRules.OMIT);
        rules=BuildMaterialRules.change(rules,"minecraft:stone","minecraft:cobblestone");
        var merged=BuildMaterialRules.change(rules,"minecraft:cobblestone","minecraft:bricks");
        check(new BuildMaterialRules(merged).apply(Blocks.STONE.defaultBlockState()).is(Blocks.BRICKS),"merged row failed to remap original");
        var stair=Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,net.minecraft.core.Direction.EAST);
        var stairs=new BuildMaterialRules(BuildMaterialRules.change(new JsonObject(),"minecraft:oak_stairs","minecraft:spruce_stairs"));
        check(stairs.apply(stair)==Blocks.SPRUCE_STAIRS.withPropertiesOf(stair),"stair state lost");
        try{BuildMaterialRules.change(rules,"minecraft:oak_door","minecraft:dirt");throw new AssertionError("incompatible door accepted");}
        catch(IllegalArgumentException expected){}
        for(boolean zoned:List.of(false,true)){
            var sim=fixture(limit);
            target(29,LOW,29,Blocks.DIAMOND_ORE);target(30,LOW,29,Blocks.STONE);target(zoned?93:31,LOW,29,Blocks.COBBLESTONE);
            var ignored=new BlockPos(29,LOW,29);blocks.put(ignored,Blocks.GOLD_BLOCK.defaultBlockState());
            sim.add(Items.COBBLESTONE,2);start(sim,ZonePolicy.DEFAULT);
            var id=BuildProjects.project.id();
            BuildProjects.store.materialRules(id,rules);
            BuildProjects.store=new BuildProjectData(sim.journal.snapshot.resolveSibling("projects.json"));
            BuildProjects.project=BuildProjects.store.get(id);
            var plan=sim.run.plan=new GhastProjectionPlan(BuildProjects.project);
            while(!plan.done())plan.tick();
            check(plan.zoned()==zoned&&plan.previewDemand().equals(Map.of(Items.COBBLESTONE,2L)),"wrong adjusted bill "+plan.previewDemand());
            if(zoned)check(plan.materialSlice(2,null,null).demand().equals(plan.previewDemand()),"zone bill differs");
            waitFor(sim,()->!GhastBuilder.active(),"material adjustment");
            check(sim.run.phase().equals("complete")&&sim.run.confirmed==2&&sim.serverState(ignored).is(Blocks.GOLD_BLOCK)
                &&sim.serverState(ignored.east()).is(Blocks.COBBLESTONE),"adjusted placement failed "+sim.run.status);
            check(BuildProjects.project.sameMaterials(saved(sim)),"missing rules in checkpoint");
            BuildProjects.store.materialRules(id,new JsonObject());
            check(!BuildProjects.store.get(id).sameMaterials(saved(sim)),"old receipt reused after restoring materials");
        }
    }
    private static void materialScopes(int limit)throws Throwable {
        var sim=fixture(limit);
        for(int blockZ=20;blockZ<36;blockZ++)for(int blockX=20;blockX<40;blockX++)target(blockX,LOW,blockZ,Blocks.STONE);
        for(int blockX=89;blockX<97;blockX++)target(blockX,LOW,29,Blocks.COBBLESTONE);
        for(int blockX=90;blockX<94;blockX++)target(blockX,LOW+1,32,Blocks.BRICKS);
        for(int blockX=90;blockX<95;blockX++)target(blockX,LOW+3,32,Blocks.POLISHED_ANDESITE);
        sim.add(Items.BEDROCK,27*64);
        var windows=new ArrayList<Map<String,?>>();
        sim.journal.observe=(type,data)->{if(type.equals("zone_supply_window"))windows.add(Map.copyOf(data));};
        var policy=new ZonePolicy(true,2,true,1);
        start(sim,policy);
        waitFor(sim,()->sim.run.zonePass!=null,"projection index");
        var plan=sim.run.plan;
        var before=plan.materialSlice(2,null,null);
        check(before.demand().equals(Map.of(Items.STONE,320L,Items.COBBLESTONE,8L))&&before.scopedTargets()==328
            &&before.selectedZones()==2&&before.totalPendingZones()==4&&before.summary().contains("Y64(2区)"),"wrong first window: "+before);
        var fromUpper=plan.materialSlice(2,LOW+1,null);
        check(fromUpper.demand().equals(Map.of(Items.BRICKS,4L,Items.POLISHED_ANDESITE,5L))&&fromUpper.summary().contains("Y67(1区)"),"explicit start or empty layer handling is wrong");
        waitFor(sim,()->!GhastBuilder.active(),"first material window round");
        var checkpoint=saved(sim);var after=plan.materialSlice(2,null,BuildZoneCheckpoint.read(checkpoint));
        var partial=plan.materialSlice(1,null,BuildZoneCheckpoint.read(checkpoint),true);
        check(partial.demand().equals(Map.of(Items.COBBLESTONE,8L))&&partial.selectedZones()==1,"mid-layer resume included other floors or finished zones");
        check(after.demand().equals(Map.of(Items.COBBLESTONE,8L,Items.BRICKS,4L))&&after.scopedTargets()==12
            &&after.selectedZones()==2&&after.totalPendingZones()==3&&after.summary().contains("Y64(1区)、Y65(1区)"),"checkpoint did not slide across layers: "+after);
        check(windows.size()==1&&((List<?>)windows.getFirst().get("nextZones")).size()==1
            &&windows.getFirst().get("window").equals(Map.of("minecraft:stone",320L,"minecraft:cobblestone",8L))
            &&sim.delivered==328&&!GhastBuilder.pendingOrder(),"initial lookahead exceeded the scope, truncated or overfilled the receipt: "+windows);
        BuildProjects.store.setZonePolicy(BuildProjects.project.id(),new ZonePolicy(true,2,true,0));
        restart(sim,checkpoint);
        waitFor(sim,()->!GhastBuilder.active(),"finish scoped supply");
        complete(sim);
        check(windows.size()==2&&((List<?>)windows.getLast().get("nextZones")).size()==1
            &&windows.getLast().get("window").equals(Map.of("minecraft:bricks",4L,"minecraft:polished_andesite",5L))
            &&sim.delivered==sim.debited&&sim.delivered==blueprint.size()&&sim.withdrawPosts==2,"cross-layer lookahead or material conservation failed: "+windows);
        check(new ZonePolicy(true,1,true,0).supplyLookahead()==0 && new ZonePolicy(true,256,true,0).supplyLookahead()==8,"lookahead bounds are not enforced");

        var small=fixture(limit);target(29,LOW,29,Blocks.STONE);small.start();
        while(!small.run.plan.done())small.run.plan.tick();
        var fallback=small.run.plan.materialSlice(2,null,null);
        check(!small.run.plan.zoned()&&fallback.demand().equals(Map.of(Items.STONE,1L))&&fallback.scopedTargets()==1&&fallback.selectedZones()==0,
            "small projection did not fall back to whole demand: "+fallback);
    }
}
