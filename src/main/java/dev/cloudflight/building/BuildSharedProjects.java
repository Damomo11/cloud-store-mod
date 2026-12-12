package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Shared geometry and material observations. Account orders, inventory and journal paths never leave the account. */
public final class BuildSharedProjects {
    private BuildSharedProjects(){}
    private static final List<String> PLACEMENT=List.of("name","origin","rotation","mirror","ignore_entities","enabled","enable_render","render_enclosing_box","locked","locked_coords","bb_color","verifier_type","placements","buildingType","localMapFile","materialRules");
    public static String transform(BuildProjectData.Project p){int at=p.fingerprint().indexOf('|');if(at<0)throw new IllegalArgumentException("投影变换标识缺失");return p.fingerprint().substring(at);}
    public static JsonObject snapshot(BuildProjectData.Project p,JsonObject check,JsonObject link,Collection<String> items){
        var result=new JsonObject();result.addProperty("id",HubCloudApi.text(link,"id",p.id()));result.addProperty("name",p.name());
        result.addProperty("serverScope",p.scope().split("/")[0]);result.addProperty("dimension",p.dimension());result.addProperty("sourceHash",p.sourceSha256());result.addProperty("transform",transform(p));
        result.addProperty("fileName",Path.of(p.placement().get("schematic").getAsString()).getFileName().toString());result.addProperty("createdAt",p.createdAt());
        result.addProperty("phase",switch(p.phase()){case "ready","paused","complete","shelved"->p.phase();default->"building";});
        var placement=new JsonObject();for(String key:PLACEMENT)if(p.placement().has(key))placement.add(key,p.placement().get(key).deepCopy());result.add("placement",placement);
        var cache=new JsonObject();for(String key:List.of("materials","scanComplete","scanAt","progressAt","totalTargets","remaining","unknown","unknownCost","unsupportedSource"))if(check.has(key))cache.add(key,check.get(key).deepCopy());
        boolean wholeDemand=!BuildCheckCache.zonedMaterials(check)&&!HubCloudApi.flag(check,"materialRangeInvalid");
        if(!wholeDemand)cache.remove("materials");
        if(!cache.has("materials"))cache.add("materials",new JsonObject());
        cache.addProperty("scanComplete",wholeDemand&&BuildCheckCache.geometry(p,check,p.scope()));
        cache.add("materialItems",new Gson().toJsonTree(items));
        cache.addProperty("remaining",p.journals().isEmpty()?HubCloudApi.number(check,"remaining",p.remaining()):p.remaining());
        long total=HubCloudApi.number(cache,"totalTargets",p.confirmed()+p.remaining());
        cache.addProperty("confirmed",Math.max(p.confirmed(),Math.max(0,total-HubCloudApi.number(cache,"remaining",0))));cache.addProperty("layer",p.layer());result.add("cache",cache);return result;
    }
    private static JsonElement ordered(JsonElement value){
        if(value.isJsonObject()){var result=new JsonObject();new TreeMap<>(value.getAsJsonObject().asMap()).forEach((key,entry)->result.add(key,ordered(entry)));return result;}
        if(value.isJsonArray()){var result=new JsonArray();for(var entry:value.getAsJsonArray())result.add(ordered(entry));return result;}return value;
    }
    public static String stamp(JsonObject value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ordered(value).toString().getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public static JsonObject body(BuildProjectData.Project p,JsonObject snapshot,JsonObject link,boolean active){
        var body=new JsonObject();body.addProperty("schema",1);body.addProperty("supportsMaterialRules",true);body.addProperty("localId",p.id());body.addProperty("revision",HubCloudApi.number(link,"revision",0));body.addProperty("active",active);body.add("project",snapshot.deepCopy());return body;
    }
    public static BuildProjectData.Project find(BuildProjectData store,String scope,String owner,JsonObject remote){
        String id=HubCloudApi.text(remote,"id","");
        for(var p:store.list(scope)){
            var link=store.shared(p.id());if(owner.equals(HubCloudApi.text(link,"owner",""))&&id.equals(HubCloudApi.text(link,"id","")))return p;
        }
        for(var p:store.list(scope)){
            var link=store.shared(p.id());if(!link.isEmpty())continue;
            if(p.sourceSha256().equals(HubCloudApi.text(remote,"sourceHash",""))&&p.dimension().equals(HubCloudApi.text(remote,"dimension",""))&&transform(p).equals(HubCloudApi.text(remote,"transform","")))return p;
        }
        return null;
    }
    public static JsonObject link(JsonObject row,String owner,String stamp){
        var link=new JsonObject();link.addProperty("owner",owner);link.addProperty("id",row.getAsJsonObject("project").get("id").getAsString());link.addProperty("revision",HubCloudApi.number(row,"revision",0));link.addProperty("stamp",stamp);
        link.addProperty("updatedAt",HubCloudApi.text(row,"updatedAt",""));link.addProperty("writer",HubCloudApi.text(row,"writer",""));link.addProperty("writerName",HubCloudApi.text(row,"writerName",""));link.addProperty("leaseUntil",HubCloudApi.number(row,"leaseUntil",0));link.addProperty("active",HubCloudApi.flag(row,"active"));link.addProperty("deleted",HubCloudApi.flag(row,"deleted"));link.addProperty("activeMillis",HubCloudApi.number(row,"activeMillis",0));return link;
    }
    public static BuildProjectData.Project receive(BuildProjectData store,Path root,String scope,String owner,JsonObject row,boolean preserveLocal)throws Exception {
        if(!owner.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("QQ 同步空间标识无效");
        var remote=row.getAsJsonObject("project");String sha=HubCloudApi.text(remote,"sourceHash",""),id=HubCloudApi.text(remote,"id","");UUID.fromString(id);
        if(!sha.matches("[a-f0-9]{64}")||!scope.split("/")[0].equals(HubCloudApi.text(remote,"serverScope","")))throw new IllegalArgumentException("同步建筑来源不一致");
        var local=find(store,scope,owner,remote);if(HubCloudApi.flag(row,"deleted")){
            if(local!=null){var next=link(row,owner,HubCloudApi.text(store.shared(local.id()),"stamp",""));next.addProperty("pendingLocal",preserveLocal||local.unresolvedOrder()||HubCloudApi.flag(store.action(local.id()),"pending"));store.shared(local.id(),next);}return local;
        }
        if(local!=null&&(preserveLocal||local.unresolvedOrder()||HubCloudApi.flag(store.action(local.id()),"pending"))){
            var next=link(row,owner,"");var cache=remote.getAsJsonObject("cache");
            var localSnapshot=snapshot(local,store.check(local.id()),next,store.materials(local.id()));
            boolean own=HubCloudApi.text(row,"writer","").equals(scope.substring(scope.lastIndexOf('/')+1));
            next.addProperty("pendingLocal",!own||!local.sameMaterials(remote.getAsJsonObject("placement"))||!Objects.equals(cache.get("materials"),localSnapshot.getAsJsonObject("cache").get("materials"))||HubCloudApi.number(cache,"remaining",0)!=local.remaining());
            next.addProperty("stamp",stamp(localSnapshot));store.shared(local.id(),next);return local;
        }
        String filename=HubCloudApi.text(remote,"fileName","");
        if(filename.isEmpty()||filename.contains("/")||filename.contains("\\")||!filename.toLowerCase(Locale.ROOT).endsWith(".litematic"))throw new IllegalArgumentException("同步投影文件名无效");
        Path source=root.resolve("build-sources").resolve(sha).resolve(filename).toAbsolutePath().normalize();
        for(var candidate:store.list(scope))if(candidate.sourceSha256().equals(sha)&&candidate.placement().has("schematic")&&Files.isRegularFile(Path.of(candidate.placement().get("schematic").getAsString()))){source=Path.of(candidate.placement().get("schematic").getAsString());break;}
        var placement=remote.getAsJsonObject("placement").deepCopy();placement.addProperty("schematic",source.toString());
        placement.addProperty("hash_code",UUID.nameUUIDFromBytes((scope+"/"+id).getBytes(StandardCharsets.UTF_8)).toString());
        String transform=HubCloudApi.text(remote,"transform","");if(!transform.startsWith("|"))throw new IllegalArgumentException("同步投影变换无效");
        var cache=remote.getAsJsonObject("cache").deepCopy();long remaining=HubCloudApi.number(cache,"remaining",0),confirmed=HubCloudApi.number(cache,"confirmed",0);int layer=(int)HubCloudApi.number(cache,"layer",0);
        String phase=HubCloudApi.text(remote,"phase","ready");if(phase.equals("building"))phase="paused";
        String message=HubCloudApi.flag(row,"active")?"正在由账号 "+HubCloudApi.text(row,"writerName","")+" 施工；其他工程可独立操作":"已同步 QQ 建筑缓存，可继续建造";
        var p=new BuildProjectData.Project(local==null?UUID.randomUUID().toString():local.id(),remote.get("name").getAsString(),scope,remote.get("dimension").getAsString(),
            source+transform,placement,sha,local==null?"":local.mount(),local==null?List.of():local.journals(),phase,message,confirmed,remaining,layer,false,remote.get("createdAt").getAsString(),HubCloudApi.text(row,"updatedAt",Instant.now().toString()));
        cache.addProperty("sourceSha256",sha);cache.addProperty("scope",scope);cache.addProperty("sceneKey",BuildCheckCache.sceneKey(p));cache.addProperty("sceneInvalid",false);cache.addProperty("materialsFresh",false);cache.addProperty("materialsComplete",false);cache.addProperty("summary",message);cache.addProperty("canPrepare",false);cache.addProperty("cancelled",false);cache.add("warehouseQuote",new JsonObject());cache.add("rows",new JsonArray());
        var next=link(row,owner,"");next.addProperty("stamp",stamp(snapshot(p,cache,next,HubCloudApi.array(cache,"materialItems").asList().stream().map(JsonElement::getAsString).toList())));
        store.importShared(p,cache,next);return p;
    }
}
