package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Versioned run data with a single commit order. All disk I/O runs on the dedicated writer. */
public final class GhastBuildJournal {
    private final Gson gson=new GsonBuilder().disableHtmlEscaping().create();
    private final ExecutorService writer=Executors.newSingleThreadExecutor(r -> { var t=new Thread(r,"tsl-build-journal");t.setDaemon(true);return t; });
    private final Path directory;
    private JournalEvents events;
    private DeferredLedger deferred;
    private long sequence;
    private BuildDebugLog debug;
    private JsonElement lastInventory;
    private volatile String failure="";
    private volatile String mapFailure="";
    private long ledgerRevision;
    private boolean external,closed;

    public GhastBuildJournal(Path base) throws Exception {
        directory=base.resolve(Instant.now().toString().replace(':','-')+"-"+UUID.randomUUID().toString().substring(0,8));
        Files.createDirectories(directory);
        writer.submit(() -> {
            try {
                events=new JournalEvents(directory);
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
                if(failure.isEmpty())events.append(seq,at,type,json);
            }catch(Exception e){failure=e.toString();}
        });
    }
    synchronized void mapProgress(MapArtProgress progress){
        if(closed)throw new IllegalStateException("施工日志已关闭");
        if(progress==null)return;var task=progress.pending();if(task==null)return;
        writer.execute(()->{try{task.run();mapFailure="";}catch(Exception e){mapFailure="地图画进度写入失败 · "+e;}});
    }
    void flushMapProgress(MapArtProgress progress){
        mapProgress(progress);flush();
        if(!failure().isEmpty())throw new IllegalStateException("施工记录写入失败 · "+failure());
    }
    public synchronized JsonObject ledger(GhastDeferredWork work){
        if(closed)throw new IllegalStateException("施工日志已关闭");
        if(!external && work.size()<=512){work.clearChanges();return work.snapshot();}
        var changes=work.changes(!external);external=true;
        if(!changes.isEmpty()){
            long revision=++ledgerRevision;
            writer.execute(()->{
                try{
                    if(!failure.isEmpty())return;
                    if(deferred==null)deferred=new DeferredLedger(directory);
                    deferred.append(revision,changes);
                }catch(Exception e){failure=e.toString();}
            });
        }
        var header=work.header();header.addProperty("ledgerFormat",1);header.addProperty("ledgerRevision",ledgerRevision);header.addProperty("count",work.size());return header;
    }
    /** Stream legacy inline rows separately so checking for an original order never materializes the backlog. */
    static JsonObject readCheckpoint(Path directory,GhastDeferredWork[] legacy)throws Exception{
        Path file=directory.resolve("checkpoint.json");if(!Files.isRegularFile(file))return null;
        var result=new JsonObject();var gson=new Gson();
        try(var reader=new com.google.gson.stream.JsonReader(Files.newBufferedReader(file))){
            reader.beginObject();while(reader.hasNext()){
                String name=reader.nextName();
                if(name.equals("_inventory")){reader.skipValue();continue;}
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
    // A new checkpoint carries its own inventory. Both are replaced as a single file.
    record Evidence(JsonObject state,JsonArray inventory){}
    static Evidence evidence(Path dir)throws Exception{
        Path old=dir.resolve("index.sqlite");
        if(Files.isRegularFile(old)){
            try(var db=new LegacyJournal(old)){
                if(!db.hasTable("checkpoint")||!db.hasTable("inventory"))return null;
                var state=new JsonObject[1];
                db.scan("checkpoint",0,(id,row)->{
                    if(id==1)state[0]=JsonParser.parseString((String)row[1]).getAsJsonObject();
                    return false;
                });
                if(state[0]==null)return null;
                var inventory=new JsonArray();
                db.scan("inventory",-1,(slot,row)->{
                    if(slot<36)inventory.add(JsonParser.parseString((String)row[1]));
                    return slot<35;
                });
                return new Evidence(state[0],inventory);
            }
        }
        Path file=dir.resolve("checkpoint.json");
        if(!Files.isRegularFile(dir.resolve("events.idx"))||!Files.isRegularFile(file))return null;
        var snapshot=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var inventory=snapshot.remove("_inventory");
        return new Evidence(snapshot,inventory==null?new JsonArray():inventory.getAsJsonArray());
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
            var dir=Path.of(name).normalize();
            if(!root.equals(dir.getParent()))continue;
            try{
                var proof=evidence(dir);
                if(proof==null)continue;
                var state=proof.state();
                if(!project.id().equals(HubCloudApi.text(state,"projectId","")) ||
                    !project.fingerprint().equals(HubCloudApi.text(state,"projection","")) ||
                    !project.mount().equals(HubCloudApi.text(state,"mount","")))continue;
                if(!HubCloudApi.flag(state,"unresolvedOrder"))break;
                var order=state.getAsJsonObject("supply");
                if(!request.equals(HubCloudApi.text(order,"requestId","")))break;
                if(!HubCloudApi.flag(order,"submitted") || !List.of("owner","started","expected","order","looseOnly","baseline","receiptBaseline","trackedRequest")
                        .stream().allMatch(k->Objects.equals(original.get(k),order.get(k))))return 0;
                if(!"paused".equals(HubCloudApi.text(state,"phase","")))continue;
                long at=Instant.parse(state.getAsJsonObject("machine").get("enteredAt").getAsString()).toEpochMilli();
                if(at<started || at>System.currentTimeMillis())continue;
                var loose=new HashMap<String,Long>();
                var seen=new HashSet<Integer>();
                for(var row:proof.inventory()){
                    var item=row.getAsJsonObject();
                    int slot=item.get("slot").getAsInt();
                    if(slot<0||slot>=36)continue;
                    if(!seen.add(slot))return 0;
                    if(!"{}".equals(HubCloudApi.text(item,"components","")))continue;
                    long n=item.get("count").getAsBigDecimal().longValueExact();
                    if(n>0)loose.merge(item.get("id").getAsString(),n,Math::addExact);
                }
                if(need.entrySet().stream().allMatch(e->loose.getOrDefault(e.getKey(),0L)-baseline.getOrDefault(e.getKey(),0L)>=e.getValue())){
                    first=Math.min(first,at);last=Math.max(last,at);
                    if(last-first>=1000)return last;
                }else if(last>0)break;
            }catch(Exception unavailable){return 0;} // Never infer a pickup from partial evidence.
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
        DeferredLedger.visit(directory,header,visitor);
    }
    public synchronized void close(){
        if(closed)return;
        closed=true;
        try{
            writer.submit(()->{
                try(var log=events;var ledger=deferred){
                    if(log!=null&&failure.isEmpty())log.flush();
                }catch(Exception e){failure=e.toString();}
                finally{if(debug!=null)debug.flush();}
            }).get(10,TimeUnit.SECONDS);
        }catch(Exception e){failure=e.toString();}
        finally{writer.shutdown();}
    }

    public synchronized void checkpoint(Map<String,?> state,List<Map<String,Object>> inventory) {
        if(closed)throw new IllegalStateException("施工日志已关闭");
        if(state.containsKey("_inventory"))throw new IllegalArgumentException("保留的施工字段");
        var record=new LinkedHashMap<String,Object>(state);
        if(inventory!=null)lastInventory=gson.toJsonTree(inventory);
        if(lastInventory!=null)record.put("_inventory",lastInventory);
        String snapshot=gson.toJson(record);
        writer.execute(() -> {
            try {
                if(!failure().isEmpty())return;
                events.flush();
                Path current=directory.resolve("checkpoint.json");
                if(Files.isRegularFile(current))JournalBlocks.atomic(directory.resolve("checkpoint.previous.json"),Files.readAllBytes(current));
                JournalBlocks.atomic(current,snapshot.getBytes(StandardCharsets.UTF_8));
                Path pointer=directory.getParent().resolve("latest-job");
                JournalBlocks.atomic(pointer,directory.getFileName().toString().getBytes(StandardCharsets.UTF_8));
            }catch(Exception e){failure=e.toString();}
        });
    }
    public synchronized void flush() {
        if(closed)return;
        try {
            writer.submit(()->{
                try{if(failure.isEmpty())events.flush();}
                catch(Exception e){failure=e.toString();}
                finally{if(debug!=null)debug.flush();}
            }).get(5,TimeUnit.SECONDS);
        }catch(Exception e){failure=e.toString();}
    }
}
