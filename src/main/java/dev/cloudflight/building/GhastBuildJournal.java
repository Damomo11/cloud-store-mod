package dev.cloudflight.building;

import com.google.gson.*;
import net.minecraft.core.BlockPos;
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
    private List<Map<String,Object>> lastInventory;
    private volatile String failure="";
    private volatile String mapFailure="";
    private long ledgerRevision;
    private boolean external,closed;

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
                    s.execute("CREATE TABLE deferred(x INTEGER,y INTEGER,z INTEGER,revision INTEGER,wanted TEXT,reason TEXT,state TEXT,PRIMARY KEY(x,y,z,revision))");
                    s.execute("CREATE TABLE checkpoint(id INTEGER PRIMARY KEY CHECK(id=1), data TEXT NOT NULL)");
                }
                database.setAutoCommit(false);
            } catch(Exception e) { failure=e.toString(); }
        }).get(10,TimeUnit.SECONDS);
        if(!failure.isEmpty()){close();throw new IllegalStateException("施工记录无法创建 "+failure);}
    }
    public Path directory() { return directory; }
    public String failure() { return failure.isEmpty()?mapFailure:failure; }
    public synchronized void event(String type,Map<String,?> data) {
        if(closed)return;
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
    void mapProgress(MapArtProgress progress){
        if(progress==null)return;var task=progress.pending();if(task==null)return;
        writer.execute(()->{try{task.run();mapFailure="";}catch(Exception e){mapFailure="地图画进度写入失败 · "+e;}});
    }
    void flushMapProgress(MapArtProgress progress){
        mapProgress(progress);flush();
        if(!failure().isEmpty())throw new IllegalStateException("施工记录写入失败 · "+failure());
    }
    public JsonObject ledger(GhastDeferredWork work){
        if(!external && work.size()<=512){work.clearChanges();return work.snapshot();}
        var changes=work.changes(!external);external=true;
        if(!changes.isEmpty()){
            long revision=++ledgerRevision;
            writer.execute(()->{
                try(var insert=database.prepareStatement("INSERT INTO deferred VALUES(?,?,?,?,?,?,?)")){
                    for(var change:changes.entrySet()){
                        var pos=change.getKey();var e=change.getValue();
                        insert.setInt(1,pos.getX());insert.setInt(2,pos.getY());insert.setInt(3,pos.getZ());insert.setLong(4,revision);
                        insert.setString(5,e==null?null:e.wanted());insert.setString(6,e==null?null:e.reason());insert.setString(7,e==null?null:e.state());insert.addBatch();
                    }
                    insert.executeBatch();database.commit();
                }catch(Exception e){failure=e.toString();}
            });
        }
        var header=work.header();header.addProperty("ledgerRevision",ledgerRevision);header.addProperty("count",work.size());return header;
    }
    /** Stream legacy inline rows separately so checking for an original order never materializes the backlog. */
    static JsonObject readCheckpoint(Path directory,GhastDeferredWork[] legacy)throws Exception{
        Path file=directory.resolve("checkpoint.json");if(!Files.isRegularFile(file))return null;
        var result=new JsonObject();var gson=new Gson();
        try(var reader=new com.google.gson.stream.JsonReader(Files.newBufferedReader(file))){
            reader.beginObject();while(reader.hasNext()){
                String name=reader.nextName();
                if(!name.equals("deferredWork")){result.add(name,gson.fromJson(reader,JsonElement.class));continue;}
                var header=new JsonObject();var work=new GhastDeferredWork();boolean inline=false;
                reader.beginObject();while(reader.hasNext()){
                    String key=reader.nextName();if(!key.equals("entries")){header.add(key,gson.fromJson(reader,JsonElement.class));continue;}
                    inline=true;
                    if(legacy==null){reader.skipValue();continue;}
                    reader.beginArray();while(reader.hasNext())work.restore(gson.fromJson(reader,JsonObject.class));reader.endArray();
                }reader.endObject();
                if(inline&&legacy!=null){work.restoreHeader(header);legacy[0]=work;}
                result.add(name,header);
            }reader.endObject();
            if(reader.peek()!=com.google.gson.stream.JsonToken.END_DOCUMENT)throw new java.io.IOException("施工检查点尾部数据异常");
        }
        return result;
    }
    static GhastDeferredWork readLedger(Path directory,JsonObject header)throws Exception{
        if(!header.has("ledgerRevision"))return GhastDeferredWork.read(header);
        var metadata=header.deepCopy();metadata.add("entries",new JsonArray());var result=GhastDeferredWork.read(metadata);
        visitLedger(directory,header,result::restore);return result;
    }
    @FunctionalInterface interface LedgerVisitor {void accept(JsonObject row)throws Exception;}
    static void visitLedger(Path directory,JsonObject header,LedgerVisitor visitor)throws Exception{
        Path file=directory.resolve("index.sqlite");if(!Files.isRegularFile(file))throw new IllegalStateException("施工遗留索引缺失");
        int count=0;
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+file.toUri()+"?mode=ro");
            var p=db.prepareStatement("SELECT d.x,d.y,d.z,d.wanted,d.reason,d.state FROM deferred d JOIN (SELECT x,y,z,max(revision) AS revision FROM deferred WHERE revision<=? GROUP BY x,y,z) latest USING(x,y,z,revision) WHERE d.state IS NOT NULL")){
            long revision=header.get("ledgerRevision").getAsLong();
            try(var s=db.createStatement();var latest=s.executeQuery("SELECT max(revision) FROM deferred")){
                if(revision<1 || !latest.next() || latest.getLong(1)<revision)throw new IllegalStateException("施工遗留索引版本不完整");
            }
            p.setLong(1,revision);
            try(var r=p.executeQuery()){while(r.next()){var row=new JsonObject();
                row.addProperty("x",r.getInt(1));row.addProperty("y",r.getInt(2));row.addProperty("z",r.getInt(3));row.addProperty("wanted",r.getString(4));row.addProperty("reason",r.getString(5));row.addProperty("state",r.getString(6));visitor.accept(row);count++;
            }}
        }
        if(count!=header.get("count").getAsInt())throw new IllegalStateException("施工遗留索引数量不一致");
    }
    public synchronized void close(){
        if(closed)return;closed=true;
        try{writer.submit(()->{try{database.commit();stream.close();database.close();}catch(Exception e){failure=e.toString();}}).get(10,TimeUnit.SECONDS);}
        catch(Exception e){failure=e.toString();}finally{writer.shutdown();}
    }
    public void checkpoint(Map<String,?> state,List<Map<String,Object>> inventory) {
        String json=gson.toJson(state);
        var changedInventory=inventory!=null&&!inventory.equals(lastInventory)?List.copyOf(inventory):null;
        if(changedInventory!=null)lastInventory=changedInventory;
        writer.execute(() -> {
            try {
                if(!failure.isEmpty())return;
                database.setAutoCommit(false);
                try(var p=database.prepareStatement("INSERT OR REPLACE INTO checkpoint VALUES(1,?)")) {p.setString(1,json);p.executeUpdate();}
                if(changedInventory!=null) {
                    try(var s=database.createStatement()) {s.executeUpdate("DELETE FROM inventory");}
                    for(var row:changedInventory) try(var p=database.prepareStatement("INSERT INTO inventory VALUES(?,?)")) {
                        p.setInt(1,((Number)row.get("slot")).intValue());p.setString(2,gson.toJson(row));p.executeUpdate();
                    }
                }
                database.commit();
                Path temp=directory.resolve("checkpoint.tmp");
                Files.writeString(temp,json);Files.move(temp,directory.resolve("checkpoint.json"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                Path pointer=directory.getParent().resolve("latest-job.tmp");
                Files.writeString(pointer,directory.getFileName().toString());
                Files.move(pointer,directory.getParent().resolve("latest-job"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                if(changedInventory!=null)Files.writeString(directory.resolve("inventory.json"),gson.toJson(changedInventory));
                stream.flush();
            }catch(Exception e){failure=e.toString();}
        });
    }
    public void flush() {
        if(closed)return;
        try { writer.submit(() -> {try{database.commit();stream.flush();}catch(Exception e){failure=e.toString();}}).get(5,TimeUnit.SECONDS); }
        catch(Exception e){failure=e.toString();}
    }
}
