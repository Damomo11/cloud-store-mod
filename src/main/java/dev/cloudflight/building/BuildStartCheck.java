package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import java.time.Instant;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;

/** Bounded client-thread scan and read-only warehouse quote. Never mounts, crafts or withdraws. */
public final class BuildStartCheck {
    public record Row(String state,String name,String detail) {}
    private final BuildProjectData.Project project;
    private final String scope,owner;
    private final JsonObject cached;
    private final BuildProjectData.ZonePolicy policy;
    private final JsonObject materialScope=new JsonObject();
    private final boolean reuse;
    private boolean initialized,sceneReady;
    private final List<Row> rows=new ArrayList<>();
    private long cloudStarted;
    private GhastProjectionPlan plan;
    private BuildZoneCheckpoint zoning;
    private BuildMaterialResume materialEdit;
    private Integer startLayer;
    private AutoCloseable projection;
    private boolean done,requested,needsCraft,missingMaterials,cancelled,meRead,materialsComplete;
    private String status="正在检查开工条件";
    private Map<Item,Long> demand=Map.of(),inventory=Map.of();
    private JsonObject quote=new JsonObject();
    private JsonElement serverTask=JsonNull.INSTANCE;
    public BuildStartCheck(BuildProjectData.Project project){this(project,false);}
    public BuildStartCheck(BuildProjectData.Project project,boolean reuse){
        this.project=project;scope=BuildProjects.scope();owner=FlightClient.instance().warehouse().owner();cached=BuildProjects.data().check(project.id());
        policy=BuildProjects.zonePolicy(project.id());this.reuse=reuse&&BuildCheckCache.matchesMaterialScope(cached,policy)&&BuildCheckCache.geometry(project,cached,scope)
            &&(!BuildCheckCache.zonedMaterials(cached)||cached.has("materialStartZone"));
        materialScope.addProperty("materialScope",policy.materialMode());materialScope.addProperty("materialZoneCount",policy.materialZoneCount());
        materialScope.addProperty("materialScopeSummary",policy.materialByLayers()?"按层 · 等待核对范围":policy.materialByZones()?"按分块 · 等待核对范围":"核对整座工程总料");
        materialScope.addProperty("materialScopeZones",0);materialScope.addProperty("materialScopeTargets",0);
        if(this.reuse)for(String key:BuildCheckCache.MATERIAL_SCOPE_FIELDS)if(cached.has(key))materialScope.add(key,cached.get(key).deepCopy());
    }
    public String projectId(){return project.id();}
    public boolean done(){return done;}
    public String status(){return status;}
    public List<Row> rows(){return List.copyOf(rows);}
    public void cancel(){if(!done){cancelled=true;rows.add(new Row("提示","检测已取消","没有提交取货、合成或放置操作"));finish();}}
    private void row(boolean pass,String name,String detail){rows.add(new Row(pass?"通过":"未通过",name,detail));}
    public void tick(){
        if(done)return;
        try{
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null || !scope.equals(BuildProjects.scope()))throw new IllegalStateException("服务器或角色已变化，请重新检测");
            if(BuildProjects.data().get(project.id())==null)throw new IllegalStateException("建筑已删除，检测结束");
            if(GhastBuilder.active()&&!reuse)throw new IllegalStateException("首次现场扫描需暂停施工；缓存查询可独立进行");
            if(cloudStarted!=0 && System.currentTimeMillis()-cloudStarted>60000)throw new IllegalStateException("检测超过一分钟，尚未得到完整结果，请查看云仓状态后重试");
            if(!initialized){
                initialized=true;rows.addAll(BuildProjects.localChecks(project.id()));
                if(!project.dimension().equals(FlightClient.instance().dimension())){finish();return;}
                if(project.unresolvedOrder())rows.add(new Row("提示","原单对账","只读核算现场与材料；原取货单继续保留，核对前不下新单"));
                if(reuse){
                    var needed=new LinkedHashMap<Item,Long>();BuildMaterialPlan.counts(cached.getAsJsonObject("materials")).forEach((id,n)->needed.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id)),n));demand=needed;sceneReady=true;
                    rows.add(new Row("通过","投影绑定","复用已核算的工程绑定；实际开工会恢复并核对"));
                    rows.add(new Row("提示","完整现场核算",cached.has("unverifiedZones")?"分区施工模式 · 复用已核对的备料范围；各区仍须到场核对":"复用上次核算 · "+HubCloudApi.text(cached,"scanAt",HubCloudApi.text(cached,"at",""))));
                    supportWarning(HubCloudApi.number(cached,"unsupportedSource",0));
                }else{
                    projection=BuildProjects.restoreForCheck(project.id());startLayer=BuildProjects.data().startLayer(project.id());
                    if(policy.scopedMaterials())readMaterialCheckpoint();
                    plan=new GhastProjectionPlan(project,null,zoning!=null||policy.buildByLayers()||policy.materialByLayers(),startLayer);
                    if(plan.zoned()&&!policy.scopedMaterials()&&!project.phase().equals("complete"))readMaterialCheckpoint();
                    if(materialEdit!=null)materialEdit.begin(plan);
                    if(!plan.zoned())plan.materialLedger=BuildProjects.materialLedger(project);
                    rows.add(new Row("通过","投影绑定","按工程位置临时核算，结束后恢复原投影状态"));
                }
            }
            if(!sceneReady){
                if(!plan.done()){plan.tick();status=plan.progress();if(!plan.done())return;}
                if(materialEdit!=null)zoning=materialEdit.finish(plan).checkpoint();
                var legacy=materialEdit==null?BuildProjects.legacyZoneResume(project,plan,zoning):null;
                if(legacy!=null){zoning=legacy.checkpoint();materialScope.addProperty("legacyResumeLayer",zoning.layer());}
                if(zoning!=null)try{
                    zoning.checkOrder(plan);
                    if(zoning.verified()<0 || zoning.verified()>plan.targetsFrom(zoning.start(plan)))throw BuildZoneCheckpoint.invalid("已确认格数超出投影范围");
                }catch(IllegalStateException error){invalidMaterialCheckpoint(error);zoning=null;}
                if(plan.zoned()){plan.materialScope(zoning,project.phase().equals("complete"));materialScope.addProperty("zoneObserved",true);}
                BuildProjects.recordMaterials(project.id(),plan);
                row(plan.zoned() || plan.unknown()==0&&plan.unknownCost()==0,"完整现场核算",plan.zoned()?plan.zoningSummary():plan.progress()+(plan.map!=null?" · 按接下来 128 列核对备料":" · "+plan.omissions()));
                supportWarning(plan.unsupportedSource());
                if(policy.scopedMaterials()){
                    var slice=plan.materialSlice(policy.materialZoneCount(),startLayer,zoning,policy.materialByLayers());
                    if(!plan.zoned()){materialScope.addProperty("materialScope","all");materialScope.addProperty("materialScopeFallback",true);}
                    materialScope.addProperty("materialStartZone",slice.startZone());
                    materialScope.addProperty("materialScopeSummary",slice.summary());materialScope.addProperty("materialScopeZones",slice.selectedZones());
                    materialScope.addProperty("materialScopeTargets",slice.scopedTargets());demand=slice.demand();
                }else{
                    demand=plan.previewDemand();
                    if(plan.zoned())materialScope.addProperty("materialScopeSummary",plan.zoningSummary());
                    materialScope.addProperty("materialScopeTargets",plan.zoned()?plan.targetsFrom(zoning==null?plan.scopeStart():zoning.start(plan)):plan.totalTargets());
                }
                sceneReady=true;
                rows.removeIf(r->r.name().equals("建材空间"));int slots=(BuildProjects.data().firstStart(project.id())?GhastInventory.emptySlots():GhastInventory.workingSlots(plan.buildItems())),required=GhastMaterialWindow.startSlots(plan.buildItems().size());row(project.unresolvedOrder()||slots>=required,"建材空间",slots+" / "+required+" 格");
            }
            if(cloudStarted==0)cloudStarted=System.currentTimeMillis();
            if(requested)return;requested=true;
            if(FlightClient.instance().warehouse().busy()){requested=false;status="等待云仓当前请求结束，再完成检测";return;}
            if(!meRead){
                var cloud=FlightClient.instance().warehouse();if(!cloud.loggedIn()){row(false,"云仓连接","尚未登录云仓，不能确认在线状态");finish();return;}
                status="核对云仓在线状态与当前任务";
                cloud.buildingRequest("/api/me",null,result->{if(done)return;meRead=true;requested=false;row(true,"云仓连接","已收到云仓在线状态与本人任务查询结果");serverTask=result.has("active")?result.get("active").deepCopy():JsonNull.INSTANCE;if(!serverTask.isJsonNull())rows.add(new Row("提示","云仓当前任务","当前已有任务，合成和施工前仍需等待或核对"));},reason->{if(!done){row(false,"云仓连接",reason);finish();}});return;
            }
            if(project.unresolvedOrder())rows.add(new Row("提示","原取货单","继续时先在原乐魂背顶核对原单，本次仅预览材料，不新取货"));
            inventory=GhastInventory.counts(false);
            if(BuildProjects.materialInventoryReserved(project.id()))inventory=Map.of();
            var cloud=FlightClient.instance().warehouse();if(!cloud.loggedIn() || !owner.equals(cloud.owner())){row(false,"云仓材料","云仓未登录或所选仓库变化，请重新选择默认仓库后检测");finish();return;}
            JsonObject body=BuildMaterialWork.request(GhastSupply.ids(demand),GhastSupply.ids(inventory),cloud);
            if(body.getAsJsonArray("items").isEmpty()){materialsComplete=true;row(true,"云仓材料","现有随身材料已覆盖剩余需求，或建筑已完成");finish();return;}
            status="正在只读查询云仓材料缺口";
            cloud.buildingRequest("/api/inventory/query",body,result->{
                if(done)return;
                try{
                    if(!scope.equals(BuildProjects.scope()) || !owner.equals(cloud.owner()))throw new IllegalStateException("检测期间服务器或仓库发生变化，请重新检测");
                    quote=result.deepCopy();
                    if(!GhastQuote.current(HubCloudApi.array(result,"requests"),GhastSupply.ids(demand),GhastSupply.ids(inventory)))throw new IllegalStateException("云仓材料预览与当前需求不一致，请重新检测");
                    needsCraft=nonempty(result.get("shortages"))||nonempty(result.get("shortage"));
                    var materials=BuildMaterialPlan.parse(GhastSupply.ids(demand),BuildProjects.materialInventory(project.id()),quote);
                    needsCraft=materials.stream().anyMatch(r->r.missing()>0&&r.craftable(owner));
                    missingMaterials=materials.stream().anyMatch(r->r.missing()>0);
                    materialsComplete=true;
                    boolean unavailable=materials.stream().anyMatch(r->r.missing()>0&&!r.craftable(owner));
                    rows.add(new Row(missingMaterials?"提示":"通过","云仓材料",unavailable?"缺料警告：允许先施工，实际用料不足且无法补齐时暂停；可在材料页查看缺口或提醒补货":needsCraft?"缺料警告：施工时按当前路线合成和补货，实际用料不足时暂停":"云仓预览可覆盖当前缺口；取货前仍会再次核对"));finish();
                }catch(Exception e){fail(e);}
            },reason->{if(!done){row(false,"云仓材料",reason);finish();}});
        }catch(Exception e){fail(e);}
    }
    private static boolean nonempty(JsonElement value){return value!=null&&!value.isJsonNull()&&(value.isJsonArray()? !value.getAsJsonArray().isEmpty():value.isJsonObject()?!value.getAsJsonObject().isEmpty():true);}
    private void readMaterialCheckpoint(){
        try{
            var saved=BuildProjects.materialZoning(project);
            if(saved!=null){zoning=saved.checkpoint();materialEdit=saved.edit();}
        }catch(Exception error){invalidMaterialCheckpoint(error);}
    }
    private void invalidMaterialCheckpoint(Exception error){rows.add(new Row("提示","备料范围","未采用分区断点，按起始层预览；施工存档未改动 · "+FlightClient.message(error)));}
    private void supportWarning(long count){if(count>0)rows.add(new Row("提示","原图支撑",count+" 格在原图中也缺少支撑，可能需要现场基础或前置支撑；仍保留为待完成，不会忽略验收"));}
    private void fail(Exception e){row(false,"检测中断",FlightClient.message(e));finish();}
    private void finish(){
        if(projection!=null){try{projection.close();}catch(Exception e){row(false,"投影状态恢复",FlightClient.message(e));}finally{projection=null;}}
        for(String blocker:BuildProjects.blockersFor(project.id(),false))if(rows.stream().noneMatch(r->r.detail().equals(blocker)))rows.add(new Row("未通过","结束前复核",blocker));
        done=true;boolean failed=rows.stream().anyMatch(r->r.state().equals("未通过"));status=cancelled?"检测已取消，结果未完成":failed?"检测未通过，请处理未通过项目":project.unresolvedOrder()?"基础条件已核对，原取货单需先对账":missingMaterials?"开工条件通过，有缺料警告；实际用料不足时暂停":"开工条件检测通过";
        var result=new JsonObject();result.addProperty("at",Instant.now().toString());result.addProperty("materialsQueriedAt",Instant.now().toString());result.addProperty("materialsComplete",materialsComplete&&!cancelled);result.addProperty("materialsFresh",materialsComplete&&!cancelled);result.addProperty("sceneKey",BuildCheckCache.sceneKey(project));result.addProperty("scanAt",reuse?HubCloudApi.text(cached,"scanAt",HubCloudApi.text(cached,"at","")):Instant.now().toString());result.addProperty("scanComplete",sceneReady);result.addProperty("summary",status);result.addProperty("canPrepare",!failed&&!cancelled);result.addProperty("cancelled",cancelled);result.addProperty("materialsNeedCraft",needsCraft);result.addProperty("withdrawalsSubmitted",0);result.addProperty("craftsSubmitted",0);result.add("rows",new Gson().toJsonTree(rows));result.add("warehouseQuote",quote);result.add("serverTask",serverTask);result.addProperty("sourceSha256",project.sourceSha256());result.addProperty("owner",owner);result.addProperty("scope",scope);result.add("inventoryBaseline",new Gson().toJsonTree(GhastSupply.ids(inventory)));
        materialScope.entrySet().forEach(entry->result.add(entry.getKey(),entry.getValue()));
        if(sceneReady){
            if(reuse){for(String key:List.of("totalTargets","remaining","unknown","unknownCost","unsupportedSource","unverifiedZones"))if(cached.has(key))result.add(key,cached.get(key).deepCopy());}
            else if(plan!=null&&plan.done()){
                long total=plan.zoned()?plan.targetsFrom(zoning==null?plan.scopeStart():zoning.start(plan)):plan.totalTargets();
                long remaining=plan.map!=null?plan.map.remaining():plan.targets().values().stream().mapToLong(Map::size).sum();
                if(plan.zoned())remaining=plan.preflightRemaining();
                result.addProperty("totalTargets",total);result.addProperty("remaining",remaining);
                result.addProperty("unknown",plan.unknown());result.addProperty("unknownCost",plan.unknownCost());result.addProperty("unsupportedSource",plan.unsupportedSource());
                if(plan.zoned())result.addProperty("unverifiedZones",plan.preflightUnverifiedZones());
            }
            result.add("materials",new Gson().toJsonTree(GhastSupply.ids(demand)));
        }
        try{BuildProjects.checked(project,result);if(!GhastBuilder.active())FlightClient.instance().warehouse().buildingStopped();}finally{plan=null;}
    }
}
