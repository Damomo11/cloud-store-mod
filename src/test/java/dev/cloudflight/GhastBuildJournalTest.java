package dev.cloudflight;

import dev.cloudflight.building.GhastBuildJournal;
import java.nio.file.*;
import java.sql.*;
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
        var events=Files.readAllLines(journal.directory().resolve("events.jsonl"));
        if(events.size()!=160)throw new AssertionError("missing JSON events");
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+journal.directory().resolve("index.sqlite"));
            var statement=db.createStatement()) {
            try(var rows=statement.executeQuery("SELECT count(*),min(sequence),max(sequence) FROM events")) {
                rows.next();
                if(rows.getInt(1)!=160 || rows.getInt(2)!=1 || rows.getInt(3)!=160)throw new AssertionError("event index differs");
            }
            try(var rows=statement.executeQuery("SELECT slot,data FROM inventory")) {
                if(!rows.next() || rows.getInt(1)!=9 || !rows.getString(2).contains("32") || rows.next())
                    throw new AssertionError("inventory snapshot was not replaced atomically");
            }
            try(var rows=statement.executeQuery("SELECT data FROM checkpoint")) {
                if(!rows.next() || !rows.getString(1).contains("disconnected"))throw new AssertionError("checkpoint stale");
            }
        }
        if(!Files.readString(root.resolve("latest-job")).equals(journal.directory().getFileName().toString()))
            throw new AssertionError("recovery pointer stale");
        if(!Files.readString(journal.directory().resolve("inventory.json")).contains("32"))
            throw new AssertionError("disconnection erased last inventory snapshot");
        System.out.println("Passed concurrent event durability, SQLite parity, inventory preservation on disconnect and recovery pointer checks");
    }
}
