package dev.cloudflight.building;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.BufferedWriter;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Ordered event stream and SQLite index. All disk I/O runs on the dedicated writer. */
public final class GhastBuildJournal {
    private final Gson gson=new GsonBuilder().disableHtmlEscaping().create();
    private final ExecutorService writer=Executors.newSingleThreadExecutor(r -> { var t=new Thread(r,"tsl-build-journal");t.setDaemon(true);return t; });
    private final Path directory;
    private BufferedWriter stream;
    private Connection database;
    private long sequence;
    private volatile String failure="";

    public GhastBuildJournal(Path base) throws Exception {
        directory=base.resolve(Instant.now().toString().replace(':','-')+"-"+UUID.randomUUID().toString().substring(0,8));
        Files.createDirectories(directory);
        writer.submit(() -> {
            try {
                stream=Files.newBufferedWriter(directory.resolve("events.jsonl"),StandardOpenOption.CREATE_NEW);
                Class.forName("org.sqlite.JDBC");
                database=DriverManager.getConnection("jdbc:sqlite:"+directory.resolve("index.sqlite"));
                try(var s=database.createStatement()) {
                    s.execute("PRAGMA journal_mode=WAL");
                    s.execute("CREATE TABLE events(sequence INTEGER PRIMARY KEY, at TEXT NOT NULL, type TEXT NOT NULL, data TEXT NOT NULL)");
                    s.execute("CREATE TABLE inventory(slot INTEGER PRIMARY KEY, data TEXT NOT NULL)");
                    s.execute("CREATE TABLE checkpoint(id INTEGER PRIMARY KEY CHECK(id=1), data TEXT NOT NULL)");
                }
                database.setAutoCommit(false);
            } catch(Exception e) { failure=e.toString(); }
        }).get(10,TimeUnit.SECONDS);
        if(!failure.isEmpty()) throw new IllegalStateException("施工记录无法创建 "+failure);
    }
    public Path directory() { return directory; }
    public String failure() { return failure; }
    public synchronized void event(String type,Map<String,?> data) {
        long seq=++sequence;
        String at=Instant.now().toString();
        var record=new LinkedHashMap<String,Object>();record.put("sequence",seq);record.put("at",at);record.put("type",type);record.putAll(data);
        String json=gson.toJson(record);
        writer.execute(() -> {
            try {
                stream.write(json);stream.newLine();
                try(var p=database.prepareStatement("INSERT INTO events VALUES(?,?,?,?)")) {
                    p.setLong(1,seq);p.setString(2,at);p.setString(3,type);p.setString(4,json);p.executeUpdate();
                }
                if(seq%128==0 || type.equals("sample") || type.equals("checkpoint") || type.equals("paused") || type.equals("completed")) {
                    database.commit();stream.flush();
                }
            }catch(Exception e){failure=e.toString();}
        });
    }
    public void checkpoint(Map<String,?> state,List<Map<String,Object>> inventory) {
        String json=gson.toJson(state);
        String slots=gson.toJson(inventory);
        writer.execute(() -> {
            try {
                database.setAutoCommit(false);
                try(var p=database.prepareStatement("INSERT OR REPLACE INTO checkpoint VALUES(1,?)")) {p.setString(1,json);p.executeUpdate();}
                if(inventory!=null) {
                    try(var s=database.createStatement()) {s.executeUpdate("DELETE FROM inventory");}
                    for(var row:inventory) try(var p=database.prepareStatement("INSERT INTO inventory VALUES(?,?)")) {
                        p.setInt(1,((Number)row.get("slot")).intValue());p.setString(2,gson.toJson(row));p.executeUpdate();
                    }
                }
                database.commit();
                Path temp=directory.resolve("checkpoint.tmp");
                Files.writeString(temp,json);Files.move(temp,directory.resolve("checkpoint.json"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                Path pointer=directory.getParent().resolve("latest-job.tmp");
                Files.writeString(pointer,directory.getFileName().toString());
                Files.move(pointer,directory.getParent().resolve("latest-job"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                if(inventory!=null)Files.writeString(directory.resolve("inventory.json"),slots);
                stream.flush();
            }catch(Exception e){failure=e.toString();}
        });
    }
    public void flush() {
        try { writer.submit(() -> {try{database.commit();stream.flush();}catch(Exception e){failure=e.toString();}}).get(5,TimeUnit.SECONDS); }
        catch(Exception e){failure=e.toString();}
    }
}
