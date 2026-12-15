package dev.cloudflight.building;

import com.google.gson.*;
import net.minecraft.core.BlockPos;
import dev.cloudflight.HubCloudApi;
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
    private BuildDebugLog debug;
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
        if(!failure.isEmpty()){String cause=failure;close();throw new IllegalStateException("施工记录无法创建 "+cause);}
    }
    public Path directory() { return directory; }
    synchronized String debugFrame(Map<String,Object> frame){
        if(closed)return "";
        if(debug==null)debug=new BuildDebugLog(directory,writer,32L<<20);
        frame.put("throughEvent",sequence);
        debug.submit(frame);
        if("paused".equals(frame.get("phase")))writer.execute(debug::flush);
        return debug.error();
    }
    public String failure() { return failure.isEmpty()?mapFailure:failure; }
    public synchronized void event(String type,Map<String,?> data) {
        if(closed)return;
        long seq=++sequence;
        String at=Instant.now().toString();
        var record=new LinkedHashMap<String,Object>();record.put("sequence",seq);record.put("at",at);record.put("type",type);
        data.forEach((key,value)->record.put(record.containsKey(key)?"detail_"+key:key,value));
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
                if(result.has(name))throw new java.io.IOException("施工检查点字段重复："+name);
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
        }catch(JsonParseException | IllegalStateException malformed){
            throw new java.io.IOException("施工检查点格式无效，请保留原施工记录",malformed);
        }
        return result;
    }
    /** Older loose withdrawals have no durable receipt flag. Require the whole net pickup in two distinct, post-order snapshots. */
    static long previousFullPickup(BuildProjectData.Project project,Path root,JsonObject original){
        String request=HubCloudApi.text(original,"requestId","");
        long started=HubCloudApi.number(original,"started",0);
        if(request.isEmpty() || started<=0 || !HubCloudApi.flag(original,"looseOnly"))return 0;
        var need=BuildMaterialPlan.counts(original.getAsJsonObject("expected"));
        var baseline=BuildMaterialPlan.counts(original.getAsJsonObject("receiptBaseline"));
        if(need.isEmpty() || need.values().stream().anyMatch(n->n<=0))return 0;
        long first=Long.MAX_VALUE,last=0;
        for(String name:project.journals().reversed()){
            var dir=Path.of(name).normalize();var file=dir.resolve("index.sqlite");
            if(!root.equals(dir.getParent()) || !Files.isRegularFile(file))continue;
            try(var db=DriverManager.getConnection("jdbc:sqlite:"+file.toUri()+"?mode=ro")){
                db.setAutoCommit(false); // The checkpoint and slot rows must belong to the same commit.
                var sql="SELECT json_extract(data,'$.supply'), json_extract(data,'$.machine.enteredAt'),"
                    +" json_extract(data,'$.unresolvedOrder'), json_extract(data,'$.phase') FROM checkpoint WHERE id=1"
                    +" AND json_extract(data,'$.projectId')=? AND json_extract(data,'$.projection')=? AND json_extract(data,'$.mount')=?";
                long at;
                try(var query=db.prepareStatement(sql)){
                    query.setString(1,project.id());query.setString(2,project.fingerprint());query.setString(3,project.mount());
                    try(var row=query.executeQuery()){
                        if(!row.next())continue;
                        if(row.getInt(3)!=1)break;
                        var order=JsonParser.parseString(row.getString(1)).getAsJsonObject();
                        if(!request.equals(HubCloudApi.text(order,"requestId","")))break;
                        if(!HubCloudApi.flag(order,"submitted") || !List.of("owner","started","expected","order","looseOnly","baseline","receiptBaseline","trackedRequest")
                                .stream().allMatch(k->Objects.equals(original.get(k),order.get(k))))return 0;
                        if(!"paused".equals(row.getString(4)))continue;
                        at=Instant.parse(row.getString(2)).toEpochMilli();
                    }
                }
                if(at<started || at>System.currentTimeMillis())continue;
                var loose=new HashMap<String,Long>();
                try(var query=db.createStatement();var rows=query.executeQuery("SELECT data FROM inventory WHERE slot BETWEEN 0 AND 35")){
                    while(rows.next()){
                        var item=JsonParser.parseString(rows.getString(1)).getAsJsonObject();
                        if(!"{}".equals(HubCloudApi.text(item,"components","")))continue;
                        long n=item.get("count").getAsBigDecimal().longValueExact();
                        if(n>0)loose.merge(item.get("id").getAsString(),n,Math::addExact);
                    }
                }
                // Loose stock alone must cover even the original box-inclusive baseline.
                if(need.entrySet().stream().allMatch(e->loose.getOrDefault(e.getKey(),0L)-baseline.getOrDefault(e.getKey(),0L)>=e.getValue())){
                    first=Math.min(first,at);last=Math.max(last,at);
                    if(last-first>=1000)return last;
                }else if(last>0)break;
            }catch(SQLException|RuntimeException unavailable){/* Leave the original order to the live receipt check. */}
        }
        return 0;
    }
    static GhastDeferredWork readLedger(Path directory,JsonObject header)throws Exception{
        if(!header.has("ledgerRevision"))return GhastDeferredWork.read(header);
        var result=new GhastDeferredWork();result.restoreHeader(header);
        visitLedger(directory,header,result::restoreEntry);return result;
    }
    @FunctionalInterface interface LedgerVisitor {void accept(GhastDeferredWork.Entry row)throws Exception;}
    static void visitLedger(Path directory,JsonObject header,LedgerVisitor visitor)throws Exception{
        Path file=directory.resolve("index.sqlite");if(!Files.isRegularFile(file))throw new IllegalStateException("施工遗留索引缺失");
        int count=0;
        long revision=header.get("ledgerRevision").getAsLong();
        // The first checkpoint is a complete snapshot. There are no older deltas to merge.
        String sql=revision==1
            ?"SELECT x,y,z,wanted,reason,state FROM deferred WHERE revision=? AND state IS NOT NULL ORDER BY rowid"
            :"SELECT d.x,d.y,d.z,d.wanted,d.reason,d.state FROM deferred d JOIN (SELECT x,y,z,max(revision) AS revision FROM deferred WHERE revision<=? GROUP BY x,y,z) latest USING(x,y,z,revision) WHERE d.state IS NOT NULL";
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+file.toUri()+"?mode=ro");
            var p=db.prepareStatement(sql)){
            try(var s=db.createStatement();var latest=s.executeQuery("SELECT max(revision) FROM deferred")){
                if(revision<1 || !latest.next() || latest.getLong(1)<revision)throw new IllegalStateException("施工遗留索引版本不完整");
            }
            p.setLong(1,revision);
            try(var r=p.executeQuery()){while(r.next()){
                var pos=new BlockPos(r.getInt(1),r.getInt(2),r.getInt(3));
                visitor.accept(new GhastDeferredWork.Entry(pos,r.getString(4),r.getString(5),r.getString(6)));count++;
            }}
        }
        if(count!=header.get("count").getAsInt())throw new IllegalStateException("施工遗留索引数量不一致");
    }
    public synchronized void close(){
        if(closed)return;closed=true;
        try{writer.submit(()->{try{database.commit();stream.close();database.close();}catch(Exception e){failure=e.toString();}finally{if(debug!=null)debug.flush();}}).get(10,TimeUnit.SECONDS);}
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
        try { writer.submit(() -> {try{database.commit();stream.flush();}catch(Exception e){failure=e.toString();}finally{if(debug!=null)debug.flush();}}).get(5,TimeUnit.SECONDS); }
        catch(Exception e){failure=e.toString();}
    }
}
