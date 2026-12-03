package dev.cloudflight;

import dev.cloudflight.building.GhastBuildJournal;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public final class GhastBuildJournalTest {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("tsl-journal-test");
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
