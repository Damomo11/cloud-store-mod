package dev.cloudflight.building;

import com.google.gson.JsonParser;
import dev.cloudflight.FlightClient;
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
    private BuildProjects() {}
    public static boolean supported(){return dev.cloudflight.compat.PrinterCapabilities.supported();}
    public static BuildProjectData data(){
        if(data==null)data=new BuildProjectData(FabricLoader.getInstance().getConfigDir().resolve("flight-console/build-projects.json"));
        return data;
    }
    public static String warning(){return problem.isEmpty()?data().warning():problem;}
    public static void install(){
        if(installed)return;installed=true;
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(dirty && System.currentTimeMillis()>=nextSave)flush();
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
    public static void interrupted(BuildFeedback.Stop stop){
        if(running()==null)return;
        data().interrupted(runningId,stop);dirty=true;flush();
    }
    /** Cheap read-only checks. Source hash, restored projection and orders are checked again when starting. */
    public static List<String> blockers(){
        var result=new ArrayList<String>();var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)return List.of("请先进入建筑所在服务器");
        if(!warning().isEmpty())result.add(warning());
        var p=selected();var gear=GhastEquipment.read(mc.player);
        if(p==null) {
            var projection=DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
            if(projection==null || !projection.isEnabled())result.add("请在 Litematica 中选中已启用的投影，再创建建筑");
        }else if(!p.dimension().equals(FlightClient.instance().dimension()))result.add("请进入建筑所在维度："+p.dimension());
        boolean back=p!=null && !p.journal().isEmpty() && gear.onBack() && p.mount().equals(String.valueOf(gear.mount()));
        if(!gear.driver() && !back)result.add("请坐进乐魂驾驶位；已开工建筑也可回到绑定乐魂背顶");
        if(!gear.harness())result.add("挽具需要安宁 I 与稚形 III");
        if(!gear.chest())result.add("胸甲或鞘翅需要延展 IV");
        if(mc.player.getHealth()<10)result.add("角色生命值过低，请先恢复");
        if(mc.player.getFoodData().getFoodLevel()<=6)result.add("角色需要先补充食物");
        if(p!=null && gear.mount()!=null && !p.mount().isEmpty() && !p.mount().equals(gear.mount().toString()))result.add("当前乐魂与工程绑定不同，请点“更换乐魂”");
        if(mc.player.containerMenu!=mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty())result.add("请放回鼠标上的物品并关闭容器");
        var app=FlightClient.instance();var cloud=app.warehouse();
        if(app.flying() || app.repairing())result.add("请先停止自动飞行或修装备");
        if(!cloud.loggedIn())result.add("请先登录云仓");
        else if(cloud.owner().isBlank() || !cloud.owner().equals(cloud.defaultOwner()))result.add("请在云仓选择并设定本次默认仓库");
        return List.copyOf(result);
    }
    public static String diagnostics()throws Exception {
        var mc=Minecraft.getInstance();var p=Objects.requireNonNull(selected(),"请先选择建筑");
        var report=new LinkedHashMap<String,Object>();
        report.put("recordedAt",java.time.Instant.now().toString());
        report.put("version",FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString());
        report.put("project",p);report.put("lastInterruption",data().interruption(p.id()));report.put("checks",blockers());
        report.put("active",GhastBuilder.active());report.put("equipment",GhastEquipment.read(mc.player));
        report.put("position",List.of(mc.player.getX(),mc.player.getY(),mc.player.getZ()));report.put("health",mc.player.getHealth());
        var cloud=FlightClient.instance().warehouse();report.put("warehouseStatus",cloud.status());report.put("warehouseLoggedIn",cloud.loggedIn());
        var saved=p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        if(saved!=null)for(String key:List.of("unresolvedOrder","supply","supplyAnchor"))if(saved.has(key))report.put(key,saved.get(key));
        return new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report);
    }
    public static void select(String id)throws IOException {
        var p=data().get(id);
        if(p==null || !p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(GhastBuilder.active() && !id.equals(runningId))throw new IllegalStateException("请先按 Esc 暂停当前建筑");
        data().select(id);
    }
    public static BuildProjectData.Project create(String name)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先按 Esc 暂停当前建筑");
        return capture(name);
    }
    private static BuildProjectData.Project capture(String name)throws Exception {
        var plan=new GhastProjectionPlan();var placement=DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
        Path file=placement.getSchematicFile();
        if(file==null || !Files.isRegularFile(file))throw new IllegalStateException("当前投影没有可读取的文件");
        var gear=GhastEquipment.read(Minecraft.getInstance().player);
        return data().create(name.isBlank()?plan.name():name,scope(),FlightClient.instance().dimension(),plan.fingerprint(),placement.toJson(),
            hash(file),gear.mount()==null?"":gear.mount().toString());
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
            project=capture(new GhastProjectionPlan().name());
        }
        data().select(project.id());runningId=project.id();
        var saved=new LinkedHashMap<String,Object>();
        for(String key:List.of("phase","status","mount"))saved.put(key,state.get(key).getAsString());
        for(String key:List.of("confirmed","layer","remainingBlocks"))if(state.has(key))saved.put(key,state.get(key).getAsLong());
        saved.put("unresolvedOrder",state.has("unresolvedOrder") && state.get("unresolvedOrder").getAsBoolean());
        checkpoint(saved,journal);flush();
    }
    public static void prepare()throws Exception {
        if(!warning().isEmpty())throw new IllegalStateException(warning());
        var player=Minecraft.getInstance().player;
        if(player==null || Minecraft.getInstance().level==null)throw new IllegalStateException("请进入建筑所在服务器");
        if(player.containerMenu!=player.inventoryMenu || !player.containerMenu.getCarried().isEmpty())
            throw new IllegalStateException("恢复前请关闭当前容器并放回鼠标上的物品");
        var p=selected();if(p==null)p=capture(new GhastProjectionPlan().name());
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        if(!p.fingerprint().equals(new GhastProjectionPlan().fingerprint()))throw new IllegalStateException("当前投影不属于所选建筑，请在自动建造页继续该建筑或新建工程");
        if(!hash(DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement().getSchematicFile()).equals(p.sourceSha256()))
            throw new IllegalStateException("投影源文件已修改，请重新创建建筑工程");
        for(var other:list())if(!other.id().equals(p.id()) && !other.journal().isEmpty()) {
            var saved=readCheckpoint(Path.of(other.journal()));
            if(saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
                throw new IllegalStateException("建筑“"+other.name()+"”有未结清订单，请先回原建筑核对");
        }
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
            return legacy;
        }
        return null;
    }
    private static Path checkedJournal(Path path){
        Path base=FabricLoader.getInstance().getConfigDir().resolve("flight-console/build-runs")
            .resolve(FlightClient.instance().serverScope()).resolve(Minecraft.getInstance().player.getUUID().toString()).toAbsolutePath().normalize();
        Path value=path.toAbsolutePath().normalize();
        if(!value.startsWith(base) || value.equals(base))throw new IllegalStateException("工程施工记录不属于当前玩家");
        return value;
    }
    private static com.google.gson.JsonObject readCheckpoint(Path journal)throws Exception {
        Path file=checkedJournal(journal).resolve("checkpoint.json");
        if(!Files.isRegularFile(file))return null;
        if(Files.size(file)>1_000_000)throw new IOException("施工检查点过大");
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
    public static void resumeSelected()throws Exception {var p=selected();if(p==null)throw new IllegalStateException("请在自动建造页创建或选择建筑");resume(p.id());}
    public static void directPlacement(boolean enabled)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先暂停施工，再更改当前服务器打印模式");
        var p=selected();
        var saved=p==null || p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        if(p!=null && p.unresolvedOrder() || saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
            throw new IllegalStateException("请先核对当前未结清订单");
        data().directPlacement(scope(),enabled);
    }
    public static void bindCurrentMount(String id)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("请先按 Esc 暂停施工，再更换乐魂");
        var p=data().get(id);
        if(p==null || !p.scope().equals(scope()))throw new IllegalStateException("建筑不属于当前服务器和玩家");
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        var saved=p.journal().isEmpty()?null:readCheckpoint(Path.of(p.journal()));
        if(p.unresolvedOrder() || saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
            throw new IllegalStateException("当前建筑有未结清订单，需先回原乐魂核对，不能更换绑定");
        var gear=GhastEquipment.read(Minecraft.getInstance().player);
        if(!gear.driver() || !gear.harness() || !gear.chest())
            throw new IllegalStateException("请坐进合格乐魂驾驶位，核对安宁、稚形 III 挽具与延展 IV 装备");
        data().bindMount(id,gear.mount().toString());
    }
    public static void resume(String id)throws Exception {
        try{resumeChecked(id);}
        catch(Exception error){
            var p=data().get(id);
            if(!GhastBuilder.active() && p!=null && Minecraft.getInstance().player!=null && Minecraft.getInstance().level!=null && p.scope().equals(scope())) {
                data().interrupted(id,BuildFeedback.stopped("start","检查开工条件",FlightClient.message(error),p.layer(),p.unresolvedOrder()));
                dirty=true;flush();
            }
            org.slf4j.LoggerFactory.getLogger("flight_console").error("Could not resume building "+id,error);
            throw error;
        }
    }
    private static void resumeChecked(String id)throws Exception {
        if(GhastBuilder.active())throw new IllegalStateException("已有建筑正在施工，请先按 Esc 暂停");
        select(id);var p=Objects.requireNonNull(selected());
        if(!p.dimension().equals(FlightClient.instance().dimension()))throw new IllegalStateException("请进入建筑所在维度："+p.dimension());
        var gear=GhastEquipment.read(Minecraft.getInstance().player);
        if(!p.mount().isEmpty() && !p.mount().equals(String.valueOf(gear.mount())))throw new IllegalStateException("当前乐魂与工程绑定不同，请先点“更换乐魂”");
        for(var other:list())if(!other.id().equals(id) && !other.journal().isEmpty()) {
            var saved=readCheckpoint(Path.of(other.journal()));
            if(saved!=null && saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean())
                throw new IllegalStateException("建筑“"+other.name()+"”有未结清订单，请先回原建筑核对");
        }
        restore(p);GhastBuilder.start();
    }
    private static void restore(BuildProjectData.Project project)throws Exception {
        var manager=DataManager.getSchematicPlacementManager();var previous=manager.getSelectedSchematicPlacement();
        if(previous!=null && previous.toJson().equals(project.placement())) {
            if(!hash(previous.getSchematicFile()).equals(project.sourceSha256()))throw new IllegalStateException("投影源文件已修改，请重新创建建筑工程");
            manager.markAllPlacementsOfSchematicForRebuild(previous.getSchematic());
            return;
        }
        SchematicPlacement placement=null;
        for(var candidate:manager.getAllSchematicsPlacements())if(candidate.toJson().equals(project.placement())){placement=candidate;break;}
        boolean added=false;
        if(placement==null){placement=SchematicPlacement.fromJson(project.placement().deepCopy());if(placement==null)throw new IllegalStateException("建筑投影文件无法加载");added=true;}
        if(!hash(placement.getSchematicFile()).equals(project.sourceSha256()))throw new IllegalStateException("投影源文件已修改，请重新创建建筑工程");
        SchematicPlacement replaced=null;
        if(added && project.placement().has("hash_code"))for(var candidate:manager.getAllSchematicsPlacements()) {
            var json=candidate.toJson();
            if(json.has("hash_code") && json.get("hash_code").equals(project.placement().get("hash_code"))){replaced=candidate;break;}
        }
        if(replaced!=null)manager.removeSchematicPlacement(replaced);
        try {
            if(added)manager.addSchematicPlacement(placement,false);
            manager.setSelectedSchematicPlacement(placement);
            if(!project.fingerprint().equals(new GhastProjectionPlan().fingerprint()))throw new IllegalStateException("建筑投影的位置或变换无法还原");
            manager.markAllPlacementsOfSchematicForRebuild(placement.getSchematic());
        }catch(RuntimeException error){
            if(added)manager.removeSchematicPlacement(placement);
            if(replaced!=null)manager.addSchematicPlacement(replaced,false);
            manager.setSelectedSchematicPlacement(previous);throw error;
        }
    }
    public static void checkpoint(Map<String,?> state,Path journal) {
        var p=data().get(runningId);if(p==null)return;
        boolean unresolved=Boolean.TRUE.equals(state.get("unresolvedOrder"));
        String phase=String.valueOf(state.get("phase"));boolean urgent=!p.journal().equals(journal.toString())
            || unresolved!=p.unresolvedOrder() || phase.equals("paused") || phase.equals("complete");
        data().update(p.id(),phase,String.valueOf(state.get("status")),((Number)state.get("confirmed")).longValue(),
            state.get("remainingBlocks") instanceof Number n?n.longValue():p.remaining(),
            ((Number)state.get("layer")).intValue(),unresolved,String.valueOf(state.get("mount")),journal.toString());
        dirty=true;if(urgent)flush();
    }
    private static void flush(){
        try{data().save();dirty=false;nextSave=System.currentTimeMillis()+2000;problem="";}
        catch(IOException error){problem="建筑工程记录无法保存："+error.getMessage();nextSave=System.currentTimeMillis()+5000;
            org.slf4j.LoggerFactory.getLogger("flight_console").error(problem,error);}
    }
}
