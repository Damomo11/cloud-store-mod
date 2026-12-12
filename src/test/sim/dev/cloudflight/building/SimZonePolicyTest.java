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
            materialScopes(limit);
            materialEdits(limit);
        }finally{BuildProjects.project=null;BuildProjects.store=null;}
        System.out.println("ZONE_POLICY_OK single/fixed/unlimited runs, durable pauses, cross-layer material windows and bounded conserved receipts");
    }
    private static BuildSimEngine fixture(int limit)throws Exception {
        BuildProjects.project=null;BuildProjects.store=null;
        var sim=new BuildSimEngine("zone_policy",1,limit);
        sim.journal.snapshot=Files.createTempDirectory("zone-policy-").resolve("checkpoint.json");
        position(new Vec3(29.5,LOW+2,29.5));viewRadius=4;return sim;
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
