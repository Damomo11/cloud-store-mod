package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class BuildCloudArchiveTest {
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static JsonObject ack(BuildCloudArchive.Batch batch){var reply=new JsonObject();reply.addProperty("sourceId",batch.source());reply.addProperty("acknowledgedThrough",batch.through());return reply;}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("build-cloud-test");String scope="a".repeat(24)+"/"+UUID.randomUUID();var data=new BuildProjectData(root.resolve("projects.json"));var project=data.create("宝塔",scope,"minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");
        var journal=new GhastBuildJournal(root.resolve("build-runs").resolve(scope).resolve("projects").resolve(project.id()));
        journal.event("started",Map.of("clientVersion","0.10.26","inventory",List.of("private"),"position",List.of(100,200,300),"token","secret"));
        journal.event("blocks_confirmed",Map.of("positions",List.of("0,1,2","0,1,3"),"placed",1,"items",Map.of("minecraft:stone",1)));journal.flush();
        data.update(project.id(),"print","施工",2,10,1,false,"",journal.directory().toString());project=data.get(project.id());
        var archive=new BuildCloudArchive(root);archive.track(project,false);archive.save();var batch=archive.next(scope,"Builder");
        String body=batch.body().toString();check(!body.contains("secret")&&!body.contains("position")&&!body.contains("inventory")&&!body.contains(root.toString()),"sensitive raw fields escaped allowlist");
        check(HubCloudApi.array(batch.body(),"events").size()==2,"missing committed records");check(archive.next("c".repeat(24)+"/"+UUID.randomUUID(),"Other")==null,"cross-player journal uploaded");
        var bad=ack(batch);bad.addProperty("sourceId",UUID.randomUUID().toString());try{archive.acknowledge(batch,bad);throw new AssertionError("wrong acknowledgement accepted");}catch(java.io.IOException expected){}
        check(archive.next(scope,"Builder").through()==2,"network failure changed cursor");archive.acknowledge(batch,ack(batch));
        archive=new BuildCloudArchive(root);check(archive.next(scope,"Builder")==null,"restart reuploaded acknowledged history");
        var check=archive.checkpoints(scope).getFirst();var restored=new JsonObject();var cursors=new JsonObject();for(var source:check.getAsJsonArray("sources"))cursors.addProperty(source.getAsString(),0);restored.add("sources",cursors);restored.add("projects",new JsonArray());archive.reconcile(check,restored);batch=archive.next(scope,"Builder");check(batch.through()==2,"restored cloud backup did not trigger replay");archive.acknowledge(batch,ack(batch));
        journal.event("place_packet",Map.of("target","private coordinates"));journal.flush();batch=archive.next(scope,"Builder");check(batch.through()==3&&HubCloudApi.array(batch.body(),"events").size()==1,"incremental resume failed");archive.acknowledge(batch,ack(batch));
        Path projectEvents=root.resolve("build-runs").resolve(scope).resolve("projects").resolve(project.id()).resolve("project-events.jsonl");Files.writeString(projectEvents,"{\"at\":\"2026-12-03T16:01:00Z\",\"type\":\"material_craft_recovery_required\",\"message\":\"private diagnostic\",\"data\":{\"item\":\"minecraft:stone\",\"amount\":32}}\n");
        batch=archive.next(scope,"Builder");check(batch.through()==1&&batch.body().toString().contains("material_craft_recovery_required")&&!batch.body().toString().contains("private diagnostic"),"pre-build project lifecycle was not safely imported");archive.acknowledge(batch,ack(batch));
        Files.writeString(projectEvents,"{\"at\":\"2026-12-03T16:02:00Z\",\"type\":\"material_craft_intent\",\"data\":{\"intent\":{\"itemId\":\"minecraft:stone\",\"amount\":32,\"owner\":\"private warehouse\"}}}\n",StandardOpenOption.APPEND);batch=archive.next(scope,"Builder");archive.acknowledge(batch,ack(batch));batch=archive.next(scope,"Builder");check(HubCloudApi.array(batch.body(),"events").get(0).getAsJsonObject().getAsJsonObject("detail").get("amount").getAsLong()==32&&!batch.body().toString().contains("private warehouse"),"material query order facts lost or exposed raw intent");archive.acknowledge(batch,ack(batch));
        archive.track(project,true);archive.save();archive=new BuildCloudArchive(root);batch=archive.next(scope,"Builder");check(batch.body().getAsJsonObject("project").get("archived").getAsBoolean(),"deleted project history lost");check(HubCloudApi.array(batch.body(),"events").isEmpty(),"metadata update duplicated contribution");
        var clock=new BuildUsageClock();var now=Instant.parse("2026-12-03T15:59:59Z");check(clock.update("print",true,now,0).isEmpty(),"clock starts with phantom time");
        var intervals=clock.update("supply",true,now.plusSeconds(2),2_000_000_000L);check((Long)intervals.getFirst().get("activeMillis")==2000L&&intervals.getFirst().get("phase").equals("print"),"phase boundary lost");
        intervals=clock.update("supply",false,now.plusSeconds(3),3_000_000_000L);check((Long)intervals.getFirst().get("activeMillis")==1000L,"pause did not flush observed work");
        check(clock.update("print",true,now.plusSeconds(300),300_000_000_000L).isEmpty(),"pause counted as work");intervals=clock.update("print",true,now.plusSeconds(360),360_000_000_000L);check((Long)intervals.getFirst().get("activeMillis")==0L&&(Long)intervals.getFirst().get("unobservedMillis")==60000L,"long offline gap counted as work");
        check(clock.activeMillis()==3000,"HUD cumulative time reset at a phase flush or included paused/offline time");
        clock.update("print",false,now.plusSeconds(362),362_000_000_000L);
        check(clock.activeMillis()==5000,"resumed work did not add to cumulative run time");
        var resumedClock=new BuildUsageClock();resumedClock.restore(clock.activeMillis());
        resumedClock.update("scan",true,now.plusSeconds(900),900_000_000_000L);resumedClock.update("supply",true,now.plusSeconds(905),905_000_000_000L);
        check(resumedClock.activeMillis()==10000,"restored checkpoint lost cumulative time or included time with the client closed");
        try{resumedClock.restore(0);throw new AssertionError("running clock reset accepted");}catch(IllegalStateException expected){}
        var fact=new JsonObject();fact.addProperty("sequence",1);fact.addProperty("at",now.toString());fact.addProperty("type","state_transition");fact.addProperty("phase","supply");fact.addProperty("fromState","back");fact.addProperty("transitionSequence",7);fact.addProperty("stateElapsedMs",1234);fact.addProperty("reason","private coordinates and chat");
        var sanitized=BuildCloudEvents.event(fact);check(sanitized.getAsJsonObject("detail").get("elapsedMs").getAsLong()==1234&&sanitized.getAsJsonObject("detail").get("step").getAsString().equals("back")&&!sanitized.toString().contains("private"),"state transition facts lost timing or exposed raw diagnostics");
        System.out.println("Passed durable cloud cursors, retries, identity isolation, sanitization, archive preservation and monotonic phase/pause/gap accounting");
    }
}
