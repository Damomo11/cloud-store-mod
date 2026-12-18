package dev.cloudflight.building;

import com.google.gson.*;
import java.util.concurrent.*;
import dev.cloudflight.FlightClient;
import dev.cloudflight.HubCloudApi;
import java.time.Instant;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.io.IOException;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/** Associates one running controller with a persistent building, independently of UI selection. */
public final class BuildProjects {
    private static BuildProjectData data;
    private static String runningId="",problem="";
    private static boolean installed,dirty;
    private static long nextSave;
    private static Path storageRoot;
    private static final ExecutorService readers=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"tsl-building-history");t.setDaemon(true);return t;});
    private static final ExecutorService logger=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"tsl-building-project-log");t.setDaemon(true);return t;});
    private static final Set<String> loading=new HashSet<>(),exporting=new HashSet<>();
    private static final Map<String,String> historyStatus=new HashMap<>();
    private static final Map<String,String> logProblems=new HashMap<>();
    private static final Map<String,List<JsonObject>> recent=new HashMap<>();
    private static final Map<String,Long> lastRead=new HashMap<>();
    private static BuildStartCheck checkJob;
    private static BuildMaterialWork materialWork;
    private static long materialReceiptSequence;
    private static String materialReconcileRequest="";
    private static Path root(){return storageRoot==null?FabricLoader.getInstance().getConfigDir().resolve("flight-console"):storageRoot;}
    static Path projectRoot(BuildProjectData.Project p){return root().resolve("build-runs").resolve(p.scope()).resolve("projects").resolve(p.id());}
    private BuildProjects() {}
    public static boolean supported(){return dev.cloudflight.compat.PrinterCapabilities.buildingSupported();}
    public static BuildProjectData data(){
        if(data==null)data=new BuildProjectData(root().resolve("build-projects.json"));
        return data;
    }
    public static String warning(){if(!problem.isEmpty())return problem;var p=selected();return p!=null&&logProblems.containsKey(p.id())?logProblems.get(p.id()):data().warning();}
    public static void install(){
        if(installed)return;installed=true;
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(dirty && System.currentTimeMillis()>=nextSave)flush();
            if(checkJob!=null)checkJob.tick();
            if(materialWork!=null)materialWork.tick();
            observeMaterialReceipts();
            BuildAutoResume.tick(mc);
            if(!problem.isEmpty() && GhastBuilder.active())GhastBuilder.pause(problem);
        });
    }
    public static String scope(){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)throw new IllegalStateException("请先进入建筑所在服务器");
        return FlightClient.instance().serverScope()+"/"+mc.player.getUUID();
    }
    public static List<BuildProjectData.Project> list(){return data().list(scope());}
    public static BuildProjectData.Project selected(){
        return Minecraft.getInstance().player==null || Minecraft.getInstance().level==null?null:data().selected(scope());
    }
    public static BuildProjectData.Project running(){return data().get(runningId);}
    public static BuildProjectData.ZonePolicy zonePolicy(String id){
        var project=data().get(id);
        return project!=null&&project.type()==BuildProjectData.Type.BUILDING?data().zonePolicy(id):BuildProjectData.ZonePolicy.DEFAULT;
    }
    public static boolean canSetZonePolicy(String id){
        var project=data().get(id);
        return project!=null&&project.type()==BuildProjectData.Type.BUILDING&&!GhastBuilder.active()&&!materialBusy()&&!syncStarting(id)
            &&FlightClient.instance().warehouse().craftPending().isEmpty()&&data().list(project.scope()).stream().noneMatch(other->materialPending(other.id()));
    }
    public static void setZonePolicy(String id,BuildProjectData.ZonePolicy policy)throws IOException {
        var project=data().get(id);
        if(project==null || project.type()!=BuildProjectData.Type.BUILDING || !project.scope().equals(scope()))
            throw new IllegalStateException("只能设置当前服务器的普通建筑施工策略");
        if(!canSetZonePolicy(id))throw new IllegalStateException("请先暂停施工、结束开工确认并核对合成任务，再修改施工策略");
        if(!zonePolicy(id).sameMaterialRange(policy))cancelProjectCheck(id);
        data().setZonePolicy(id,policy);
    }
    public static String materialEditBlocker(String id){
        var p=data().get(id);
        if(p==null||p.type()!=BuildProjectData.Type.BUILDING)return "仅普通建筑可调整材料";
        if(!p.scope().equals(scope())||selected()==null||!id.equals(selected().id()))return "当前工程已变化，请重新选择";
        if(GhastBuilder.active()||syncStarting(id))return "请先暂停施工再调整材料";
        if(checkJob!=null&&!checkJob.done())return "请等待材料检查结束";
        if(materialBusy()||materialPending(id))return "请先结束并核对合成任务";
        if(p.unresolvedOrder()||id.equals(runningId)&&GhastBuilder.pendingOrder())return "请先继续自动建造，系统会自动检查原取货单";
        var link=data().shared(id);
        if(HubCloudApi.flag(link,"pendingLocal")||HubCloudApi.flag(link,"deleted"))return "请先完成建筑同步";
        if(HubCloudApi.flag(link,"active")&&HubCloudApi.number(link,"leaseUntil",0)>System.currentTimeMillis()/1000
                && !p.scope().endsWith("/"+HubCloudApi.text(link,"writer","")))return "该建筑由其他账号施工中";
        return "";
    }
    public static void changeMaterial(String id,String source,String target,JsonObject expected)throws Exception {
        String blocker=materialEditBlocker(id);
        if(!blocker.isEmpty())throw new IllegalStateException(blocker);
        var p=data().get(id);
        if(!p.materialRules().equals(expected))throw new IllegalStateException("材料调整已变化，请重新打开");
        if(pending(p))throw new IllegalStateException("请先继续自动建造，系统会自动检查原取货单");
        if(target!=null && materialRows(id).stream().noneMatch(row->row.itemId().equals(source)))
            throw new IllegalStateException("清单已变化，请重新选择材料");
        var rules=BuildMaterialRules.change(expected,source,target);
        data().materialRules(id,rules);
        GhastBuilder.sharedSceneChanged(id);
        log(data().get(id),"material_rules_changed","已更新施工材料，重新核算现场",Map.of("before",expected,"after",rules));
        synchronize();
        ensureMaterials(id);
    }
    private static void cancelProjectCheck(String id){if(checkJob!=null&&checkJob.projectId().equals(id))cancelCheck();}
    public static void setStartLayer(String id,Integer height)throws Exception {
        var project=data().get(id);
        if(project==null || !project.scope().equals(scope()) || project.type()!=BuildProjectData.Type.BUILDING
                || !project.journals().isEmpty() || project.unresolvedOrder() || GhastBuilder.active() || syncStarting(id))
            throw new IllegalStateException("只能在当前服务器的普通建筑首次开工前设置起始层");
        if(!canSetZonePolicy(id))throw new IllegalStateException("请先结束合成并核对回执，再修改起始层");
        if(height!=null){
            var placement=SchematicPlacement.fromJson(enabledPlacement(project.placement()));
            if(placement==null || !project.fingerprint().equals(GhastProjectionPlan.fingerprint(placement)))
                throw new IllegalStateException("无法读取工程投影的楼层范围");
            var bounds=new BuildZoneGrid(List.copyOf(GhastProjectionPlan.bounds(placement).values()),chunk->true).bounds();
            if(height<bounds.minY || height>=bounds.maxY)throw new IllegalArgumentException("起始层必须在投影的 Y"+(int)bounds.minY+"–"+((int)bounds.maxY-1)+" 内");
        }
        if(!Objects.equals(data().startLayer(id),height))cancelProjectCheck(id);
        data().startLayer(id,height);
    }
    public static void interrupted(BuildFeedback.Stop stop){
        if(running()==null)return;
        data().interrupted(runningId,stop);dirty=true;flush();
    }
    /** Immediate conditions are rechecked at start; projection/material scanning is available through the check button. */
    public static List<String> blockers(){var p=selected();return blockersFor(p==null?"":p.id(),false);}
    static List<String> blockers(boolean restoringOnBoundBack){var p=running()==null?selected():running();return blockersFor(p==null?"":p.id(),restoringOnBoundBack);}
    public static List<String> blockersFor(String id,boolean restoringOnBoundBack){
        var result=new ArrayList<String>();var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)return List.of("请先进入建筑所在服务器");
        if(!warning().isEmpty())result.add(warning());
        var p=data().get(id);var gear=GhastEquipment.read(mc.player);
        if(p==null)return List.of("请先从已放置的投影中创建建筑");
        if(materialBusy())result.add("正在核对或合成建材，请在原料查询页查看进度");
        for(var other:list())if(materialPending(other.id()))result.add("建筑“"+other.name()+"”有合成结果待核对，请先到原料查询页处理");
        if(!p.dimension().equals(FlightClient.instance().dimension()))result.add("请进入建筑所在维度："+p.dimension());
        boolean pending=p.unresolvedOrder();
        boolean back=(pending||restoringOnBoundBack) && gear.onBack() && p.mount().equals(String.valueOf(gear.mount()));
        if(!gear.driver() && !back)result.add("请坐进符合要求的乐魂驾驶位");
        if(pending && !p.mount().equals(String.valueOf(gear.mount())))result.add("原取货单未结清，请先回原乐魂核对");
        if(!gear.harness())result.add("挽具需要安宁 I 与稚形 III");
        if(!gear.chest())result.add("胸甲或鞘翅需要延展 IV");
        if(mc.player.blockInteractionRange()<6.49)result.add("当前方块交互距离未达到 6.5 格，请核对延展装备是否生效");
        if(mc.player.getHealth()<10)result.add("角色生命值过低，请先恢复");
        if(mc.player.isInWall())result.add("角色头部已与方块重叠，请先移至净空位置");
        if(mc.player.getFoodData().getFoodLevel()<=6)result.add("角色需要先补充食物");
        if(mc.player.getVehicle() instanceof net.minecraft.world.entity.animal.happyghast.HappyGhast g){
            if(!g.isAlive() || g.getHealth()<=0 || g.isOnFire() || g.isInWall())result.add("当前乐魂状态不安全，请先排除伤害来源");
            if(!g.isNoAi())result.add("当前乐魂仍有 AI，未满足本服稳定施工条件");
            if(g.getBoundingBox().getXsize()>2.1 || g.getBoundingBox().getZsize()>2.1)result.add("当前乐魂尚未缩小，请核对稚形 III 是否生效");
        }
        if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())result.add("请放回鼠标上的物品并关闭容器");
        var app=FlightClient.instance();var cloud=app.warehouse();
        if(app.flying() || app.repairing())result.add("请先停止自动飞行或修装备");
        if(!cloud.loggedIn())result.add("请先登录云仓");
        else if(cloud.owner().isBlank() || !cloud.owner().equals(cloud.defaultOwner()))result.add("请在云仓选择并设定本次默认仓库");
        if(!cloud.craftPending().isEmpty())result.add("云仓仍在等待合成回执，请先核对原任务");
        if(!pending){
            var items=data().materials(p.id());
            if(data().firstStart(p.id()) || !items.isEmpty()){
                int capacity=(data().firstStart(p.id())?GhastInventory.emptySlots():GhastInventory.workingSlots(materialItems(p)));
                int required=GhastMaterialWindow.startSlots(materialItems(p).size());
                if(capacity<required)result.add((data().firstStart(p.id())?"首次开工至少需要 "+required+" 个空格":"恢复施工至少需要 "+required+" 格空位或散装工程建材空间")+"，当前 "+capacity+" 格");
            }
        }
        return List.copyOf(result);
    }
    private static Set<net.minecraft.world.item.Item> materialItems(BuildProjectData.Project p){
        var result=new LinkedHashSet<net.minecraft.world.item.Item>();for(String id:data().materials(p.id()))result.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id)));return result;
    }
    public static List<BuildStartCheck.Row> localChecks(String id){
        var p=data().get(id);var mc=Minecraft.getInstance();if(p==null||mc.player==null||mc.level==null)return List.of(new BuildStartCheck.Row("未通过","服务器与维度","请先进入建筑所在服务器"));
        var rows=new ArrayList<BuildStartCheck.Row>();var gear=GhastEquipment.read(mc.player);var cloud=FlightClient.instance().warehouse();
        condition(rows,p.scope().equals(scope())&&p.dimension().equals(FlightClient.instance().dimension()),"服务器与维度",p.dimension());
        condition(rows,gear.driver()||p.unresolvedOrder()&&gear.onBack()&&p.mount().equals(String.valueOf(gear.mount())),"乐魂位置",gear.pose());
        condition(rows,gear.harness(),"挽具附魔","安宁 I · 稚形 III");condition(rows,gear.chest(),"胸部装备","延展 IV 胸甲或鞘翅");condition(rows,mc.player.blockInteractionRange()>=6.49,"实际交互距离",String.format(Locale.ROOT,"%.2f / 6.50 格",mc.player.blockInteractionRange()));
        if(mc.player.getVehicle() instanceof net.minecraft.world.entity.animal.happyghast.HappyGhast g){
            condition(rows,g.isNoAi(),"乐魂稳定状态","乐魂 AI 已关闭");
            var box=g.getBoundingBox();
            condition(rows,box.getXsize()<=2.1&&box.getZsize()<=2.1,"乐魂体型",
                String.format(Locale.ROOT,"背顶 %.2f × %.2f 格 · 高 %.2f 格",box.getXsize(),box.getZsize(),box.getYsize()));
            condition(rows,g.isAlive()&&!g.isOnFire()&&!g.isInWall(),"乐魂安全","生命值 "+g.getHealth()+" / "+g.getMaxHealth());
        }
        condition(rows,mc.player.getHealth()>=10&&mc.player.getFoodData().getFoodLevel()>6&&!mc.player.isInWall(),"角色安全","生命值 "+mc.player.getHealth()+" · 饥饿值 "+mc.player.getFoodData().getFoodLevel()+(mc.player.isInWall()?" · 头部与方块重叠":""));condition(rows,mc.player.containerMenu==mc.player.inventoryMenu&&mc.player.containerMenu.getCarried().isEmpty(),"背包窗口与光标","关闭容器，鼠标上无物品");
        int slots=(data().firstStart(id)?GhastInventory.emptySlots():GhastInventory.workingSlots(materialItems(p))),required=GhastMaterialWindow.startSlots(materialItems(p).size());condition(rows,p.unresolvedOrder()||slots>=required,"建材空间",slots+" / "+required+" 格 · "+(data().firstStart(id)?"首次需空格":"恢复计入散装建材，盒子不计入"));
        condition(rows,cloud.loggedIn(),"云仓登录",cloud.loggedIn()?"已登录":"请登录云仓");condition(rows,!cloud.owner().isBlank()&&cloud.owner().equals(cloud.defaultOwner()),"默认仓库","使用当前默认仓库");condition(rows,!FlightClient.instance().flying()&&!FlightClient.instance().repairing(),"其他自动任务","飞行和修装备已停止");condition(rows,cloud.craftPending().isEmpty(),"云仓合成回执","原合成回执已核对");return List.copyOf(rows);
    }
    private static void condition(List<BuildStartCheck.Row> rows,boolean pass,String name,String detail){rows.add(new BuildStartCheck.Row(pass?"通过":"未通过",name,detail));}
    public static List<BuildStartCheck.Row> checkRows(String id){
        var rows=new ArrayList<>(localChecks(id));var names=new HashSet<String>();for(var row:rows)names.add(row.name());names.addAll(Set.of("开工条件","结束前复核","建材空间","随身建材已更新"));
        var job=checking();var saved=data().check(id);var remote=job!=null&&job.projectId().equals(id)?job.rows():HubCloudApi.array(saved,"rows").asList().stream().map(v->{var r=v.getAsJsonObject();return new BuildStartCheck.Row(HubCloudApi.text(r,"state","提示"),HubCloudApi.text(r,"name",""),HubCloudApi.text(r,"detail",""));}).toList();
        for(var row:remote)if(!names.contains(row.name())&&!row.name().equals("云仓材料"))rows.add(row);
        if(saved.has("materialsComplete")&&saved.get("materialsComplete").getAsBoolean()){
            var materials=materialRows(id);boolean missing=materials.stream().anyMatch(r->r.missing()>0&&!r.craftable(FlightClient.instance().warehouse().owner()));long craft=materials.stream().filter(r->r.missing()>0&&r.craftable(FlightClient.instance().warehouse().owner())).count();
            boolean current=BuildCheckCache.stock(saved,scope(),FlightClient.instance().warehouse().owner(),zonePolicy(id))&&reusableCheck(id);
            rows.add(new BuildStartCheck.Row(!current||missing||craft>0?"提示":"通过","云仓材料",!current?"显示上次结果；请刷新材料核对当前仓库与现场":missing?"缺料警告：允许先施工，实际用料不足且无法补齐时暂停":craft>0?craft+" 类缺料可合成，施工时按当前路线备料":"当前随身材料与上次云仓分配可覆盖需求"));
        }return List.copyOf(rows);
    }
    public static void recordMaterials(GhastProjectionPlan plan){
        var p=Objects.requireNonNull(GhastBuilder.active()?running():selected());recordMaterials(p.id(),plan);
    }
    public static void recordMaterials(String id,GhastProjectionPlan plan){data().materials(id,plan.buildItems().stream().map(i->net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).toString()).toList());dirty=true;}
    public static void requireCapacity(GhastProjectionPlan plan)throws Exception {
        var p=Objects.requireNonNull(GhastBuilder.active()?running():selected());recordMaterials(p.id(),plan);
        int capacity=(data().firstStart(p.id())?GhastInventory.emptySlots():GhastInventory.workingSlots(plan.buildItems()));
        int required=GhastMaterialWindow.startSlots(plan.buildItems().size());
        if(capacity<required)throw new IllegalStateException((data().firstStart(p.id())?"首次开工至少预留 "+required+" 个空格":"恢复施工至少预留 "+required+" 格空位或散装工程建材空间")+"，当前 "+capacity+" 格");
        data().prepared(p.id());
    }
    public static String diagnostics()throws Exception {
        var mc=Minecraft.getInstance();var p=Objects.requireNonNull(selected(),"请先选择建筑");
        var report=new LinkedHashMap<String,Object>();
        report.put("recordedAt",java.time.Instant.now().toString());
        report.put("version",FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString());
        report.put("project",p);report.put("lastInterruption",data().interruption(p.id()));report.put("checks",blockers());
        report.put("lastFullCheck",data().check(p.id()));report.put("statistics",data().metrics(p.id()));report.put("lastMaterialAction",data().action(p.id()));
        report.put("active",GhastBuilder.active());report.put("equipment",GhastEquipment.read(mc.player));
        report.put("position",List.of(mc.player.getX(),mc.player.getY(),mc.player.getZ()));report.put("health",mc.player.getHealth());
        var cloud=FlightClient.instance().warehouse();report.put("warehouseStatus",cloud.status());report.put("warehouseLoggedIn",cloud.loggedIn());
        var saved=p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        if(saved!=null)for(String key:List.of("unresolvedOrder","supply","supplyAnchor","deferredWork"))if(saved.has(key))report.put(key,saved.get(key));
        return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report);
    }
    public static void select(String id)throws IOException {
        var p=data().get(id);
        if(p==null || !p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        data().select(id);
    }
    public static List<SchematicPlacement> placements(){return List.copyOf(DataManager.getSchematicPlacementManager().getAllSchematicsPlacements());}
    public static BuildProjectData.Project create(String name)throws Exception {
        var choice=DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();if(choice==null)throw new IllegalStateException("请先选择一个已放置的投影");return create(name,choice);
    }
    public static BuildProjectData.Project create(String name,SchematicPlacement choice)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先按 Esc 暂停当前建筑");
        if(materialBusy())throw new IllegalStateException("请先等待或停止当前合成队列");
        if(!placements().contains(choice))throw new IllegalStateException("所选投影已被移除，请重新选择");
        return capture(name,choice);
    }
    public static void setType(String id,BuildProjectData.Type type)throws Exception {
        var p=Objects.requireNonNull(selected());
        if(!id.equals(p.id()) || GhastBuilder.active() || materialBusy() || materialPending(id) || pending(p) || checkJob!=null&&!checkJob.done())
            throw new IllegalStateException("请先结束检测、施工并核对原单");
        data().type(id,type);
    }
    public static String suggestedMapOrigin(){
        var player=Minecraft.getInstance().player;return player==null?"":player.blockPosition().toShortString();
    }
    public static BuildProjectData.Project createMap(String name,Path file,int x,int y,int z,String rotation,String mirror)throws Exception {
        if(GhastBuilder.active() || materialBusy() || checkJob!=null&&!checkJob.done())throw new IllegalStateException("请先结束当前施工或检测");
        if(!Files.isRegularFile(file)||!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".litematic"))throw new IllegalArgumentException("请选择本地 .litematic 文件");
        if(Math.abs((long)x)>30_000_000 || Math.abs((long)z)>30_000_000 || Math.abs((long)y)>8192)throw new IllegalArgumentException("建筑原点超出世界坐标范围");
        var json=new JsonObject();json.addProperty("rotation",net.minecraft.world.level.block.Rotation.valueOf(rotation).name());json.addProperty("mirror",net.minecraft.world.level.block.Mirror.valueOf(mirror).name());
        json.add("origin",new Gson().toJsonTree(List.of(x,y,z)));json.addProperty("buildingType",BuildProjectData.Type.MAP_ART.name());json.addProperty("localMapFile",true);
        String sha=hash(file);Path copy=sourceCopy(file,sha);
        json.addProperty("schematic",copy.toString());String fingerprint=copy+"|"+json.get("origin")+"|"+rotation+"|"+mirror;
        if(list().stream().anyMatch(p->p.fingerprint().equals(fingerprint)))throw new IllegalStateException("此位置已绑定同一地图画");
        return data().create(name.isBlank()?file.getFileName().toString().replaceFirst("(?i)[.]litematic$",""):name,scope(),FlightClient.instance().dimension(),fingerprint,json,sha,"");
    }
    private static BuildProjectData.Project capture(String name)throws Exception {return capture(name,DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement());}
    private static BuildProjectData.Project capture(String name,SchematicPlacement placement)throws Exception {
        if(placement==null)throw new IllegalStateException("请从已放置的投影中选择一个");Path file=placement.getSchematicFile();
        if(file==null || !Files.isRegularFile(file))throw new IllegalStateException("所选投影没有可读取的源文件");
        if(placement.getEnabledRelativeSubRegionPlacements().isEmpty())throw new IllegalStateException("所选投影没有已启用的子区域，请先启用要施工的区域");
        String sha=hash(file);Path copy=sourceCopy(file,sha);
        var json=enabledPlacement(placement.toJson());json.addProperty("schematic",copy.toAbsolutePath().toString());
        String fingerprint=GhastProjectionPlan.fingerprint(placement);fingerprint=copy.toAbsolutePath()+fingerprint.substring(fingerprint.indexOf('|'));
        for(var existing:list())if(existing.fingerprint().equals(fingerprint))throw new IllegalStateException("这个投影已绑定建筑“"+existing.name()+"”，请直接选择该工程");
        var project=data().create(name.isBlank()?placement.getName():name,scope(),FlightClient.instance().dimension(),fingerprint,json,sha,"");
        log(project,"project_created","已创建建筑并保存投影副本",Map.of("originalFile",file.toString(),"sourceSha256",sha));return project;
    }
    private static Path sourceCopy(Path file,String sha)throws Exception {
        Path copy=root().resolve("build-sources").resolve(sha).resolve(file.getFileName());Files.createDirectories(copy.getParent());
        if(!Files.exists(copy)){Path temporary=Files.createTempFile(copy.getParent(),"source-",".tmp");try{Files.copy(file,temporary,StandardCopyOption.REPLACE_EXISTING);if(!hash(temporary).equals(sha))throw new IOException("复制投影期间源文件发生变化");Files.move(temporary,copy,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temporary);}}
        if(!hash(copy).equals(sha))throw new IOException("工程投影副本校验失败，请保留文件并反馈");
        return copy.toAbsolutePath();
    }
    private static String hash(Path path)throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        try(var input=new DigestInputStream(Files.newInputStream(path),digest)){input.transferTo(java.io.OutputStream.nullOutputStream());}
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void adoptRunning()throws Exception {
        Path journal=GhastBuilder.logDirectory();if(journal==null)return;
        var state=JsonParser.parseString(Files.readString(journal.resolve("checkpoint.json"))).getAsJsonObject();
        BuildProjectData.Project project=null;
        for(var p:list())if(p.journals().contains(journal.toString())){project=p;break;}
        if(project==null){
            String fingerprint=new GhastProjectionPlan().fingerprint();
            if(!fingerprint.equals(state.get("projection").getAsString()))throw new IllegalStateException("当前投影与施工记录不一致");
            var placement=DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
            project=data().create(placement.getName(),scope(),FlightClient.instance().dimension(),fingerprint,placement.toJson(),hash(placement.getSchematicFile()),state.get("mount").getAsString());
        }
        data().select(project.id());data().prepared(project.id());runningId=project.id();
        var saved=new LinkedHashMap<String,Object>();
        for(String key:List.of("phase","status","mount"))saved.put(key,state.get(key).getAsString());
        for(String key:List.of("confirmed","layer","remainingBlocks","totalTargets"))if(state.has(key))saved.put(key,state.get(key).getAsLong());
        saved.put("unresolvedOrder",state.has("unresolvedOrder") && state.get("unresolvedOrder").getAsBoolean());
        checkpoint(saved,journal);flush();
    }
    public static void prepare()throws Exception {
        if(!warning().isEmpty())throw new IllegalStateException(warning());
        if(materialBusy())throw new IllegalStateException("请先结束建材合成队列");
        for(var other:list())if(materialPending(other.id()))throw new IllegalStateException("建筑“"+other.name()+"”有合成结果待核对");
        var player=Minecraft.getInstance().player;
        if(player==null || Minecraft.getInstance().level==null)throw new IllegalStateException("请进入建筑所在服务器");
        if(player.containerMenu!=player.inventoryMenu || !player.containerMenu.getCarried().isEmpty())
            throw new IllegalStateException("恢复前请关闭当前容器并放回鼠标上的物品");
        var p=selected();if(p==null)p=capture(new GhastProjectionPlan().name());
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        if(p.type()==BuildProjectData.Type.MAP_ART){
            if(!hash(Path.of(p.placement().get("schematic").getAsString())).equals(p.sourceSha256()))throw new IllegalStateException("地图画源文件校验失败");
        }else{
            restore(p);
            if(!p.fingerprint().equals(GhastProjectionPlan.fingerprint(DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement())))throw new IllegalStateException("工程绑定的投影无法恢复");
            if(!hash(DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement().getSchematicFile()).equals(p.sourceSha256()))
                throw new IllegalStateException("投影源文件已修改，请重新创建建筑工程");
        }
        for(var other:list())if(!other.id().equals(p.id()) && !other.journal().isEmpty()) {
            var saved=readCheckpoint(Path.of(other.journal()));
            if(saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
                throw new IllegalStateException("建筑“"+other.name()+"”有未结清订单，请先回原建筑核对");
        }
        var gear=GhastEquipment.read(player);
        if(pending(p) && !p.mount().equals(String.valueOf(gear.mount())))throw new IllegalStateException("原取货单未结清，请先回原乐魂核对");
        if(!pending(p) && gear.driver() && gear.harness() && gear.chest() && !String.valueOf(gear.mount()).equals(p.mount())){data().bindMount(p.id(),gear.mount().toString());log(p,"mount_detected","自动采用当前符合条件的乐魂",Map.of("previousMount",p.mount(),"mount",gear.mount().toString()));}
        runningId=p.id();
    }
    public static boolean ownsJournal(Path journal){var p=selected();return p!=null && p.journals().contains(journal.toString());}
    public static Path journalBase(Path base){return base.resolve("projects").resolve(Objects.requireNonNull(selected()).id());}
    public static Path previousJournal(Path base)throws Exception {
        var p=Objects.requireNonNull(selected());Path projectBase=journalBase(base);
        if(Files.isRegularFile(projectBase.resolve("latest-job"))) {
            Path latest=projectBase.resolve(Files.readString(projectBase.resolve("latest-job")).strip()).normalize();
            if(!latest.getParent().equals(projectBase))throw new IllegalStateException("工程施工记录路径无效");
            return latest;
        }
        if(!p.journal().isEmpty())return checkedJournal(Path.of(p.journal()));
        if(Files.isRegularFile(base.resolve("latest-job"))) {
            Path legacy=base.resolve(Files.readString(base.resolve("latest-job")).strip()).normalize();
            if(!legacy.getParent().equals(base))throw new IllegalStateException("旧施工记录路径无效");
            for(var known:list())if(known.journals().contains(legacy.toString()))return null;
            var saved=readCheckpoint(legacy);if(saved!=null && saved.has("projectId"))return null;
            return legacy;
        }
        return null;
    }
    private static Path checkedJournal(Path path){
        Path base=root().resolve("build-runs")
            .resolve(FlightClient.instance().serverScope()).resolve(Minecraft.getInstance().player.getUUID().toString()).toAbsolutePath().normalize();
        Path value=path.toAbsolutePath().normalize();
        if(!value.startsWith(base) || value.equals(base))throw new IllegalStateException("工程施工记录不属于当前玩家");
        return value;
    }
    private static com.google.gson.JsonObject readCheckpoint(Path journal)throws Exception {
        return GhastBuildJournal.readCheckpoint(checkedJournal(journal),null);
    }
    record MaterialZoning(BuildZoneCheckpoint checkpoint,BuildMaterialResume edit) {}
    static MaterialZoning materialZoning(BuildProjectData.Project project)throws Exception {
        if(project.journal().isEmpty())return null;
        var directory=checkedJournal(Path.of(project.journal()));
        var inline=new GhastDeferredWork[1];
        var saved=GhastBuildJournal.readCheckpoint(directory,inline);
        if(saved==null || !saved.has("zoning"))return null;
        if(saved.has("projectId")&&!project.id().equals(HubCloudApi.text(saved,"projectId",""))
                || !project.fingerprint().equals(HubCloudApi.text(saved,"projection","")))
            throw BuildZoneCheckpoint.invalid("工程或投影绑定不一致");
        var checkpoint=BuildZoneCheckpoint.read(saved);
        if(project.sameMaterials(saved) || checkpoint.indexPending())return new MaterialZoning(checkpoint,null);
        var ledger=inline[0]!=null?inline[0]:saved.has("deferredWork")
            ?GhastBuildJournal.readLedger(directory,saved.getAsJsonObject("deferredWork")):new GhastDeferredWork();
        return new MaterialZoning(checkpoint,new BuildMaterialResume(project,saved,checkpoint,ledger));
    }
    static BuildZoneCheckpoint.LegacyResume legacyZoneResume(BuildProjectData.Project project,GhastProjectionPlan plan,BuildZoneCheckpoint current){
        if(project==null || !plan.zoned() || project.phase().equals("complete") || data().startLayer(project.id())!=null
                || current!=null && (current.startLayer()!=null || current.layer()!=plan.minY()
                    || current.pass()!=GhastProjectionPlan.ZonePass.WORK))return null;
        for(var name:project.journals().reversed()){
            try{
                var directory=checkedJournal(Path.of(name));
                var saved=GhastBuildJournal.readCheckpoint(directory,null);
                if(saved==null || !project.sameMaterials(saved) || saved.has("zoning") || !saved.has("deferredWork") || !saved.has("mainLayer") || !saved.has("remainingBlocks")
                        || HubCloudApi.flag(saved,"repairMode") || Set.of("scan","preflight","complete").contains(HubCloudApi.text(saved,"phase",""))
                        || !project.id().equals(HubCloudApi.text(saved,"projectId",""))
                        || !plan.fingerprint().equals(HubCloudApi.text(saved,"projection","")))continue;
                int layer=saved.get("mainLayer").getAsInt();
                if(layer<=plan.minY() || layer>plan.maxY())continue;
                var inline=new GhastDeferredWork[1];
                GhastBuildJournal.readCheckpoint(directory,inline);
                var deferred=inline[0]!=null?inline[0]:GhastBuildJournal.readLedger(directory,saved.getAsJsonObject("deferredWork"));
                var resume=BuildZoneCheckpoint.migrateLegacy(plan,layer,saved.get("remainingBlocks").getAsLong(),deferred,
                    BuildZoneGrid.ZoneId.of(Minecraft.getInstance().player.blockPosition()));
                if(resume!=null)return resume;
            }catch(Exception error){org.slf4j.LoggerFactory.getLogger(BuildProjects.class).warn("读取旧版施工断点失败",error);}
        }
        return null;
    }
    static GhastDeferredWork materialLedger(BuildProjectData.Project p)throws Exception{
        if(p.journal().isEmpty()||p.type()==BuildProjectData.Type.MAP_ART||p.phase().equals("complete"))return null;
        var dir=checkedJournal(Path.of(p.journal()));var inline=new GhastDeferredWork[1];
        var saved=GhastBuildJournal.readCheckpoint(dir,inline);
        if(saved==null||!saved.has("deferredWork")||!p.sameMaterials(saved))return null;
        if(saved.has("projectId")&&!p.id().equals(HubCloudApi.text(saved,"projectId","")))throw new IllegalStateException("施工记录与当前工程不符，无法核对补放用料");
        return inline[0]!=null?inline[0]:GhastBuildJournal.readLedger(dir,saved.getAsJsonObject("deferredWork"));
    }
    public static void resumeSelected()throws Exception {var p=selected();if(p==null)throw new IllegalStateException("请在自动建造页创建或选择建筑");resume(p.id());}
    public static JsonObject pendingSupply(String id)throws Exception {
        var p=Objects.requireNonNull(data().get(id),"建筑工程不存在");
        if(!p.scope().equals(scope())||!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请回到工程所在服务器和维度核对原单");
        if(id.equals(runningId)&&GhastBuilder.pendingOrder())return GhastBuilder.pendingSupply();
        var saved=p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        return saved!=null&&HubCloudApi.flag(saved,"unresolvedOrder")?saved.getAsJsonObject("supply").deepCopy():null;
    }
    public static boolean canConfirmPartialSupply(String id)throws Exception {var saved=pendingSupply(id);return saved!=null&&GhastSupply.canConfirmLegacyPartial(saved);}
    public static void confirmPartialSupply(String id,String requestId)throws Exception {
        var saved=pendingSupply(id);
        if(saved==null||!requestId.equals(HubCloudApi.text(saved,"requestId",""))||!GhastSupply.canConfirmLegacyPartial(saved))throw new IllegalStateException("原取货单已变化，请重新打开补货详情");
        resumeThen(id,()->GhastBuilder.confirmLegacyPartial(requestId));
    }
    static boolean hasPendingWarehouseOrder() throws Exception {
        for (var project : list()) if (materialPending(project.id()) || pending(project)) return true;
        return false;
    }
    private static boolean pending(BuildProjectData.Project p)throws Exception {
        var saved=p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        return p.unresolvedOrder() || saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean() || p.id().equals(runningId) && GhastBuilder.pendingOrder();
    }
    public static String deleteBlocker(String id){try{requireDeletable(id);return "";}catch(Exception e){return FlightClient.message(e);}}
    private static void requireDeletable(String id)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先暂停施工再删除工程");var p=data().get(id);
        if(checkJob!=null&&!checkJob.done()&&checkJob.projectId().equals(id))throw new IllegalStateException("工程正在检测，请先等待结果或在检测页点击取消检测");
        if(materialBusy()&&materialWork.projectId().equals(id)||materialPending(id))throw new IllegalStateException("请先结束并核对该建筑的合成任务");
        if(p==null || !p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(pending(p))throw new IllegalStateException("原取货单尚未结清，请先继续自动建造，补货结束后才能删除工程");
        if(!warning().isEmpty())throw new IllegalStateException(warning());
    }
    public static void delete(String id)throws Exception {
        requireDeletable(id);var p=Objects.requireNonNull(data().get(id));
        var sync=FlightClient.instance().projectSync();if(sync!=null)sync.delete(p);
        data().delete(id);log(p,"project_deleted","工程已从列表移除；建筑、投影和历史日志保留",Map.of());
        if(checkJob!=null && checkJob.projectId().equals(id))checkJob=null;
    }
    public static void shelve(String id)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先按 Esc 暂停施工，再搁置建筑");
        var p=Objects.requireNonNull(data().get(id),"建筑工程不存在");if(!p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(materialBusy())throw new IllegalStateException("请先停止并核对当前合成任务，再搁置建筑");
        if(checkJob!=null&&!checkJob.done()&&checkJob.projectId().equals(id))checkJob.cancel();
        BuildAutoResume.disarm(id);data().shelve(id);log(data().get(id),"project_shelved","玩家主动搁置建筑，进度与原订单保留",Map.of("previousPhase",p.phase(),"buildingState",data().get(id).buildingState().label()));releaseInactiveProjection(data().get(id));
    }
    public static void resume(String id)throws Exception {
        resumeThen(id,()->{});
    }
    private static void resumeThen(String id,Runnable afterStart)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("已有建筑正在施工，请先按 Esc 暂停");
        var sync=FlightClient.instance().projectSync();
        if(sync!=null&&sync.start(id,()->{try{resumeLocal(id);afterStart.run();}catch(Exception e){GhastBuilder.report("建筑未能启动 · "+FlightClient.message(e));}}))return;
        resumeLocal(id);afterStart.run();
    }
    public static boolean cancelStarting(){
        var sync=FlightClient.instance().projectSync();if(sync==null)return false;
        String id=sync.cancelStart();if(id.isEmpty())return false;
        var p=data().get(id);if(p!=null)log(p,"build_start_cancelled","玩家取消云端开工确认，保留工程与原单",Map.of());
        try{BuildAutoResume.disarm(id);}catch(Exception e){GhastBuilder.report("续建取消记录保存失败 · "+FlightClient.message(e));}
        GhastBuilder.report("开工已取消，工程与原单保留");return true;
    }
    private static void resumeLocal(String id)throws Exception {
        try{
            var p=data().get(id);if(p!=null&&Minecraft.getInstance().player!=null&&Minecraft.getInstance().level!=null&&p.scope().equals(scope()))log(p,"build_start_requested","玩家请求开始或恢复施工",Map.of("phase",p.phase(),"unresolvedOrder",p.unresolvedOrder()));
            resumeChecked(id);
        }
        catch(Exception error){
            var p=data().get(id);
            if(!GhastBuilder.active() && p!=null && Minecraft.getInstance().player!=null && Minecraft.getInstance().level!=null && p.scope().equals(scope())) {
                data().interrupted(id,BuildFeedback.stopped("start","检查开工条件",FlightClient.message(error),p.layer(),p.unresolvedOrder()));
                log(p,"build_start_failed",FlightClient.message(error),Map.of("exception",error.getClass().getName(),"trace",Arrays.toString(error.getStackTrace())));
                dirty=true;flush();
            }
            org.slf4j.LoggerFactory.getLogger("flight_console").error("Could not resume building "+id,error);
            throw error;
        }
    }
    private static void resumeChecked(String id)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("已有建筑正在施工，请先按 Esc 暂停");
        if(checkJob!=null&&!checkJob.done())throw new IllegalStateException("开工检测进行中，请等待结果或取消检测再继续");
        if(materialBusy())throw new IllegalStateException("请先结束建材合成队列");
        for(var other:list())if(materialPending(other.id()))throw new IllegalStateException("建筑“"+other.name()+"”有合成结果待核对");
        if(!FlightClient.instance().warehouse().craftPending().isEmpty())throw new IllegalStateException("云仓仍在等待合成回执，请先核对原任务");
        select(id);var p=Objects.requireNonNull(selected());
        if(p.phase().equals("complete")&&workflow().action()!=BuildWorkflow.Action.REPAIR)
            throw new IllegalStateException("建筑已完成，请先重新复核；检测发现缺块后再选择修补");
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        var gear=GhastEquipment.read(Minecraft.getInstance().player);
        boolean order=pending(p);
        if(order && !p.mount().equals(String.valueOf(gear.mount())))throw new IllegalStateException("原取货单未结清，请先回原乐魂背顶核对");
        if(!order){
            if(!gear.driver() || !gear.harness() || !gear.chest())throw new IllegalStateException("请坐在符合安宁、稚形 III 和延展 IV 条件的乐魂驾驶位");
        }
        for(var other:list())if(!other.id().equals(id) && !other.journal().isEmpty()) {
            var saved=readCheckpoint(Path.of(other.journal()));
            if(saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
                throw new IllegalStateException("建筑“"+other.name()+"”有未结清订单，请先回原建筑核对");
        }
        GhastBuilder.start();
    }
    public static void restoreBoundProjection()throws Exception {
        if(!GhastBuilder.active())throw new IllegalStateException("只有施工中的建筑才自动恢复投影");var p=Objects.requireNonNull(running());if(p.type()!=BuildProjectData.Type.MAP_ART)restore(p);
    }
    static boolean samePlacement(BuildProjectData.Project p,SchematicPlacement candidate){return bound(p,candidate);}
    private static boolean bound(BuildProjectData.Project p,SchematicPlacement candidate){
        String fingerprint=GhastProjectionPlan.fingerprint(candidate);if(p.fingerprint().equals(fingerprint))return true;
        int at=fingerprint.indexOf('|'),wanted=p.fingerprint().indexOf('|');var json=candidate.toJson();return at>=0&&wanted>=0&&json.has("hash_code")&&p.placement().has("hash_code")&&json.get("hash_code").equals(p.placement().get("hash_code"))&&fingerprint.substring(at).equals(p.fingerprint().substring(wanted));
    }
    public static boolean projectionLoaded(String id){var p=data().get(id);return p!=null&&placements().stream().anyMatch(c->bound(p,c));}
    private static void unloadProjection(BuildProjectData.Project p){var manager=DataManager.getSchematicPlacementManager();for(var candidate:placements())if(bound(p,candidate))manager.removeSchematicPlacement(candidate);}
    public static void toggleProjection(String id)throws Exception {
        var p=Objects.requireNonNull(data().get(id),"建筑工程不存在");if(!p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(GhastBuilder.active()||checkJob!=null&&!checkJob.done())throw new IllegalStateException("请先暂停施工或结束检测，再操作投影");
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        if(p.type()==BuildProjectData.Type.MAP_ART)throw new IllegalStateException("地图画在施工时自动载入当前条带");
        boolean loaded=projectionLoaded(id);if(loaded)unloadProjection(p);else restore(p);
        log(p,"project_projection_changed",loaded?"玩家卸载工程投影":"玩家载入工程投影",Map.of("loaded",!loaded,"buildingState",p.buildingState().label()));
    }
    private static void releaseInactiveProjection(BuildProjectData.Project p){
        var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null||!p.scope().equals(scope())||!p.dimension().equals(FlightClient.instance().dimension()))return;
        if(p.type()==BuildProjectData.Type.MAP_ART)return;
        try{unloadProjection(p);log(p,"project_projection_released","建筑已搁置或完成，释放投影；需要查看时可手动载入",Map.of("buildingState",p.buildingState().label()));}
        catch(RuntimeException e){log(p,"project_projection_release_failed",FlightClient.message(e),Map.of());GhastBuilder.report("工程状态已保存，投影未能卸载 · "+FlightClient.message(e));}
    }
    private static JsonObject enabledPlacement(JsonObject value){
        var json=value.deepCopy();json.remove("materialRules");json.addProperty("enabled",true);json.addProperty("enable_render",true);
        for(var row:HubCloudApi.array(json,"placements")){var sub=row.getAsJsonObject().getAsJsonObject("placement");if(sub!=null&&sub.has("enabled")&&sub.get("enabled").getAsBoolean())sub.addProperty("rendering_enabled",true);}
        return json;
    }
    private static SchematicPlacement restore(BuildProjectData.Project project)throws Exception {return restore(project,true);}
    private static SchematicPlacement restore(BuildProjectData.Project project,boolean show)throws Exception {
        var manager=DataManager.getSchematicPlacementManager();var previous=manager.getSelectedSchematicPlacement();var json=enabledPlacement(project.placement());json.remove("buildingType");
        if(!show)json.addProperty("enable_render",false);
        Path file=Path.of(json.get("schematic").getAsString());
        if(!Files.isRegularFile(file)){
            for(var old:project.journals()){
                Path backup=checkedJournal(Path.of(old)).resolve("projection.litematic");if(!Files.isRegularFile(backup) || !hash(backup).equals(project.sourceSha256()))continue;
                Files.createDirectories(file.getParent());Files.copy(backup,file);break;
            }
        }
        if(!Files.isRegularFile(file))throw new IllegalStateException("工程投影源文件与可恢复副本均不可用，请查看详细信息");
        if(!hash(file).equals(project.sourceSha256()))throw new IllegalStateException("工程投影源文件已修改，不能替换成其他内容施工");
        SchematicPlacement placement=null;
        for(var candidate:manager.getAllSchematicsPlacements())if(candidate.toJson().equals(json)){placement=candidate;break;}
        boolean added=placement==null;if(added){placement=SchematicPlacement.fromJson(json);if(placement==null)throw new IllegalStateException("工程投影副本无法创建");}
        SchematicPlacement replaced=null;
        if(added && json.has("hash_code"))for(var candidate:manager.getAllSchematicsPlacements())if(candidate.toJson().has("hash_code") && candidate.toJson().get("hash_code").equals(json.get("hash_code"))){replaced=candidate;break;}
        if(replaced!=null)manager.removeSchematicPlacement(replaced);
        try{
            if(added)manager.addSchematicPlacement(placement,false);placement.setEnabled(true);placement.setRenderSchematic(show);manager.setSelectedSchematicPlacement(placement);
            if(!project.fingerprint().equals(GhastProjectionPlan.fingerprint(placement)))throw new IllegalStateException("工程投影的位置或变换无法还原");
            manager.markAllPlacementsOfSchematicForRebuild(placement.getSchematic());
            if(show){fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_RENDERING.setBooleanValue(true);
                fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_SCHEMATIC_RENDERING.setBooleanValue(true);
                fi.dy.masa.litematica.config.Configs.Visuals.ENABLE_SCHEMATIC_BLOCKS.setBooleanValue(true);}
        }catch(RuntimeException error){if(added)manager.removeSchematicPlacement(placement);if(replaced!=null)manager.addSchematicPlacement(replaced,false);manager.setSelectedSchematicPlacement(previous);throw error;}
        return placement;
    }
    public static AutoCloseable restoreForCheck(String id)throws Exception {
        var p=data().get(id);if(p==null || !p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        if(p.type()==BuildProjectData.Type.MAP_ART)return ()->{};
        var manager=DataManager.getSchematicPlacementManager();var before=placements();var lease=new BuildProjectionLease();
        var target=before.stream().filter(c->c.isEnabled()&&p.fingerprint().equals(GhastProjectionPlan.fingerprint(c))).findFirst().orElse(null);
        if(target==null)target=restore(p,false);else manager.setSelectedSchematicPlacement(target);
        lease.attached(target);return lease;
    }
    public static void beginCheck()throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先暂停施工再检测");var p=Objects.requireNonNull(selected(),"请先选择建筑");
        if(materialBusy())throw new IllegalStateException("请等待当前合成核对结束，再查询材料");
        if(checkJob!=null&&!checkJob.done())checkJob.cancel();
        checkJob=new BuildStartCheck(p);log(p,"check_started","开始只读开工检测",Map.of("withdrawalsSubmitted",0,"craftsSubmitted",0));
    }
    public static boolean reusableCheck(String id){
        var check=data().check(id);
        return BuildCheckCache.matchesMaterialScope(check,zonePolicy(id))&&BuildCheckCache.geometry(data().get(id),check,scope());
    }
    public static void prepareCheck()throws Exception {
        if(materialBusy())throw new IllegalStateException("请先等待当前合成核对结束");var p=Objects.requireNonNull(selected(),"请先选择建筑");
        if(checkJob!=null&&!checkJob.done())return;
        boolean reuse=reusableCheck(p.id()) && (GhastBuilder.active()||!data().check(p.id()).has("unverifiedZones"));
        if(GhastBuilder.active()&&!reuse)throw new IllegalStateException("此建筑尚无完整现场缓存，请暂停后首次扫描；已有缓存可直接查询");
        checkJob=new BuildStartCheck(p,reuse);log(p,"check_started",reuse?"复用现场缓存，仅刷新云仓库存":"首次核算投影与现场，再查询云仓材料",Map.of("reusedScene",reuse,"withdrawalsSubmitted",0,"craftsSubmitted",0));
    }
    public static void ensureMaterials(String id)throws Exception {
        if(reusableCheck(id))return;
        if(checkJob!=null&&!checkJob.done())return;
        if(materialBusy()||GhastBuilder.active())return;
        var p=Objects.requireNonNull(data().get(id),"建筑工程不存在");
        checkJob=new BuildStartCheck(p);log(p,"check_started","首次建立工程现场缓存",Map.of("reusedScene",false));
    }
    public static BuildStartCheck checking(){return checkJob;}
    public static void cancelCheck(){if(checkJob!=null&&!checkJob.done())checkJob.cancel();}
    public static BuildWorkflow.Next workflow(){
        var p=selected();if(p==null)return BuildWorkflow.next("",false,new JsonObject(),false,false,false,false,List.of());
        var check=data().check(p.id());var cloud=FlightClient.instance().warehouse();
        boolean current=p.sourceSha256().equals(dev.cloudflight.HubCloudApi.text(check,"sourceSha256",""))
            &&cloud.owner().equals(dev.cloudflight.HubCloudApi.text(check,"owner",""))&&scope().equals(dev.cloudflight.HubCloudApi.text(check,"scope",""));
        if(Set.of("complete","shelved").contains(p.phase()))current&=dev.cloudflight.HubCloudApi.text(check,"at","").compareTo(p.updatedAt())>=0;
        if(current&&!p.phase().equals("complete"))check.addProperty("canPrepare",reusableCheck(p.id())&&BuildCheckCache.fresh(check)&&!BuildCheckCache.fatal(check));
        return BuildWorkflow.next(p.phase(),p.unresolvedOrder(),check,current,checkJob!=null&&!checkJob.done()&&checkJob.projectId().equals(p.id()),
            materialBusy(),materialPending(p.id()),blockers());
    }
    public static void checked(BuildProjectData.Project project,JsonObject result){
        var current=data().get(project.id());
        if(current==null||!current.materialRules().equals(project.materialRules())||!BuildCheckCache.matchesMaterialScope(result,zonePolicy(project.id())))return;
        result=BuildCheckCache.preserve(data().check(project.id()),result);data().check(project.id(),result);dirty=true;flush();
        log(project,"check_completed","开工检测完成",Map.of("result",result));
        try{reconcileMaterial(project,result);}catch(Exception e){GhastBuilder.report("合成原单核对失败 · "+FlightClient.message(e));}
    }
    public static boolean materialBusy(){return materialWork!=null&&!materialWork.done();}
    public static String syncStatus(){var sync=FlightClient.instance().projectSync();return sync==null?"":sync.status();}
    public static boolean syncStarting(String id){var sync=FlightClient.instance().projectSync();return sync!=null&&sync.starting(id);}
    public static void synchronize(){var sync=FlightClient.instance().projectSync();if(sync!=null)sync.refresh();}
    public static long totalActiveMillis(String id){return Math.max(metric(data().metrics(id),"activeMillis"),metric(data().shared(id),"activeMillis"));}
    public static boolean materialOwnsRobot(){return materialBusy()&&materialWork.ownsRobot();}
    public static boolean materialInventoryReserved(String id){
        var active=running();if(active!=null&&!active.id().equals(id)&&GhastBuilder.active())return true;
        return list().stream().anyMatch(p->!p.id().equals(id)&&p.unresolvedOrder());
    }
    public static Map<String,Long> materialInventory(String id){return materialInventoryReserved(id)?Map.of():liveInventory();}
    public static boolean materialPending(String id){var action=data().action(id);return action.has("pending")&&action.get("pending").getAsBoolean();}
    private static void observeMaterialReceipts(){
        var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null)return;var cloud=FlightClient.instance().warehouse();if(!cloud.loggedIn())return;
        var pending=list().stream().filter(p->materialPending(p.id())).toList();
        var receipt=cloud.lastCraftNotice();
        if(receipt.sequence()!=materialReceiptSequence){materialReceiptSequence=receipt.sequence();
            for(var p:pending)if(!materialBusy()||!materialWork.projectId().equals(p.id()))try{
                if(BuildMaterialReply.record(p,receipt))GhastBuilder.report("收到原合成任务的后续回执 · "+receipt.message()+(receipt.kind().error()?" · "+dev.cloudflight.HubCraftReply.advice(receipt.kind()):" · 请查询原料核对库存"));
            }catch(Exception e){problem="原合成回执保存失败："+FlightClient.message(e);GhastBuilder.report(problem);}
        }
        if(!materialBusy()&&!GhastBuilder.active()&&pending.size()==1){
            var project=pending.getFirst();var action=data().action(project.id());var check=data().check(project.id());
            String request=HubCloudApi.text(action,"requestId","");
            if(!request.isEmpty()&&!request.equals(materialReconcileRequest)&&project.scope().equals(scope())&&
                cloud.owner().equals(HubCloudApi.text(action,"owner",""))&&cloud.owner().equals(cloud.defaultOwner())&&
                cloud.owner().equals(HubCloudApi.text(check,"owner",""))&&
                HubCloudApi.text(action,"outcome","").equals("completion_unverified")&&check.has("materials")&&
                project.sourceSha256().equals(HubCloudApi.text(action,"sourceSha256",""))){
                materialReconcileRequest=request;
                try{materialWork=BuildMaterialWork.verifyPending(project,check);}
                catch(Exception e){problem="原合成自动核对失败 · "+FlightClient.message(e);GhastBuilder.report(problem);}
            }
        }
        if(!materialBusy()&&!GhastBuilder.active()&&pending.size()==1&&materialPending(pending.getFirst().id())){var action=data().action(pending.getFirst().id());cloud.watchCraftReceipt(HubCloudApi.text(action,"itemId",""),HubCloudApi.text(action,"owner",""),HubCloudApi.number(action,"amount",0),HubCloudApi.text(action,"outcome","").equals("recovery_required")?HubCloudApi.text(action,"message",""):"",HubCloudApi.text(action,"requestId",""));}
    }
    public static String materialStatus(String id){
        var action=data().action(id);String outcome=HubCloudApi.text(action,"outcome","");
        if(materialWork!=null&&materialWork.projectId().equals(id)&&(materialBusy()||outcome.equals("failed")))return materialWork.status();
        if(Set.of("recovery_required","failed","completion_unverified").contains(outcome)&&action.has("message"))return (outcome.equals("completion_unverified")?"原任务已返回完成回执，需查询核对 · ":"机器人合成异常 · ")+action.get("message").getAsString()+(outcome.equals("recovery_required")?"；先处理机器人恢复，再核对原单":"");
        if(materialWork!=null&&materialWork.projectId().equals(id))return materialWork.status();
        if(materialPending(id))return "上次合成结果待核对，请先查询；不会自动重发";
        if(data().check(id).has("unverifiedZones")&&!GhastBuilder.active())return "刷新将按施工进度核对剩余材料，未加载区域按投影估算";
        if(zonePolicy(id).scopedMaterials())return reusableCheck(id)?"使用当前范围缓存 · 刷新库存无需重扫":"请按当前备料范围刷新库存";
        return reusableCheck(id)?"使用现场缓存 · 刷新库存不会重扫建筑":"首次扫描后保存现场需求，后续可主动重扫";
    }
    public static List<BuildMaterialPlan.Material> materialRows(String id){
        var check=data().check(id);if(!check.has("materials")||!HubCloudApi.flag(check,"scanComplete")&&!HubCloudApi.flag(check,"materialsComplete"))return List.of();
        var p=data().get(id);var cloud=FlightClient.instance().warehouse();if(p==null||!p.scope().equals(scope())||!p.sourceSha256().equals(HubCloudApi.text(check,"sourceSha256","")))return List.of();
        if(!BuildCheckCache.matchesMaterialScope(check,zonePolicy(id))||BuildCheckCache.zonedMaterials(check)&&!BuildCheckCache.geometry(p,check,scope()))return List.of();
        var quote=cloud.owner().equals(HubCloudApi.text(check,"owner",""))?check.getAsJsonObject("warehouseQuote"):new JsonObject();
        var demand=BuildMaterialPlan.counts(check.getAsJsonObject("materials"));var live=GhastBuilder.materialDemand(id);
        if(live!=null&&!live.equals(demand)){demand=live;quote=new JsonObject();}
        return BuildMaterialPlan.parse(demand,materialInventory(id),quote);
    }
    private static Object inventoryWorld;private static long inventoryTick=Long.MIN_VALUE;private static Map<String,Long> inventoryCounts=Map.of();
    public static Map<String,Long> liveInventory(){var mc=Minecraft.getInstance();if(mc.player==null||mc.level==null)return Map.of();long tick=mc.player.tickCount;if(mc.level!=inventoryWorld||tick!=inventoryTick){inventoryWorld=mc.level;inventoryTick=tick;inventoryCounts=Map.copyOf(GhastSupply.ids(GhastInventory.counts(false)));}return inventoryCounts;}
    public static void materialQuote(BuildProjectData.Project p,JsonObject result){data().check(p.id(),result);dirty=true;flush();log(p,"materials_queried","已更新云仓材料缺口",Map.of("result",result));}
    public static void craftMaterials(String id,String onlyItem)throws Exception {
        if(materialBusy())throw new IllegalStateException("已有合成队列正在运行，可继续浏览其他工程");
        if(checkJob!=null&&!checkJob.done())throw new IllegalStateException("材料正在查询，请等待结果");
        var p=Objects.requireNonNull(data().get(id));if(!p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(p.unresolvedOrder())throw new IllegalStateException("请先继续自动建造，系统会自动检查上次补货。其他建筑仍可准备材料");
        for(var other:list())if(materialPending(other.id()))throw new IllegalStateException("建筑“"+other.name()+"”有合成结果待核对");
        var check=data().check(id);var cloud=FlightClient.instance().warehouse();
        if(!reusableCheck(id)||metric(check,"unknown")!=0||metric(check,"unknownCost")!=0)throw new IllegalStateException("请先建立完整现场缓存；未加载区域与未知耗材不能跳过");
        if(!cloud.loggedIn()||!cloud.owner().equals(cloud.defaultOwner()))throw new IllegalStateException("请登录并选择当前默认仓库");
        check.addProperty("owner",cloud.owner());
        check.addProperty("warehouseOnly",materialInventoryReserved(id));
        if(!cloud.craftPending().isEmpty())throw new IllegalStateException("已有合成回执等待核对");
        if(materialRows(id).stream().noneMatch(r->r.missing()>0&&(onlyItem.isEmpty()||onlyItem.equals(r.itemId()))))throw new IllegalStateException("当前没有缺料，无需合成");
        materialWork=new BuildMaterialWork(p,check,onlyItem);log(p,"material_queue_started","玩家发起建材合成队列",Map.of("onlyItem",onlyItem));
    }
    public static void stopMaterialWork(){if(materialBusy())materialWork.stop();}
    public static void acknowledgeMaterial(String id)throws Exception {
        var p=Objects.requireNonNull(selected());if(!p.id().equals(id))throw new IllegalStateException("所选建筑已变化");
        if(!materialPending(id))return;
        if(materialBusy())throw new IllegalStateException("请先结束当前合成核对");
        if(checkJob!=null&&!checkJob.done())throw new IllegalStateException("材料正在查询，请等待结果");
        materialWork=BuildMaterialWork.verifyPending(p,data().check(id),true);
        log(p,"material_reconcile_requested","玩家发起原合成任务与库存核对",Map.of("requestId",HubCloudApi.text(data().action(id),"requestId","")));
    }
    public static void verifyMaterial(String id)throws Exception {
        var p=Objects.requireNonNull(data().get(id));
        if(!materialPending(id)||materialBusy())return;
        materialWork=BuildMaterialWork.verifyPending(p,data().check(id));
    }
    private static void reconcileMaterial(BuildProjectData.Project p,JsonObject check)throws Exception {
        if(!materialPending(p.id()))return;if(materialBusy())throw new IllegalStateException("请等待合成队列核对结束");
        var action=data().action(p.id());var cloud=FlightClient.instance().warehouse();
        if(HubCloudApi.text(action,"outcome","").equals("recovery_required"))return;
        if(!BuildCheckCache.stock(check,scope(),cloud.owner(),zonePolicy(p.id()))||!check.has("serverTask")||!check.get("serverTask").isJsonNull()||!action.get("owner").getAsString().equals(cloud.owner())||!cloud.owner().equals(HubCloudApi.text(check,"owner",""))||!p.sourceSha256().equals(HubCloudApi.text(check,"sourceSha256","")))throw new IllegalStateException("请在原仓库重新查询，确认云仓当前无任务");
        if(java.time.Duration.between(java.time.Instant.parse(check.get("materialsQueriedAt").getAsString()),java.time.Instant.now()).toSeconds()>60)throw new IllegalStateException("核对结果超过一分钟，请重新查询");
        if(Instant.parse(check.get("materialsQueriedAt").getAsString()).isBefore(Instant.parse(action.get("at").getAsString())))throw new IllegalStateException("材料查询早于原合成提交，请重新查询");
        String item=action.get("itemId").getAsString();boolean covered=materialRows(p.id()).stream().anyMatch(r->r.itemId().equals(item)&&r.missing()==0);
        if(!covered)return;
        action.addProperty("pending",false);action.addProperty("outcome","covered_after_reconnect");action.addProperty("resolvedAt",Instant.now().toString());data().action(p.id(),action);
        cloud.reconcileCraftWait(item,cloud.owner());log(p,"material_craft_resolved","查询确认原任务需求已覆盖",Map.of("action",action));
    }
    public static void log(BuildProjectData.Project project,String type,String message,Map<String,?> details){
        if(FlightClient.instance()!=null)FlightClient.instance().records().track(project,type.equals("project_deleted"));
        var entry=new LinkedHashMap<String,Object>();entry.put("at",java.time.Instant.now().toString());entry.put("type",type);entry.put("message",message);entry.put("projectId",project.id());entry.put("projectName",project.name());entry.put("data",details);
        String json=new Gson().toJson(entry)+"\n";Path path=projectRoot(project).resolve("project-events.jsonl");
        logger.execute(()->{try{Files.createDirectories(path.getParent());Files.writeString(path,json,StandardOpenOption.CREATE,StandardOpenOption.APPEND);Minecraft.getInstance().execute(()->logProblems.remove(project.id()));}catch(Exception e){Minecraft.getInstance().execute(()->{String failure="建筑“"+project.name()+"”日志写入失败："+e.getMessage();logProblems.put(project.id(),failure);GhastBuilder.report(failure);});}});
    }
    private static List<Path> journals(BuildProjectData.Project p){return p.journals().stream().map(Path::of).map(BuildProjects::checkedJournal).toList();}
    public static String historyStatus(String id){return historyStatus.getOrDefault(id,"");}
    public static List<JsonObject> recent(String id){return recent.getOrDefault(id,List.of());}
    public static void requestHistory(String id){requestHistory(id,false);}
    public static void requestHistory(String id,boolean force){
        var p=data().get(id);long now=System.currentTimeMillis();
        if(p==null || loading.contains(id) || !force && now-lastRead.getOrDefault(id,0L)<5000)return;
        var owner=data();List<Path> paths;try{paths=journals(p);}catch(RuntimeException e){historyStatus.put(id,e.getMessage());return;}
        loading.add(id);historyStatus.put(id,"正在汇总历次施工日志…");Path events=projectRoot(p).resolve("project-events.jsonl");
        readers.execute(()->{try{
            var report=BuildProjectHistory.read(paths,events,120);var metrics=report.metrics();var entries=report.recent();
            Minecraft.getInstance().execute(()->{
                loading.remove(id);if(data()!=owner || owner.get(id)==null)return;
                if(!owner.get(id).journals().equals(p.journals())){requestHistory(id,true);return;}
                owner.metrics(id,metrics);recent.put(id,entries);lastRead.put(id,System.currentTimeMillis());historyStatus.put(id,metrics.getAsJsonArray("warnings").isEmpty()?"统计已更新":"部分旧日志未能统计，请查看详细信息");dirty=true;flush();
            });
        }catch(Exception e){Minecraft.getInstance().execute(()->{loading.remove(id);historyStatus.put(id,"日志读取失败："+e.getMessage());});}});
    }
    public static void openLogDirectory()throws Exception {Path directory=root().resolve("build-exports");Files.createDirectories(directory);if(!java.awt.Desktop.isDesktopSupported())throw new IllegalStateException("当前系统不能直接打开目录："+directory);java.awt.Desktop.getDesktop().open(directory.toFile());}
    public static boolean exporting(String id){return exporting.contains(id);}
    public static void exportSelected()throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先暂停施工再导出完整日志");var p=Objects.requireNonNull(selected());var paths=journals(p);
        if(!exporting.add(p.id()))throw new IllegalStateException("日志包正在生成");
        var metadata=new JsonObject();metadata.add("project",new Gson().toJsonTree(p));metadata.add("lastCheck",data().check(p.id()));metadata.add("statistics",data().metrics(p.id()));metadata.add("diagnostics",JsonParser.parseString(diagnostics()));metadata.addProperty("formatVersion",1);
        Path destination=root().resolve("build-exports").resolve(p.id()+"-"+System.currentTimeMillis()+".zip"),events=projectRoot(p).resolve("project-events.jsonl");historyStatus.put(p.id(),"正在导出日志包…");
        readers.execute(()->{try{
            logger.submit(()->{}).get(10,TimeUnit.SECONDS);BuildProjectHistory.export(destination,metadata,paths,events);
            Minecraft.getInstance().execute(()->{exporting.remove(p.id());historyStatus.put(p.id(),"日志已导出："+destination);GhastBuilder.report("建筑“"+p.name()+"”日志已导出 · "+destination);});
        }catch(Exception e){Minecraft.getInstance().execute(()->{exporting.remove(p.id());historyStatus.put(p.id(),"导出失败："+e.getMessage());GhastBuilder.report("建筑日志导出失败 · "+e.getMessage());});}});
    }
    public static List<String> details(String id){
        var p=Objects.requireNonNull(data().get(id));var lines=new ArrayList<String>();var metrics=data().metrics(id);
        lines.add("建筑类型 · "+p.type().label);
        lines.add("建筑 · "+p.name());lines.add("状态 · "+p.stateLabel());lines.add("施工详情 · "+p.status());lines.add("累计施工时间 · "+BuildProjectHistory.duration(totalActiveMillis(p.id())));
        var cached=data().check(p.id());if(cached.has("scanAt"))lines.add("现场缓存建立 · "+HubCloudApi.text(cached,"scanAt",""));if(cached.has("progressAt"))lines.add("缓存进度更新 · "+HubCloudApi.text(cached,"progressAt",""));
        var shared=data().shared(p.id());if(!shared.isEmpty()){lines.add("QQ 建筑同步 · "+syncStatus());lines.add("最近同步账号 · "+HubCloudApi.text(shared,"writerName","")+" · "+HubCloudApi.text(shared,"updatedAt",""));}
        lines.add("累计暂停时间 · "+BuildProjectHistory.duration(metric(metrics,"pausedMillis")));lines.add("状态转换 · "+metric(metrics,"stateTransitions")+" 次 · 补货停靠 "+metric(metrics,"supplyCycles")+" 次");lines.add("未观测间隔 · "+BuildProjectHistory.duration(metric(metrics,"unobservedMillis"))+"（不计施工时间）");lines.add("位置 · "+p.dimension()+" "+p.placement().get("origin"));
        lines.add("当前层 · Y"+p.layer()+" · 最近核对待建 "+p.remaining()+" 格");lines.add("最近运行确认 · "+p.confirmed()+" 格 · 历史运行 "+p.journals().size()+" 次");
        lines.add("历史唯一确认 · "+metric(metrics,"uniqueConfirmed")+" 格 · 含修正确认 "+metric(metrics,"confirmationEvents")+" 次");
        lines.add("创建 · "+p.createdAt());lines.add("最近记录 · "+p.updatedAt());lines.add("投影 · "+p.placement().get("name"));
        lines.add("源文件 · "+p.placement().get("schematic"));lines.add("旋转 · "+p.placement().get("rotation")+" · 镜像 · "+p.placement().get("mirror"));
        lines.add("原取货单 · "+(p.unresolvedOrder()?"待核对":"无未结订单"));lines.add("工程编号 · "+p.id());lines.add("源文件校验 · "+p.sourceSha256());
        var action=data().action(id);if(action.has("message")){lines.add("合成回执 · "+action.get("message").getAsString());lines.add("回执时间 · "+HubCloudApi.text(action,"receiptAt",""));if(HubCloudApi.text(action,"outcome","").equals("recovery_required"))lines.add("下一步 · "+dev.cloudflight.HubCraftReply.advice(dev.cloudflight.HubCraftReply.Kind.RECOVERY));}
        if(metrics.has("phaseMillis"))for(var e:metrics.getAsJsonObject("phaseMillis").entrySet())lines.add("环节耗时 · "+BuildFeedback.phaseName(e.getKey())+" · "+BuildProjectHistory.duration(e.getValue().getAsLong()));
        if(metrics.has("eventCounts"))for(var e:metrics.getAsJsonObject("eventCounts").entrySet())lines.add("事件计数 · "+e.getKey()+" · "+e.getValue());
        if(metrics.has("warnings"))for(var w:metrics.getAsJsonArray("warnings"))lines.add("统计提示 · "+w.getAsString());
        lines.add("计时包含核料、等待、移动、打印和补货，排除暂停与日志间空档。");lines.add(historyStatus(id));return lines;
    }
    public static long metric(JsonObject json,String key){return json.has(key)&&json.get(key).isJsonPrimitive()?json.get(key).getAsLong():0;}
    public static void checkpoint(Map<String,?> state,Path journal) {
        var p=data().get(runningId);if(p==null)return;
        boolean unresolved=Boolean.TRUE.equals(state.get("unresolvedOrder"));
        String phase=String.valueOf(state.get("phase"));boolean urgent=!p.journal().equals(journal.toString())
            || unresolved!=p.unresolvedOrder() || phase.equals("paused") || phase.equals("complete");
        long remaining=state.get("remainingBlocks") instanceof Number n?n.longValue():p.remaining();
        long confirmed=phase.equals("complete")&&state.get("totalTargets") instanceof Number total&&total.longValue()>=remaining
            ?total.longValue()-remaining:state.get("confirmed") instanceof Number n?n.longValue():p.confirmed();
        data().update(p.id(),phase,String.valueOf(state.get("status")),confirmed,remaining,
            ((Number)state.get("layer")).intValue(),unresolved,String.valueOf(state.get("mount")),journal.toString());
        var cached=data().check(p.id());var demand=GhastBuilder.materialDemand(p.id());
        if(state.containsKey("zoning")&&zonePolicy(p.id()).scopedMaterials()&&cached.has("materials")&&!HubCloudApi.flag(cached,"materialRangeInvalid")){
            BuildCheckCache.invalidateMaterialRange(cached);data().check(p.id(),cached);
        }
        if(demand!=null&&cached.has("materials")&&HubCloudApi.number(cached,"unknown",1)==0&&HubCloudApi.number(cached,"unknownCost",1)==0){
            var materials=new Gson().toJsonTree(demand);
            if(!materials.equals(cached.get("materials"))){cached.add("materials",materials);cached.add("warehouseQuote",new JsonObject());cached.addProperty("materialsFresh",false);}
            cached.addProperty("remaining",remaining);cached.addProperty("sceneKey",BuildCheckCache.sceneKey(data().get(p.id())));cached.addProperty("progressAt",Instant.now().toString());
            data().check(p.id(),cached);
        }
        FlightClient.instance().records().track(data().get(p.id()),false);
        dirty=true;if(urgent)flush();
        var updated=data().get(p.id());if(p.buildingState()!=updated.buildingState()&&Set.of(BuildProjectData.BuildingState.SHELVED,BuildProjectData.BuildingState.COMPLETE).contains(updated.buildingState()))releaseInactiveProjection(updated);
    }
    private static void flush(){
        try{data().save();dirty=false;nextSave=System.currentTimeMillis()+2000;problem="";}
        catch(IOException error){problem="建筑工程记录无法保存："+error.getMessage();nextSave=System.currentTimeMillis()+5000;
            org.slf4j.LoggerFactory.getLogger("flight_console").error(problem,error);}
    }
}
