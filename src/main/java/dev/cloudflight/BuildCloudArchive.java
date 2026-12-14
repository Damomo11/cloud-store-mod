package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildProjectData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Durable manifest and acknowledged cursors. Existing committed journals are the upload queue. */
public final class BuildCloudArchive {
    private static final Gson JSON=new GsonBuilder().setPrettyPrinting().create();
    private static final class Tracked {BuildProjectData.Project project;boolean archived;String uploaded="";Tracked(BuildProjectData.Project p,boolean a){project=p;archived=a;}}
    private static final class State {int version=1;Map<String,Tracked> projects=new LinkedHashMap<>();Map<String,Long> cursors=new LinkedHashMap<>();}
    public record Batch(JsonObject body,String project,String metadata,String source,long through){}
    private final Path root,file;
    private State state=new State();
    private final Map<String,String> emptyScans=new HashMap<>();
    private final Map<String,String> missing=new LinkedHashMap<>();
    private final Set<Path> importedDeleted=new HashSet<>();
    public BuildCloudArchive(Path root)throws IOException {
        this(root,root.resolve("build-cloud/archive.json"));
    }
    public BuildCloudArchive(Path root,Path cursorFile)throws IOException {
        this.root=root.toAbsolutePath().normalize();file=cursorFile.toAbsolutePath().normalize();
        if(Files.exists(file)){
            if(Files.size(file)>32_000_000)throw new IOException("云端记录索引过大，原文件已保留");
            try{state=JSON.fromJson(Files.readString(file),State.class);if(state==null||state.version!=1||state.projects==null||state.cursors==null||state.projects.size()>16_384||state.cursors.size()>131_072)throw new IllegalArgumentException();
                for(var e:state.projects.entrySet())if(e.getValue()==null||e.getValue().project==null||e.getValue().uploaded==null||!e.getKey().equals(e.getValue().project.id()))throw new IllegalArgumentException();
                for(var e:state.cursors.entrySet())if(!UUID.fromString(e.getKey()).toString().equals(e.getKey())||e.getValue()==null||e.getValue()<0)throw new IllegalArgumentException();
            }catch(RuntimeException e){throw new IOException("云端记录索引损坏，原文件已保留",e);}
        }
    }
    public void track(BuildProjectData.Project project,boolean archived)throws IOException {
        var old=state.projects.get(project.id());
        if(old!=null&&old.project.updatedAt().compareTo(project.updatedAt())>0)return;
        if(old==null){if(state.projects.size()>=16_384)throw new IOException("云端记录工程索引已满，请保留并导出索引");state.projects.put(project.id(),new Tracked(project,archived));}
        else{old.project=project;old.archived|=archived;}
    }
    public void save()throws IOException {HubCloudSettings.write(file,JSON.toJson(state));}
    public void restoreDeleted(String scope,Set<String> active)throws IOException {
        Path directory=root.resolve("deleted-buildings");if(!Files.isDirectory(directory))return;
        try(var files=Files.list(directory)){for(var path:files.filter(p->p.getFileName().toString().endsWith(".json")).toList()){
            if(importedDeleted.contains(path))continue;if(Files.size(path)>16_000_000)throw new IOException("已删除建筑归档过大，原文件保留");
            var p=JSON.fromJson(JsonParser.parseString(Files.readString(path)).getAsJsonObject().get("project"),BuildProjectData.Project.class);
            if(p==null)throw new IOException("已删除建筑归档无效，原文件保留");if(!p.scope().equals(scope)||active.contains(p.id()))continue;
            track(p,true);importedDeleted.add(path);
        }}save();
    }
    public String warning(String scope){return missing.entrySet().stream().filter(e->Path.of(e.getKey()).startsWith(root.resolve("build-runs").resolve(scope))).map(Map.Entry::getValue).findFirst().orElse("");}
    public List<JsonObject> checkpoints(String scope){
        var sources=new LinkedHashSet<String>();var projects=new ArrayList<String>();
        for(var entry:state.projects.values())if(entry.project.scope().equals(scope)){
            projects.add(entry.project.id());for(String journal:entry.project.journals())sources.add(source(entry.project,Path.of(journal).getFileName().toString()));sources.add(source(entry.project,"project-events"));sources.add(source(entry.project,"project-material-orders"));
        }
        var ids=new ArrayList<>(sources);var result=new ArrayList<JsonObject>();
        for(int start=0;start<Math.max(ids.size(),projects.size());start+=400){var body=new JsonObject();body.addProperty("schema",1);body.add("sources",JSON.toJsonTree(ids.subList(Math.min(start,ids.size()),Math.min(start+400,ids.size()))));body.add("projects",JSON.toJsonTree(projects.subList(Math.min(start,projects.size()),Math.min(start+400,projects.size()))));result.add(body);}return result;
    }
    public void reconcile(JsonObject request,JsonObject response)throws IOException {
        if(!response.has("sources")||!response.get("sources").isJsonObject()||!response.has("projects")||!response.get("projects").isJsonArray())throw new IOException("云端记录核对响应无效");
        var values=new LinkedHashMap<String,Long>();
        for(var source:request.getAsJsonArray("sources")){String id=source.getAsString();long value=HubCloudApi.number(response.getAsJsonObject("sources"),id,-1);if(value<0||value>9_007_199_254_740_991L)throw new IOException("云端记录核对游标无效");values.put(id,value);}
        var present=new HashSet<String>();for(var value:response.getAsJsonArray("projects"))present.add(value.getAsString());
        for(var e:values.entrySet())if(e.getValue()<state.cursors.getOrDefault(e.getKey(),0L))state.cursors.put(e.getKey(),e.getValue());
        for(var value:request.getAsJsonArray("projects"))if(!present.contains(value.getAsString())){var entry=state.projects.get(value.getAsString());if(entry!=null)entry.uploaded="";}
        emptyScans.clear();save();
    }
    private static String source(BuildProjectData.Project project,String run){return UUID.nameUUIDFromBytes(("tsl-build-records-v1/"+project.scope()+"/"+project.id()+"/"+run).getBytes(StandardCharsets.UTF_8)).toString();}
    private static JsonObject metadata(Tracked entry){
        var p=entry.project;var meta=new JsonObject();meta.addProperty("id",p.id());meta.addProperty("name",p.name());meta.addProperty("serverScope",p.scope().split("/")[0]);meta.addProperty("sourceHash",p.sourceSha256());meta.addProperty("createdAt",p.createdAt());meta.addProperty("updatedAt",p.updatedAt());meta.addProperty("phase",p.phase());meta.addProperty("archived",entry.archived);return meta;
    }
    public Batch next(String scope,String player)throws Exception {
        for(var entry:state.projects.values()){
            var project=entry.project;if(!project.scope().equals(scope))continue;
            JsonObject meta=metadata(entry);String key=meta.toString();
            for(String run:project.journals()){
                Path directory=Path.of(run),base=root.resolve("build-runs").resolve(scope);
                if(!Files.isDirectory(directory)||!Files.isRegularFile(directory.resolve("index.sqlite"))&&!Files.isRegularFile(directory.resolve("events.jsonl"))){missing.put(run,"本地施工日志缺失，已有云端档案保留 · "+project.name()+" · "+directory.getFileName());continue;}
                missing.remove(run);
                if(!directory.toRealPath().startsWith(base.toRealPath()))throw new IOException("施工记录路径超出当前玩家范围");
                String source=source(project,directory.getFileName().toString());long cursor=state.cursors.getOrDefault(source,0L);
                String stamp=stamp(directory.resolve("index.sqlite"))+stamp(directory.resolve("index.sqlite-wal"))+stamp(directory.resolve("events.jsonl"))+cursor;
                if(stamp.equals(emptyScans.get(source)))continue;
                JsonArray events=read(directory,cursor);
                if(!events.isEmpty())return batch(project.id(),player,meta,key,source,events);
                emptyScans.put(source,stamp);
            }
            Path projectEvents=root.resolve("build-runs").resolve(scope).resolve("projects").resolve(project.id()).resolve("project-events.jsonl");
            if(Files.isRegularFile(projectEvents)){
                if(!projectEvents.toRealPath().startsWith(root.resolve("build-runs").resolve(scope).toRealPath()))throw new IOException("建筑事件路径超出当前玩家范围");
                String source=source(project,"project-events");long cursor=state.cursors.getOrDefault(source,0L);String stamp=stamp(projectEvents)+cursor;
                if(!stamp.equals(emptyScans.get(source))){var events=readProjectEvents(projectEvents,cursor);if(!events.isEmpty())return batch(project.id(),player,meta,key,source,events);emptyScans.put(source,stamp);}
                source=source(project,"project-material-orders");cursor=state.cursors.getOrDefault(source,0L);stamp=stamp(projectEvents)+cursor;
                if(!stamp.equals(emptyScans.get(source))){var events=readMaterialOrders(projectEvents,cursor);if(!events.isEmpty())return batch(project.id(),player,meta,key,source,events);emptyScans.put(source,stamp);}
            }
            if(!key.equals(entry.uploaded))return batch(project.id(),player,meta,key,source(project,"project"),new JsonArray());
        }
        return null;
    }
    private static String stamp(Path path)throws IOException{return Files.exists(path)?Files.getLastModifiedTime(path)+"/"+Files.size(path)+"/":"missing/";}
    private static JsonArray readMaterialOrders(Path path,long cursor)throws IOException {
        var events=new JsonArray();long sequence=0;
        try(var input=Files.newBufferedReader(path)){String line;while((line=input.readLine())!=null){
            if(line.isBlank())continue;sequence++;if(sequence<=cursor)continue;var row=JsonParser.parseString(line).getAsJsonObject();
            if(!HubCloudApi.text(row,"type","").equals("material_craft_intent")||!row.has("data"))continue;var data=row.getAsJsonObject("data");if(!data.has("intent"))continue;var intent=data.getAsJsonObject("intent");
            var fact=new JsonObject();fact.addProperty("sequence",sequence);fact.add("at",row.get("at"));fact.addProperty("type","craft_intent");fact.addProperty("item",HubCloudApi.text(intent,"itemId",""));fact.addProperty("amount",HubCloudApi.number(intent,"amount",0));fact.addProperty("code","material_query");events.add(BuildCloudEvents.event(fact));if(events.size()>=400)break;
        }}return events;
    }
    private static JsonArray readProjectEvents(Path path,long cursor)throws IOException {
        var events=new JsonArray();long sequence=0;int bytes=0;
        try(var input=Files.newBufferedReader(path)){String line;while((line=input.readLine())!=null){
            if(line.isBlank())continue;sequence++;if(sequence<=cursor)continue;var row=JsonParser.parseString(line).getAsJsonObject();row.addProperty("sequence",sequence);
            if(row.has("data")&&row.get("data").isJsonObject())for(var e:row.getAsJsonObject("data").entrySet())if(!row.has(e.getKey()))row.add(e.getKey(),e.getValue());
            var event=BuildCloudEvents.event(row);int size=event.toString().getBytes(StandardCharsets.UTF_8).length;if(events.size()>=400||!events.isEmpty()&&bytes+size>200_000)break;events.add(event);bytes+=size;
        }}return events;
    }
    private static Batch batch(String id,String player,JsonObject meta,String key,String source,JsonArray events){
        var body=new JsonObject();body.addProperty("schema",1);body.addProperty("player",player);body.addProperty("sourceId",source);body.add("project",meta);body.add("events",events);
        long through=events.isEmpty()?0:events.get(events.size()-1).getAsJsonObject().get("sequence").getAsLong();return new Batch(body,id,key,source,through);
    }
    private static JsonArray read(Path directory,long cursor)throws Exception {
        var events=new JsonArray();Path db=directory.resolve("index.sqlite");int bytes=0;
        if(Files.isRegularFile(db)){
            Class.forName("org.sqlite.JDBC");
            try(var c=DriverManager.getConnection("jdbc:sqlite:"+db.toUri()+"?mode=ro");var q=c.prepareStatement("SELECT data,at FROM events WHERE sequence>? ORDER BY sequence LIMIT 400")){
                q.setLong(1,cursor);try(var rows=q.executeQuery()){while(rows.next()){
                    var row=BuildCloudEvents.event(BuildCloudEvents.journalRow(rows.getString(1),rows.getString(2)));int size=row.toString().getBytes(StandardCharsets.UTF_8).length;
                    if(!events.isEmpty()&&bytes+size>200_000)break;events.add(row);bytes+=size;
                }}
            }
        }else{
            try(var input=Files.newBufferedReader(directory.resolve("events.jsonl"))){String line;while((line=input.readLine())!=null){
                if(line.isBlank())continue;var row=JsonParser.parseString(line).getAsJsonObject();if(row.get("sequence").getAsLong()<=cursor)continue;
                var event=BuildCloudEvents.event(row);int size=event.toString().getBytes(StandardCharsets.UTF_8).length;
                if(events.size()>=400||!events.isEmpty()&&bytes+size>200_000)break;events.add(event);bytes+=size;
            }}
        }
        return events;
    }
    public void acknowledge(Batch batch,JsonObject response)throws IOException {
        if(!HubCloudApi.text(response,"sourceId","").equals(batch.source())||HubCloudApi.number(response,"acknowledgedThrough",-1)!=batch.through())throw new IOException("云端确认与本次记录不一致，本地游标保持不变");
        var entry=state.projects.get(batch.project());if(entry==null)throw new IOException("记录工程索引不存在");
        long previous=state.cursors.getOrDefault(batch.source(),0L);String uploaded=entry.uploaded;
        if(batch.through()>0)state.cursors.put(batch.source(),Math.max(previous,batch.through()));entry.uploaded=batch.metadata();
        try{save();}catch(IOException e){if(previous==0)state.cursors.remove(batch.source());else state.cursors.put(batch.source(),previous);entry.uploaded=uploaded;throw e;}
    }
}
