package dev.cloudflight;

import dev.cloudflight.building.GhastBuildJournal;
import java.nio.file.*;
import com.google.gson.*;
import dev.cloudflight.building.JournalEvents;
import java.util.*;
import java.util.concurrent.*;

public final class GhastBuildJournalTest {
    private static void archivedPickup(Path root)throws Exception{
        var data=new dev.cloudflight.building.BuildProjectData(root.resolve("projects.json"));
        String scope="b".repeat(24)+"/"+UUID.randomUUID(),mount=UUID.randomUUID().toString();
        var p=data.create("已收后清空背包",scope,"overworld","fixture",new com.google.gson.JsonObject(),"a".repeat(64),mount);
        var directory=root.resolve("build-runs").resolve(scope).resolve("projects").resolve(p.id());
        long started=System.currentTimeMillis()-60000;
        var original=new com.google.gson.Gson().toJsonTree(Map.of("requestId",UUID.randomUUID().toString(),"started",started,"owner","fixture",
            "expected",Map.of("stone",4,"red",2),"order",Map.of("stone|key",4,"red|key",2),"baseline",Map.of("stone",1),
            "receiptBaseline",Map.of("stone",3),"trackedRequest",false,"looseOnly",true,"submitted",true)).getAsJsonObject();
        var method=GhastBuildJournal.class.getDeclaredMethod("previousFullPickup",p.getClass(),Path.class,com.google.gson.JsonObject.class);method.setAccessible(true);
        int[][] stock={{7,0},{0,2},{5,2},{7,2},{7,2},{0,0}};
        for(int i=0;i<stock.length;i++){
            var j=new GhastBuildJournal(directory);long t=started+2000L*(i+1);
            j.checkpoint(Map.of("phase","paused","projectId",p.id(),"projection",p.fingerprint(),"mount",mount,"unresolvedOrder",true,
                "machine",Map.of("enteredAt",java.time.Instant.ofEpochMilli(t).toString()),"supply",original),
                List.of(Map.of("slot",0,"id","stone","count",stock[i][0],"components","{}"),Map.of("slot",1,"id","red","count",stock[i][1],"components","{}"),
                    Map.of("slot",-1,"id","stone","count",64,"components","{}"),Map.of("slot",2,"id","red","count",64,"components","{custom}")));
            j.close();data.update(p.id(),"paused","waiting",0,1,144,true,mount,j.directory().toString());
            long found=(long)method.invoke(null,data.get(p.id()),directory,original);
            if((i>=4)!=(found>0))throw new AssertionError("archived pickup proof at sample "+i+" was "+found);
        }
        var wrong=original.deepCopy();wrong.addProperty("requestId",UUID.randomUUID().toString());
        if((long)method.invoke(null,data.get(p.id()),directory,wrong)!=0)throw new AssertionError("foreign original reused a pickup");
        System.out.println("ARCHIVED_PICKUP_OK consistent full snapshots, receipt baseline, empty later bag and original identity");
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("tsl-journal-test");
        dev.cloudflight.building.BuildDebugLogTest.run(root);
        archivedPickup(root);
        var journal=new GhastBuildJournal(root);
        var workers=Executors.newFixedThreadPool(4);
        for(int i=0;i<160;i++) {
            int number=i;
            workers.submit(()->journal.event("test",Map.of("value",number)));
        }
        workers.shutdown();
        if(!workers.awaitTermination(10,TimeUnit.SECONDS))throw new AssertionError("producer timeout");
        journal.checkpoint(Map.of("phase","receive","pending",true),List.of(Map.of("slot",8,"count",64)));
        journal.checkpoint(Map.of("phase","print","pending",false),List.of(Map.of("slot",9,"count",32)));
        journal.checkpoint(Map.of("phase","disconnected","pending",false),null);
        journal.flush();
        if(!journal.failure().isEmpty())throw new AssertionError(journal.failure());
        var dir=journal.directory();
        var values=new HashSet<Integer>();long[] count={0};
        JournalEvents.read(dir,0,event->{
            var row=JsonParser.parseString(event.data()).getAsJsonObject();
            if(event.sequence()!=++count[0]||row.get("sequence").getAsLong()!=event.sequence()
                ||!event.at().equals(row.get("at").getAsString())||!values.add(row.get("value").getAsInt()))
                throw new AssertionError("event lost, duplicated or out of order");
            return true;
        });
        if(count[0]!=160||values.size()!=160)throw new AssertionError("missing concurrent events");
        for(int after:new int[]{0,1,127,128,129,159,160}){
            var found=new ArrayList<Long>();
            JournalEvents.read(dir,after,e->{found.add(e.sequence());return found.size()<4;});
            if(!found.equals(java.util.stream.LongStream.rangeClosed(after+1,Math.min(160,after+4)).boxed().toList()))
                throw new AssertionError("wrong cursor "+after);
        }
        var saved=JsonParser.parseString(Files.readString(dir.resolve("checkpoint.json"))).getAsJsonObject();
        var inventory=saved.getAsJsonArray("_inventory");
        if(inventory.size()!=1||inventory.get(0).getAsJsonObject().get("slot").getAsInt()!=9
             ||inventory.get(0).getAsJsonObject().get("count").getAsInt()!=32||!"disconnected".equals(saved.get("phase").getAsString()))
            throw new AssertionError("disconnection erased the last committed inventory or checkpoint");
        if(!Files.readString(dir.resolve("checkpoint.previous.json")).contains("print")
            ||!Files.readString(root.resolve("latest-job")).equals(dir.getFileName().toString()))throw new AssertionError("recovery pointer stale");
        if(Files.exists(dir.resolve("index.sqlite"))||Files.exists(dir.resolve("events.jsonl"))||Files.exists(dir.resolve("inventory.json")))
            throw new AssertionError("duplicate journal created");
        journal.event("after_flush",Map.of("data","中文".repeat(60000)));journal.close();
        var runs=dev.cloudflight.building.BuildProjectHistory.export(root.resolve("full.zip"),new JsonObject(),List.of(dir),root.resolve("missing"));
        try(var zip=new java.util.zip.ZipFile(runs.toFile())){
            String prefix="runs/1-"+dir.getFileName()+"/";
            if(!new String(zip.getInputStream(zip.getEntry(prefix+"inventory.json")).readAllBytes()).contains("32")
                ||new String(zip.getInputStream(zip.getEntry(prefix+"checkpoint.json")).readAllBytes()).contains("_inventory")
                ||new String(zip.getInputStream(zip.getEntry(prefix+"events.jsonl")).readAllBytes()).lines().count()!=161)
                throw new AssertionError("portable log export omitted or duplicated records");
        }
        // Unpublished data and a torn final index entry are never committed.
        Files.write(dir.resolve("events.idx"),new byte[39],StandardOpenOption.APPEND);
        Files.write(dir.resolve("events.tsl"),new byte[37],StandardOpenOption.APPEND);
        count[0]=0;JournalEvents.read(dir,0,e->{count[0]++;return true;});
        if(count[0]!=161)throw new AssertionError("tail recovery changed published rows");
        for(String name:List.of("events.tsl","events.idx")){
            var file=dir.resolve(name);var bytes=Files.readAllBytes(file);
            bytes[20]^=1;Files.write(file,bytes);
            try{JournalEvents.read(dir,0,e->{throw new AssertionError("unverified row exposed");});throw new AssertionError("data corruption was ignored");}
            catch(java.io.IOException expected){}finally{bytes[20]^=1;Files.write(file,bytes);}
        }
        System.out.println("Passed concurrent journal, acknowledged cursors, atomic snapshots, portable exports and damaged block checks");
    }
}
