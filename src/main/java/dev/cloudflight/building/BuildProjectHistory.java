package dev.cloudflight.building;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;

/** Read construction evidence on a worker. No game, warehouse or player actions. */
public final class BuildProjectHistory {
    private static final Gson GSON=new GsonBuilder().disableHtmlEscaping().create();
    private static final Set<String> DETAIL=Set.of("phase","paused","completed","blocks_confirmed","withdraw_intent","delivery_verified","partial_delivery_closed","failure","cloud_error","continuous_special_stop","printer_protocol_rejected","projection_restored","sample","usage_interval","state_transition","supply_cycle_finished_v1");
    private static final Set<String> INCIDENT=Set.of("failure","paused","cloud_error","delivery_failed","placement_attempt_limit","print_stalled","projection_restored","final_waypoint_print","completed","retry_notice");
    private BuildProjectHistory() {}
    public record Report(JsonObject metrics,List<JsonObject> recent) {}
    public static JsonObject read(List<Path> journals)throws Exception {
        return read(journals,null,0).metrics();
    }
    public static Report read(List<Path> journals,Path projectEvents,int limit)throws Exception {
        var incidents=new ArrayList<JsonObject>();
        var phases=new LinkedHashMap<String,Long>();var counts=new LinkedHashMap<String,Long>();var unique=new HashSet<String>();var mapBits=new BitSet();var layerCounts=new TreeMap<Integer,Long>();var warnings=new JsonArray();
        long[] confirmed={0},refillUnits={0},refillMillis={0},unobserved={0};double[] minimumHealth={Double.POSITIVE_INFINITY};int runs=0;
        var versions=new LinkedHashSet<String>();JsonObject lastFailure=new JsonObject();
        for(var journal:journals){
            var timeline=new ArrayList<JsonObject>();final long[] first={Long.MAX_VALUE},last={0};
            var measured=new LinkedHashMap<String,Long>();
            try {
                var tail=new ArrayDeque<JsonObject>();
                visit(journal,(at,type,row)->{
                    if(limit>0&&INCIDENT.contains(type)){
                        tail.addLast(row);
                        if(tail.size()>limit)tail.removeFirst();
                    }
                    long time=Instant.parse(at).toEpochMilli();first[0]=Math.min(first[0],time);last[0]=Math.max(last[0],time);counts.merge(type,1L,Long::sum);
                    if(row==null)return;
                    if(Set.of("phase","paused","completed").contains(type)){var point=new JsonObject();point.addProperty("at",time);point.addProperty("phase",row.has("phase")?row.get("phase").getAsString():type);timeline.add(point);}
                    if(type.equals("started")&&row.has("clientVersion"))versions.add(row.get("clientVersion").getAsString());
                    if(type.equals("blocks_confirmed") && row.has("mapPositions")){
                        for(var layer:row.getAsJsonObject("mapPositions").entrySet()){
                            int y=Integer.parseInt(layer.getKey());long added=0;
                            for(var cell:layer.getValue().getAsJsonArray()){
                                int bit=cell.getAsInt();if(bit<0||bit>=64_000_000)throw new IOException("地图画确认编号无效");
                                confirmed[0]++;if(!mapBits.get(bit)){mapBits.set(bit);added++;}
                            }
                            if(added>0)layerCounts.merge(y,added,Long::sum);
                        }
                    }else if(type.equals("blocks_confirmed"))for(var p:row.getAsJsonArray("positions")){String pos=p.getAsString();confirmed[0]++;if(unique.add(pos)){var parts=pos.split(",");layerCounts.merge(Integer.parseInt(parts[1].strip()),1L,Long::sum);}}
                    if(type.equals("withdraw_intent")&&row.has("expected"))for(var e:row.getAsJsonObject("expected").entrySet())refillUnits[0]+=e.getValue().getAsLong();
                    if(type.equals("delivery_verified")&&row.has("elapsedMs"))refillMillis[0]+=row.get("elapsedMs").getAsLong();
                    if(type.equals("sample")&&row.has("health"))minimumHealth[0]=Math.min(minimumHealth[0],row.get("health").getAsDouble());
                    if(type.equals("usage_interval")){
                        measured.merge(row.get("phase").getAsString(),Math.max(0,row.get("activeMillis").getAsLong()),Long::sum);
                        if(row.has("unobservedMillis"))unobserved[0]+=Math.max(0,row.get("unobservedMillis").getAsLong());
                    }
                    if(type.equals("failure")){lastFailure.entrySet().clear();for(var e:row.entrySet())lastFailure.add(e.getKey(),e.getValue().deepCopy());}
                });
                incidents.addAll(tail);
                if(last[0]>0){
                    runs++;
                    if(!measured.isEmpty()){
                        measured.forEach((key,value)->phases.merge(key,value,Long::sum));
                        String prior="";long begin=first[0];
                        for(var point:timeline){long end=point.get("at").getAsLong();if(prior.equals("paused"))phases.merge("paused",Math.max(0,end-begin),Long::sum);prior=point.get("phase").getAsString();begin=end;}
                        if(prior.equals("paused"))phases.merge("paused",Math.max(0,last[0]-begin),Long::sum);
                    }
                    else{String phase="startup";long begin=first[0];
                        for(var point:timeline){long end=point.get("at").getAsLong();phases.merge(phase,Math.max(0,end-begin),Long::sum);phase=point.get("phase").getAsString();begin=end;}
                        phases.merge(phase,Math.max(0,last[0]-begin),Long::sum);
                    }
                }
            }catch(Exception e){warnings.add(journal.getFileName()+" · "+e.getMessage());}
        }
        long active=phases.entrySet().stream().filter(e->!Set.of("paused","complete","completed").contains(e.getKey())).mapToLong(Map.Entry::getValue).sum();
        var result=new JsonObject();result.addProperty("generatedAt",Instant.now().toString());result.addProperty("activeMillis",active);result.addProperty("pausedMillis",phases.getOrDefault("paused",0L));result.addProperty("runs",runs);result.addProperty("uniqueConfirmed",(long)unique.size()+mapBits.cardinality());result.addProperty("confirmationEvents",confirmed[0]);result.addProperty("requestedUnitsIncludingRetries",refillUnits[0]);result.addProperty("verifiedReceiptMillis",refillMillis[0]);
        result.add("phaseMillis",GSON.toJsonTree(phases));result.add("eventCounts",GSON.toJsonTree(counts));result.add("confirmedByLayer",GSON.toJsonTree(layerCounts));result.add("versions",GSON.toJsonTree(versions));result.add("warnings",warnings);result.add("lastFailure",lastFailure);
        result.addProperty("unobservedMillis",unobserved[0]);result.addProperty("stateTransitions",counts.getOrDefault("state_transition",0L));result.addProperty("supplyCycles",counts.getOrDefault("supply_cycle_finished_v1",0L));
        if(Double.isFinite(minimumHealth[0]))result.addProperty("minimumPlayerHealth",minimumHealth[0]);
        result.addProperty("timeDefinition","新日志优先使用单调时钟记录的实际施工区间，排除暂停、离线及超过30秒的未观测间隔；旧日志按状态时间线估算。时间包含核料、移动、打印、整理和补货，不代表无人干预验收。");
        return new Report(result,recent(incidents,projectEvents,limit));
    }
    private interface EventConsumer {void accept(String at,String type,JsonObject row)throws Exception;}
    private static void visit(Path journal,EventConsumer consumer)throws Exception {
        JournalEvents.read(journal,0,event->{
            String type=event.type();
            boolean detail=DETAIL.contains(type)||type.equals("started")||INCIDENT.contains(type);
            consumer.accept(event.at(),type,detail?dev.cloudflight.BuildCloudEvents.journalRow(event.data(),event.at()):null);
            return true;
        });
    }
    private static List<JsonObject> recent(List<JsonObject> result,Path projectEvents,int limit)throws Exception {
        if(limit<=0)return List.of();
        if(Files.isRegularFile(projectEvents)){var tail=new ArrayDeque<JsonObject>();try(var input=Files.newBufferedReader(projectEvents)){String line;while((line=input.readLine())!=null){if(line.isBlank())continue;tail.addLast(JsonParser.parseString(line).getAsJsonObject());if(tail.size()>limit)tail.removeFirst();}}result.addAll(tail);}
        result.sort(Comparator.comparing(row->row.get("at").getAsString(),Comparator.reverseOrder()));
        return List.copyOf(result.subList(0,Math.min(limit,result.size())));
    }
    private static JsonElement redact(JsonElement value){
        if(value.isJsonObject()){var result=new JsonObject();for(var e:value.getAsJsonObject().entrySet()){String k=e.getKey().toLowerCase(Locale.ROOT).replace("_","");if(Set.of("session","sessioncookie","cookie","authorization","password","accesstoken","refreshtoken","token","apikey").contains(k))result.addProperty(e.getKey(),"[已移除]");else result.add(e.getKey(),redact(e.getValue()));}return result;}
        if(value.isJsonArray()){var result=new JsonArray();value.getAsJsonArray().forEach(e->result.add(redact(e)));return result;}return value.deepCopy();
    }
    public static Path export(Path destination,JsonObject metadata,List<Path> journals,Path projectEvents)throws Exception {
        Files.createDirectories(destination.getParent());Path temporary=Files.createTempFile(destination.getParent(),"building-log-",".tmp");
        try{
            try(var zip=new ZipOutputStream(Files.newOutputStream(temporary))){
                zip.putNextEntry(new ZipEntry("project.json"));zip.write(GSON.toJson(redact(metadata)).getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
                if(metadata.has("project")){
                    var project=metadata.getAsJsonObject("project");var placement=project.getAsJsonObject("placement");
                    if(placement!=null&&placement.has("schematic")){
                        Path source=Path.of(placement.get("schematic").getAsString());
                        if(Files.isRegularFile(source)){
                            zip.putNextEntry(new ZipEntry("bound-projection.litematic"));var digest=java.security.MessageDigest.getInstance("SHA-256");
                            try(var input=new java.security.DigestInputStream(Files.newInputStream(source),digest)){input.transferTo(zip);}zip.closeEntry();
                            if(!HexFormat.of().formatHex(digest.digest()).equals(project.get("sourceSha256").getAsString()))throw new IOException("导出时工程投影校验失败");
                        }
                    }
                }
                if(Files.isRegularFile(projectEvents))addJson(zip,projectEvents,"project-events.jsonl",true);
                Path mapProgress=projectEvents.resolveSibling(MapArtProgress.FILE);
                if(MapArtProgress.exists(mapProgress))exportMapProgress(zip,mapProgress);
                int index=0;for(var journal:journals){String prefix="runs/"+(++index)+"-"+journal.getFileName()+"/";
                    exportEvents(zip,journal,prefix+"events.jsonl");
                    exportDebug(zip,journal,prefix);
                    if(Files.isRegularFile(journal.resolve("checkpoint.json")))exportCheckpoint(zip,journal,prefix+"checkpoint.json");
                    if(!Files.isRegularFile(journal.resolve("events.idx"))&&Files.isRegularFile(journal.resolve("inventory.json")))
                        addJson(zip,journal.resolve("inventory.json"),prefix+"inventory.json",false);
                    Path source=journal.resolve("projection.litematic");if(Files.isRegularFile(source)){zip.putNextEntry(new ZipEntry(prefix+"projection.litematic"));Files.copy(source,zip);zip.closeEntry();}
                }
                zip.putNextEntry(new ZipEntry("export-notes.txt"));zip.write("施工事件从已提交的数据块或旧版数据库导出为 JSONL。保留历史工程和原始记录，未复制运行中的数据库文件。登录凭证字段已移除。".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            }
            Files.move(temporary,destination,StandardCopyOption.ATOMIC_MOVE);return destination;
        }finally{Files.deleteIfExists(temporary);}
    }
    private static void exportCheckpoint(ZipOutputStream zip,Path journal,String name)throws Exception{
        JsonObject checkpoint;
        if(Files.isRegularFile(journal.resolve("events.idx"))){
            var evidence=GhastBuildJournal.evidence(journal);
            checkpoint=evidence.state();
            addValue(zip,name.substring(0,name.lastIndexOf('/')+1)+"inventory.json",evidence.inventory());
        }else{
            checkpoint=GhastBuildJournal.readCheckpoint(journal,null);
            var old=checkpoint.getAsJsonObject("deferredWork");
            if(old==null||!old.has("ledgerRevision")){addJson(zip,journal.resolve("checkpoint.json"),name,false);return;}
        }
        var ledger=checkpoint.getAsJsonObject("deferredWork");
        if(ledger==null||!ledger.has("ledgerRevision")){addValue(zip,name,checkpoint);return;}
        // Expand precisely the committed revision referenced by this checkpoint into the portable archive.
        zip.putNextEntry(new ZipEntry(name));
        var json=GSON.newJsonWriter(new OutputStreamWriter(zip,java.nio.charset.StandardCharsets.UTF_8));json.beginObject();
        for(var field:checkpoint.entrySet()){
            json.name(field.getKey());
            if(!field.getKey().equals("deferredWork")){GSON.toJson(redact(field.getValue()),json);continue;}
            json.beginObject();
            for(var h:ledger.entrySet())if(!Set.of("ledgerRevision","ledgerFormat","count").contains(h.getKey())){json.name(h.getKey());GSON.toJson(h.getValue(),json);}
            json.name("entries").beginArray();GhastBuildJournal.visitLedger(journal,ledger,row->GSON.toJson(row.json(),json));json.endArray().endObject();
        }
        json.endObject();json.flush();zip.closeEntry();
    }
    private static void exportMapProgress(ZipOutputStream zip,Path file)throws Exception{
        var snapshot=MapArtProgress.read(file);
        zip.putNextEntry(new ZipEntry("map-progress.json"));
        var json=GSON.newJsonWriter(new OutputStreamWriter(zip,java.nio.charset.StandardCharsets.UTF_8));json.beginObject();
        json.name("identity").value(snapshot.identity()).name("cursor").value(snapshot.cursor()).name("pages").beginArray();
        for(var p:snapshot.pages().values()){
            json.beginObject().name("page").value(p.number()).name("confirmed").value(Base64.getEncoder().encodeToString(p.confirmed()))
                .name("retained").value(Base64.getEncoder().encodeToString(p.retained())).endObject();
        }
        json.endArray().endObject();json.flush();zip.closeEntry();
    }
    private static void exportDebug(ZipOutputStream zip,Path journal,String prefix)throws IOException{
        try(var files=Files.list(journal)){
            for(var part:files.filter(p->p.getFileName().toString().matches("debug-[0-9]{6,}\\.jsonl\\.gz"))
                    .filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).sorted().toList()){
                if(Files.size(part)==0)continue;
                String name=part.getFileName().toString();
                zip.putNextEntry(new ZipEntry(prefix+name.substring(0,name.length()-3)));
                try(var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(part,LinkOption.NOFOLLOW_LINKS)),java.nio.charset.StandardCharsets.UTF_8))){
                    String line;
                    while((line=in.readLine())!=null)zip.write((GSON.toJson(redact(JsonParser.parseString(line)))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }catch(EOFException truncated){/* A running client may still be appending the last member. */}
                zip.closeEntry();
            }
        }
    }
    private static void exportEvents(ZipOutputStream zip,Path journal,String name)throws Exception {
        if(!JournalEvents.present(journal))return;
        zip.putNextEntry(new ZipEntry(name));
        JournalEvents.read(journal,0,event->{
            var value=dev.cloudflight.BuildCloudEvents.journalRow(event.data(),event.at());
            zip.write((GSON.toJson(redact(value))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));return true;
        });
        zip.closeEntry();
    }
    private static void addValue(ZipOutputStream zip,String name,JsonElement value)throws IOException{
        zip.putNextEntry(new ZipEntry(name));zip.write(GSON.toJson(redact(value)).getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
    }
    private static void addJson(ZipOutputStream zip,Path source,String name,boolean lines)throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        if(lines){try(var input=Files.newBufferedReader(source)){String line;while((line=input.readLine())!=null){if(line.isBlank())continue;zip.write((GSON.toJson(redact(JsonParser.parseString(line)))+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));}}}
        else zip.write(GSON.toJson(redact(JsonParser.parseString(Files.readString(source)))).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
    }
    public static String duration(long millis){long seconds=Math.max(0,millis/1000);return seconds/3600+" 时 "+seconds/60%60+" 分 "+seconds%60+" 秒";}
}
