package dev.cloudflight.building;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import dev.cloudflight.HubCloudApi;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Small project index; detailed orders, inventory and events remain in each construction journal. */
public final class BuildProjectData {
    public enum Type {
        BUILDING("普通建筑"), MAP_ART("立体地图画");
        public final String label;
        Type(String label){this.label=label;}
        static Type read(JsonObject placement){return placement.has("buildingType")?valueOf(placement.get("buildingType").getAsString()):BUILDING;}
    }
    public enum BuildingState {
        UNSTARTED("未开始"),BUILDING("建造中"),COMPLETE("建造完成"),SHELVED("搁置中");
        private final String label;
        BuildingState(String label){this.label=label;}
        public String label(){return label;}
    }
    public record ZonePolicy(boolean materialByZones,int materialZoneCount,boolean continuousZones,int buildZoneLimit,
                             boolean buildByLayers,boolean materialByLayers) {
        // Missing flags in existing project JSON keep the original zone-based behaviour.
        public ZonePolicy(boolean materialByZones,int materialZoneCount,boolean continuousZones,int buildZoneLimit){
            this(materialByZones,materialZoneCount,continuousZones,buildZoneLimit,false,false);
        }
        public static final ZonePolicy DEFAULT=new ZonePolicy(false,4,true,0);
        public ZonePolicy {
            if(materialByZones && materialByLayers)throw new IllegalArgumentException("备料范围不能同时按层和分块");
            if(materialZoneCount<1 || materialZoneCount>256)throw new IllegalArgumentException("备料数量必须在 1–256 之间");
            if(buildZoneLimit<0 || buildZoneLimit>256)throw new IllegalArgumentException("建造限额必须在 0–256 之间（0 为不限）");
        }
        public boolean scopedMaterials(){return materialByZones||materialByLayers;}
        public String materialMode(){return materialByLayers?"layers":materialByZones?"zones":"all";}
        public boolean sameMaterialRange(ZonePolicy other){return materialMode().equals(other.materialMode()) && materialZoneCount==other.materialZoneCount;}
        public ZonePolicy withBuild(boolean layers,boolean continuous,int limit){
            return new ZonePolicy(materialByZones,materialZoneCount,continuous,limit,layers,materialByLayers);
        }
        public ZonePolicy withMaterials(boolean zones,boolean layers,int count){
            return new ZonePolicy(zones,count,continuousZones,buildZoneLimit,buildByLayers,layers);
        }
        int runQuota(){return continuousZones?buildZoneLimit:1;}
        int supplyLookahead(){return materialByLayers?8:materialByZones?Math.min(8,materialZoneCount-1):2;}
    }
    public record Project(String id, String name, String scope, String dimension, String fingerprint,
                          JsonObject placement, String sourceSha256, String mount, List<String> journals,
                          String phase, String status, long confirmed, long remaining, int layer, boolean unresolvedOrder,
                          String createdAt, String updatedAt) {
        public Project {
            if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException("工程 ID 无效");
            name=name.strip();
            if(name.isEmpty() || name.length()>48 || name.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("建筑名称需要 1–48 个字符");
            if(!scope.matches("[a-f0-9]{24}/[a-f0-9-]{36}") || dimension.isBlank() || fingerprint.isBlank()
                    || !sourceSha256.matches("[a-f0-9]{64}") || confirmed<0 || remaining<0)throw new IllegalArgumentException("工程信息无效");
            if(!mount.isEmpty())UUID.fromString(mount);
            placement=Objects.requireNonNull(placement).deepCopy();Type.read(placement);journals=List.copyOf(journals);
            if(journals.size()>512 || journals.stream().anyMatch(p->!Path.of(p).isAbsolute()))throw new IllegalArgumentException("施工记录路径无效");
            Objects.requireNonNull(phase);Objects.requireNonNull(status);Instant.parse(createdAt);Instant.parse(updatedAt);
        }
        public Type type(){return Type.read(placement);}
        public JsonObject materialRules(){
            return placement.has("materialRules")?placement.getAsJsonObject("materialRules").deepCopy():new JsonObject();
        }
        public boolean sameMaterials(JsonObject saved){
            return materialRules().equals(saved.has("materialRules")?saved.get("materialRules"):new JsonObject());
        }
        public String stateLabel(){return phase.equals("complete")&&remaining>0?"施工结束（有遗留）":buildingState().label();}
        public String journal() {return journals.isEmpty()?"":journals.getLast();}
        public BuildingState buildingState(){return switch(phase){case "ready"->BuildingState.UNSTARTED;case "complete"->BuildingState.COMPLETE;case "paused","shelved"->BuildingState.SHELVED;default->BuildingState.BUILDING;};}
        private Project withPhase(String phase,String status,String at){return new Project(id,name,scope,dimension,fingerprint,placement,sourceSha256,mount,journals,phase,status,confirmed,remaining,layer,unresolvedOrder,createdAt,at);}
        private Project recoverCompletedCount(JsonObject check){
            if(!phase.equals("complete")||!scope.equals(HubCloudApi.text(check,"scope",""))
                    ||!sourceSha256.equals(HubCloudApi.text(check,"sourceSha256",""))
                    ||!HubCloudApi.flag(check,"scanComplete")||HubCloudApi.flag(check,"sceneInvalid")||HubCloudApi.number(check,"unknown",1)!=0)return this;
            long total=HubCloudApi.number(check,"totalTargets",0);
            if(total<=remaining||total-remaining<=confirmed)return this;
            return new Project(id,name,scope,dimension,fingerprint,placement,sourceSha256,mount,journals,phase,status,total-remaining,remaining,layer,unresolvedOrder,createdAt,updatedAt);
        }
    }
    private static final class State {
        int version=1;
        boolean finalCountsAudited;
        Map<String,Project> projects=new LinkedHashMap<>();
        Map<String,String> selected=new LinkedHashMap<>();
        Map<String,Boolean> directPlacement=new LinkedHashMap<>(),autoResume=new LinkedHashMap<>(),autoReturn=new LinkedHashMap<>();
        Set<String> buildDebug=new LinkedHashSet<>();
        Map<String,BuildFeedback.Stop> interruptions=new LinkedHashMap<>();
        Map<String,JsonObject> metrics=new LinkedHashMap<>(),checks=new LinkedHashMap<>(),actions=new LinkedHashMap<>();
        Map<String,JsonObject> shared=new LinkedHashMap<>();
        Map<String,List<String>> materials=new LinkedHashMap<>();
        Map<String,Integer> startLayers=new LinkedHashMap<>();
        Map<String,ZonePolicy> zonePolicies=new LinkedHashMap<>();
        Map<String,JsonObject> continuations=new LinkedHashMap<>();
        Set<String> unstarted=new LinkedHashSet<>();
    }
    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private State state=new State();
    private String warning="";

    public BuildProjectData(Path file) {
        this.file=file;state.finalCountsAudited=true;
        if(!Files.exists(file))return;
        try {
            if(Files.size(file)>16*1024*1024)throw new IOException("工程索引过大");
            var loaded=GSON.fromJson(Files.readString(file),State.class);
            if(loaded==null || loaded.version!=1 || loaded.projects==null || loaded.selected==null || loaded.projects.size()>256)
                throw new IOException("工程索引格式错误");
            for(var e:loaded.projects.entrySet())if(e.getValue()==null || !e.getKey().equals(e.getValue().id()))throw new IOException("工程 ID 不一致");
            for(var e:loaded.selected.entrySet())if(!loaded.projects.containsKey(e.getValue()) || !loaded.projects.get(e.getValue()).scope().equals(e.getKey()))
                throw new IOException("工程选择与服务器不一致");
            if(loaded.directPlacement==null)loaded.directPlacement=new LinkedHashMap<>();
            if(loaded.directPlacement.size()>256 || loaded.directPlacement.entrySet().stream().anyMatch(e->
                    !e.getKey().matches("[a-f0-9]{24}/[a-f0-9-]{36}") || e.getValue()==null))throw new IOException("建筑协议配置无效");
            if(loaded.interruptions==null)loaded.interruptions=new LinkedHashMap<>();
            if(loaded.interruptions.size()>256 || loaded.interruptions.entrySet().stream().anyMatch(e->
                    !loaded.projects.containsKey(e.getKey()) || e.getValue()==null))throw new IOException("建筑中断记录无效");
            if(loaded.metrics==null)loaded.metrics=new LinkedHashMap<>();if(loaded.checks==null)loaded.checks=new LinkedHashMap<>();
            if(loaded.actions==null)loaded.actions=new LinkedHashMap<>();
            if(loaded.shared==null)loaded.shared=new LinkedHashMap<>();
            if(loaded.materials==null)loaded.materials=new LinkedHashMap<>();if(loaded.unstarted==null)loaded.unstarted=new LinkedHashSet<>();
            if(loaded.startLayers==null)loaded.startLayers=new LinkedHashMap<>();
            if(loaded.zonePolicies==null)loaded.zonePolicies=new LinkedHashMap<>();
            if(loaded.zonePolicies.entrySet().stream().anyMatch(entry->entry.getValue()==null || !loaded.projects.containsKey(entry.getKey())))throw new IOException("建筑分块策略无效");
            if(loaded.continuations==null)loaded.continuations=new LinkedHashMap<>();
            if(loaded.continuations.size()>256 || !loaded.projects.keySet().containsAll(loaded.continuations.keySet()) || loaded.continuations.values().stream().anyMatch(Objects::isNull))throw new IOException("自动续建配置无效");
            for(var map:List.of(loaded.metrics,loaded.checks,loaded.actions,loaded.materials,loaded.shared,loaded.startLayers))if(map.size()>256 || !loaded.projects.keySet().containsAll(map.keySet()) || map.values().stream().anyMatch(Objects::isNull))throw new IOException("建筑附加记录无效");
            if(!loaded.projects.keySet().containsAll(loaded.unstarted))throw new IOException("建筑开工状态无效");
            for(var items:loaded.materials.values())if(items.size()>16384 || items.stream().anyMatch(id->id==null || !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")))throw new IOException("建筑建材记录无效");
            if(loaded.autoResume==null)loaded.autoResume=new LinkedHashMap<>();
            if(loaded.autoReturn==null)loaded.autoReturn=new LinkedHashMap<>();
            if(loaded.buildDebug==null)loaded.buildDebug=new LinkedHashSet<>();
            if(loaded.buildDebug.size()>256 || loaded.buildDebug.stream().anyMatch(key->key==null||!key.matches("[a-f0-9]{24}/[a-f0-9-]{36}")))
                throw new IOException("施工调试设置无效");
            if(loaded.autoReturn.size()>256 || loaded.autoReturn.entrySet().stream().anyMatch(e->!e.getKey().matches("[a-f0-9]{24}/[a-f0-9-]{36}")||e.getValue()==null))
                throw new IOException("自动回存设置无效");
            if(loaded.autoResume.size()>256 || loaded.autoResume.entrySet().stream().anyMatch(e->!e.getKey().matches("[a-f0-9]{24}/[a-f0-9-]{36}")||e.getValue()==null))throw new IOException("自动续建设置无效");
            state=loaded;
            state.projects.replaceAll((id,p)->recoverPendingCounts(p));
            if(!state.finalCountsAudited){
                state.projects.replaceAll((id,p)->p.recoverCompletedCount(state.checks.get(id)));
                state.finalCountsAudited=true;
            }
            // A saved worker phase describes the last run, never an automatically resumed controller.
            state.projects.replaceAll((id,p)->p.buildingState()==BuildingState.BUILDING?p.withPhase("paused","上次施工已中断 · "+p.status(),p.updatedAt()):p);
        } catch(IOException | RuntimeException error) {warning="建筑工程记录无法读取，原文件已保留："+error.getMessage();}
    }
    // Older clients wrote an empty scan over the last verified counts when restarting a pending order.
    private Project recoverPendingCounts(Project p){
        if(!p.unresolvedOrder() || p.remaining()!=0 || p.confirmed()!=0)return p;
        var root=file.toAbsolutePath().getParent().resolve("build-runs").resolve(p.scope()).resolve("projects").resolve(p.id());
        String request="";
        for(var name:p.journals().reversed()){
            var dir=Path.of(name).normalize();
            if(!root.equals(dir.getParent()))continue;
            try{
                var path=dir.resolve("checkpoint.json");
                if(!Files.isRegularFile(path) || Files.size(path)>4*1024*1024)continue;
                var state=com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                if(!p.id().equals(HubCloudApi.text(state,"projectId","")) || !p.fingerprint().equals(HubCloudApi.text(state,"projection",""))
                        || !p.mount().equals(HubCloudApi.text(state,"mount","")) || !HubCloudApi.flag(state,"unresolvedOrder"))break;
                var order=state.getAsJsonObject("supply");String id=HubCloudApi.text(order,"requestId","");
                if(id.isEmpty() || !request.isEmpty() && !request.equals(id))break;
                request=id;
                long remaining=HubCloudApi.number(state,"remainingBlocks",0),confirmed=HubCloudApi.number(state,"confirmed",0);
                if(remaining>0 || confirmed>0)return new Project(p.id(),p.name(),p.scope(),p.dimension(),p.fingerprint(),p.placement(),
                    p.sourceSha256(),p.mount(),p.journals(),p.phase(),p.status(),confirmed,remaining,p.layer(),true,p.createdAt(),p.updatedAt());
            }catch(IOException|RuntimeException unavailable){continue;}
        }
        return p;
    }
    public String warning(){return warning;}
    public boolean autoReturn(String scope){return state.autoReturn.getOrDefault(scope,true);}
    public boolean buildDebug(String scope){return state.buildDebug.contains(scope);}
    public void buildDebug(String scope,boolean enabled)throws IOException{
        if(!scope.matches("[a-f0-9]{24}/[a-f0-9-]{36}"))throw new IllegalArgumentException("账户配置无效");
        if(buildDebug(scope)==enabled)return;
        if(enabled && state.buildDebug.size()>=256)throw new IllegalStateException("施工调试设置数量已达上限");
        if(enabled)state.buildDebug.add(scope);else state.buildDebug.remove(scope);
        try{save();}catch(IOException e){if(enabled)state.buildDebug.remove(scope);else state.buildDebug.add(scope);throw e;}
    }
    public void autoReturn(String scope,boolean enabled)throws IOException{
        if(!scope.matches("[a-f0-9]{24}/[a-f0-9-]{36}"))throw new IllegalArgumentException("账户配置无效");
        if(!enabled&&!state.autoReturn.containsKey(scope)&&state.autoReturn.size()>=256)throw new IllegalStateException("自动回存设置数量已达上限");
        var old=enabled?state.autoReturn.remove(scope):state.autoReturn.put(scope,false);
        try{save();}catch(IOException e){if(old==null)state.autoReturn.remove(scope);else state.autoReturn.put(scope,old);throw e;}
    }
    public boolean autoResume(String scope){
        var setting=state.autoResume.get(scope);
        return setting!=null?setting:list(scope).stream().anyMatch(p->dev.cloudflight.HubCloudApi.flag(continuation(p.id()),"enabled"));
    }
    public void autoResume(String scope,boolean enabled)throws IOException{
        if(!scope.matches("[a-f0-9]{24}/[a-f0-9-]{36}"))throw new IllegalArgumentException("账户配置无效");
        var old=state.autoResume.put(scope,enabled);
        try{save();}catch(IOException e){if(old==null)state.autoResume.remove(scope);else state.autoResume.put(scope,old);throw e;}
    }
    public boolean directPlacement(String scope){return Boolean.TRUE.equals(state.directPlacement.get(scope));}
    public void directPlacement(String scope,boolean enabled)throws IOException {
        if(!scope.matches("[a-f0-9]{24}/[a-f0-9-]{36}"))throw new IllegalArgumentException("建筑服务器范围无效");
        if(enabled && !state.directPlacement.containsKey(scope) && state.directPlacement.size()>=256)throw new IllegalStateException("建筑协议配置数量已达上限");
        Boolean previous=state.directPlacement.get(scope);
        if(enabled)state.directPlacement.put(scope,true);else state.directPlacement.remove(scope);
        try{save();}catch(IOException error){if(previous==null)state.directPlacement.remove(scope);else state.directPlacement.put(scope,previous);throw error;}
    }
    public Project get(String id){return state.projects.get(id);}
    public JsonObject metrics(String id){var value=state.metrics.get(id);return value==null?new JsonObject():value.deepCopy();}
    public JsonObject check(String id){var value=state.checks.get(id);return value==null?new JsonObject():value.deepCopy();}
    public JsonObject action(String id){var value=state.actions.get(id);return value==null?new JsonObject():value.deepCopy();}
    public JsonObject shared(String id){var value=state.shared.get(id);return value==null?new JsonObject():value.deepCopy();}
    public void shared(String id,JsonObject value)throws IOException {
        Objects.requireNonNull(get(id));var old=state.shared.put(id,value.deepCopy());
        try{save();}catch(IOException e){if(old==null)state.shared.remove(id);else state.shared.put(id,old);throw e;}
    }
    public void importShared(Project project,JsonObject check,JsonObject link)throws IOException {
        var id=project.id();var before=state.projects.get(id);
        if(before!=null&&!before.scope().equals(project.scope()))throw new IllegalArgumentException("同步建筑账号范围不一致");
        if(before==null&&state.projects.size()>=256)throw new IllegalStateException("本机建筑数量已达上限");
        var previousCheck=state.checks.get(id);var previousLink=state.shared.get(id);var previousItems=state.materials.get(id);
        boolean unstarted=state.unstarted.contains(id);String selected=state.selected.get(project.scope());
        state.projects.put(id,project);state.checks.put(id,check.deepCopy());state.shared.put(id,link.deepCopy());
        state.materials.put(id,HubCloudApi.array(check,"materialItems").asList().stream().map(v->v.getAsString()).toList());
        if(project.confirmed()>0)state.unstarted.remove(id);else if(before==null)state.unstarted.add(id);
        if(before==null&&selected==null)state.selected.put(project.scope(),id);
        try{save();}catch(IOException error){
            if(before==null)state.projects.remove(id);else state.projects.put(id,before);
            if(previousCheck==null)state.checks.remove(id);else state.checks.put(id,previousCheck);
            if(previousLink==null)state.shared.remove(id);else state.shared.put(id,previousLink);
            if(previousItems==null)state.materials.remove(id);else state.materials.put(id,previousItems);
            if(unstarted)state.unstarted.add(id);else state.unstarted.remove(id);if(selected==null)state.selected.remove(project.scope());else state.selected.put(project.scope(),selected);
            throw error;
        }
    }
    public void action(String id,JsonObject value)throws IOException {Objects.requireNonNull(get(id));var old=state.actions.put(id,value.deepCopy());try{save();}catch(IOException e){if(old==null)state.actions.remove(id);else state.actions.put(id,old);throw e;}}
    public void metrics(String id,JsonObject value){Objects.requireNonNull(get(id));state.metrics.put(id,value.deepCopy());}
    public void check(String id,JsonObject value){Objects.requireNonNull(get(id));state.checks.put(id,value.deepCopy());}
    public List<String> materials(String id){return state.materials.getOrDefault(id,List.of());}
    public void materials(String id,Collection<String> items){Objects.requireNonNull(get(id));state.materials.put(id,List.copyOf(items));}
    public boolean firstStart(String id){return state.unstarted.contains(id);}
    public Integer startLayer(String id){return state.startLayers.get(id);}
    public ZonePolicy zonePolicy(String id){return state.zonePolicies.getOrDefault(id,ZonePolicy.DEFAULT);}
    public void setZonePolicy(String id,ZonePolicy policy)throws IOException {
        var project=Objects.requireNonNull(get(id),"建筑工程不存在");
        if(project.type()!=Type.BUILDING)throw new IllegalStateException("只有普通建筑可以设置分块策略");
        if(HubCloudApi.flag(action(id),"pending"))throw new IllegalStateException("请先核对本工程的原合成任务");
        var previous=zonePolicy(id);
        if(previous.equals(Objects.requireNonNull(policy)))return;
        var entry=policy.equals(ZonePolicy.DEFAULT)?state.zonePolicies.remove(id):state.zonePolicies.put(id,policy);
        var check=state.checks.get(id);
        if(!previous.sameMaterialRange(policy))invalidateMaterialRange(id,check);
        try{save();}catch(IOException error){
            if(entry==null)state.zonePolicies.remove(id);else state.zonePolicies.put(id,entry);
            if(check!=null)state.checks.put(id,check);
            throw error;
        }
    }
    private void invalidateMaterialRange(String id,JsonObject check){
        if(check!=null){var stale=check.deepCopy();BuildCheckCache.invalidateMaterialRange(stale);state.checks.put(id,stale);}
    }
    public void startLayer(String id,Integer value)throws IOException {
        var project=Objects.requireNonNull(get(id),"建筑工程不存在");
        if(project.type()!=Type.BUILDING || !project.journals().isEmpty() || project.unresolvedOrder())
            throw new IllegalStateException("只能在普通建筑首次开工前设置起始层");
        if(HubCloudApi.flag(action(id),"pending"))throw new IllegalStateException("请先核对本工程的原合成任务");
        if(Objects.equals(startLayer(id),value))return;
        var old=value==null?state.startLayers.remove(id):state.startLayers.put(id,value);
        var check=state.checks.get(id);invalidateMaterialRange(id,check);
        try{save();}catch(IOException error){if(old==null)state.startLayers.remove(id);else state.startLayers.put(id,old);if(check!=null)state.checks.put(id,check);throw error;}
    }
    public JsonObject continuation(String id){var value=state.continuations.get(id);return value==null?new JsonObject():value.deepCopy();}
    public void continuation(String id,JsonObject value)throws IOException {
        Objects.requireNonNull(get(id));var old=state.continuations.put(id,value.deepCopy());
        try{save();}catch(IOException e){if(old==null)state.continuations.remove(id);else state.continuations.put(id,old);throw e;}
    }
    public void prepared(String id)throws IOException {
        Objects.requireNonNull(get(id));boolean first=state.unstarted.remove(id);
        try{save();}catch(IOException e){if(first)state.unstarted.add(id);throw e;}
    }
    public BuildFeedback.Stop interruption(String id){return state.interruptions.get(id);}
    public void interrupted(String id,BuildFeedback.Stop stop){
        Objects.requireNonNull(get(id),"建筑工程不存在");state.interruptions.put(id,Objects.requireNonNull(stop));
    }
    public Project selected(String scope){return get(state.selected.getOrDefault(scope,""));}
    public List<Project> list(String scope){return state.projects.values().stream().filter(p->p.scope().equals(scope))
        .sorted(Comparator.comparing(Project::updatedAt).reversed()).toList();}
    public Project create(String name,String scope,String dimension,String fingerprint,JsonObject placement,String sha,String mount)throws IOException {
        if(!warning.isEmpty())throw new IOException(warning);
        if(state.projects.size()>=256)throw new IllegalStateException("建筑工程数量已达上限");
        String now=Instant.now().toString();
        var p=new Project(UUID.randomUUID().toString(),name,scope,dimension,fingerprint,placement,sha,mount,List.of(),"ready","待开始",0,0,0,false,now,now);
        String previous=state.selected.get(scope);state.projects.put(p.id(),p);state.selected.put(scope,p.id());
        state.unstarted.add(p.id());
        try{save();}catch(IOException error){state.projects.remove(p.id());state.unstarted.remove(p.id());if(previous==null)state.selected.remove(scope);else state.selected.put(scope,previous);throw error;}
        return p;
    }
    public void type(String id,Type type)throws IOException {
        var p=Objects.requireNonNull(get(id));
        if(!p.journals().isEmpty() || p.unresolvedOrder() || !firstStart(id))throw new IllegalStateException("有施工记录的工程需新建工程更换类型，以保留原断点");
        var placement=p.placement().deepCopy();placement.addProperty("buildingType",type.name());
        if(type==Type.BUILDING && placement.has("localMapFile"))throw new IllegalStateException("此工程从地图画文件创建，普通建筑请绑定已放置的投影");
        if(type!=Type.BUILDING && !p.materialRules().isEmpty())throw new IllegalStateException("请先还原材料调整，再更换工程类型");
        replacePlacement(p,placement);
    }
    public void materialRules(String id,JsonObject rules)throws IOException {
        var p=Objects.requireNonNull(get(id),"建筑工程不存在");
        if(p.type()!=Type.BUILDING || p.unresolvedOrder() || HubCloudApi.flag(action(id),"pending"))
            throw new IllegalStateException("仅可修改已结清取货和合成单的普通建筑");
        if(rules.equals(p.materialRules()))return;
        var placement=p.placement().deepCopy();
        if(rules.isEmpty())placement.remove("materialRules");else placement.add("materialRules",rules.deepCopy());
        replacePlacement(p,placement);
    }
    private void replacePlacement(Project p,JsonObject placement)throws IOException {
        String id=p.id();
        var changed=new Project(id,p.name(),p.scope(),p.dimension(),p.fingerprint(),placement,p.sourceSha256(),p.mount(),p.journals(),p.phase(),p.status(),p.confirmed(),p.remaining(),p.layer(),false,p.createdAt(),Instant.now().toString());
        var previous=state.checks.remove(id);var materials=state.materials.remove(id);state.projects.put(id,changed);
        try{save();}catch(IOException error){state.projects.put(id,p);if(previous!=null)state.checks.put(id,previous);if(materials!=null)state.materials.put(id,materials);throw error;}
    }
    public void select(String id)throws IOException {
        Project p=Objects.requireNonNull(get(id),"建筑工程不存在");String previous=state.selected.put(p.scope(),id);
        try{save();}catch(IOException error){if(previous==null)state.selected.remove(p.scope());else state.selected.put(p.scope(),previous);throw error;}
    }
    public void shelve(String id)throws IOException {
        var p=Objects.requireNonNull(get(id),"建筑工程不存在");if(p.buildingState()==BuildingState.COMPLETE)throw new IllegalStateException("建筑已完成，无需搁置");
        state.projects.put(id,p.withPhase("shelved","玩家主动搁置，可继续建造",Instant.now().toString()));
        try{save();}catch(IOException error){state.projects.put(id,p);throw error;}
    }
    public void bindMount(String id,String mount)throws IOException {
        Project p=Objects.requireNonNull(get(id),"建筑工程不存在");
        if(p.unresolvedOrder())throw new IllegalStateException("当前建筑有未结清订单，不能更换乐魂");
        UUID.fromString(mount);
        var changed=new Project(p.id(),p.name(),p.scope(),p.dimension(),p.fingerprint(),p.placement(),p.sourceSha256(),
            mount,p.journals(),p.phase(),"已更换乐魂，可继续施工",p.confirmed(),p.remaining(),p.layer(),false,p.createdAt(),Instant.now().toString());
        state.projects.put(id,changed);
        try{save();}catch(IOException error){state.projects.put(id,p);throw error;}
    }
    public void update(String id,String phase,String status,long confirmed,long remaining,int layer,boolean unresolved,String mount,String journal) {
        Project p=Objects.requireNonNull(get(id),"建筑工程不存在");var logs=new ArrayList<>(p.journals());
        if(p.phase().equals("shelved")&&phase.equals("paused"))phase="shelved";
        if(!journal.isEmpty() && (logs.isEmpty() || !logs.getLast().equals(journal)))logs.add(journal);
        if(!Set.of("paused","shelved").contains(phase))state.interruptions.remove(id);
        state.projects.put(id,new Project(p.id(),p.name(),p.scope(),p.dimension(),p.fingerprint(),p.placement(),p.sourceSha256(),
            mount.isEmpty()?p.mount():mount,logs,phase,status,confirmed,remaining,layer,unresolved,p.createdAt(),Instant.now().toString()));
    }
    /** Remove the index entry, retaining a recoverable metadata archive and all construction files. */
    public void delete(String id)throws IOException {
        var p=Objects.requireNonNull(get(id),"建筑工程不存在");if(p.unresolvedOrder() || action(id).has("pending")&&action(id).get("pending").getAsBoolean())throw new IllegalStateException("原取货单或合成结果尚未结清，不能删除建筑");
        var archive=new LinkedHashMap<String,Object>();archive.put("deletedAt",Instant.now().toString());archive.put("project",p);archive.put("lastInterruption",state.interruptions.get(id));archive.put("metrics",metrics(id));archive.put("lastCheck",check(id));archive.put("materials",materials(id));archive.put("lastMaterialAction",action(id));archive.put("shared",shared(id));
        if(p.type()==Type.BUILDING)archive.put("zonePolicy",zonePolicy(id));
        Path directory=file.getParent().resolve("deleted-buildings");Files.createDirectories(directory);
        Files.writeString(directory.resolve(id+"-"+UUID.randomUUID()+".json"),GSON.toJson(archive),StandardOpenOption.CREATE_NEW);
        var selected=state.selected.get(p.scope());var stop=state.interruptions.remove(id);var stats=state.metrics.remove(id);var check=state.checks.remove(id);var action=state.actions.remove(id);var shared=state.shared.remove(id);var items=state.materials.remove(id);boolean first=state.unstarted.remove(id);var continuation=state.continuations.remove(id);var startLayer=state.startLayers.remove(id);state.projects.remove(id);
        var policy=state.zonePolicies.remove(id);
        if(id.equals(selected)){var next=list(p.scope());if(next.isEmpty())state.selected.remove(p.scope());else state.selected.put(p.scope(),next.getFirst().id());}
        try{save();}catch(IOException e){state.projects.put(id,p);if(selected!=null)state.selected.put(p.scope(),selected);if(stop!=null)state.interruptions.put(id,stop);if(stats!=null)state.metrics.put(id,stats);if(check!=null)state.checks.put(id,check);if(action!=null)state.actions.put(id,action);if(shared!=null)state.shared.put(id,shared);if(items!=null)state.materials.put(id,items);if(first)state.unstarted.add(id);if(continuation!=null)state.continuations.put(id,continuation);if(startLayer!=null)state.startLayers.put(id,startLayer);if(policy!=null)state.zonePolicies.put(id,policy);throw e;}
    }
    public void save()throws IOException {
        if(!warning.isEmpty())throw new IOException(warning);
        byte[] payload=(GSON.toJson(state)+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(payload.length>16*1024*1024)throw new IOException("工程索引过大");
        Files.createDirectories(file.getParent());Path temporary=Files.createTempFile(file.getParent(),"build-projects-",".tmp");
        try {
            Files.write(temporary,payload);
            try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException error){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
    }
}
