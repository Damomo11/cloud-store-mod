package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;

import dev.cloudflight.FlightClient;
import com.google.gson.*;
import fi.dy.masa.litematica.materials.MaterialCache;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Client tick coordinator for one selected projection and one Happy Ghast. */
public final class GhastBuilder {
    private static GhastBuilder instance;
    private static boolean installed;
    private static volatile boolean running;
    private static final Minecraft MC=Minecraft.getInstance();
    private GhastBuildJournal journal;
    private GhastProjectionPlan plan;
    private GhastPrinter printer;
    private final GhastFlight flight=new GhastFlight();
    private final GhastInventory inventory=new GhastInventory();
    private GhastSupply supply;
    private UUID mountId;
    private HappyGhast observedMount;
    private int mountEntityId;
    private float mountHealth;
    private boolean mountWasHurt;
    private Object connection;
    private final GhastBuildMachine machine=new GhastBuildMachine();
    private String phase(){return machine.state().key();}
    private String beforePause="",status="未开始",afterBack="";
    private int ticks,age,stable,layer,lastRemaining,lastProgress,routeRound;
    private List<LayerRoute.Point> route=List.of();
    private int stop,clearanceRaises;
    private Map<Item,Long> supplyWindow=Map.of();
    private int supplyBatches;
    private long supplyStarted;
    private Map<String,Object> supplyCycle=Map.of();
    private double workY;
    private volatile long lastPlace;
    private volatile boolean printerPermitted;
    private volatile List<String> progress=List.of();
    private String progressStep="";
    private long progressStarted;
    private final NavigableMap<Integer,Map<BlockPos,BlockState>> targets=new TreeMap<>();
    private final Map<BlockPos,BlockState> echoed=new HashMap<>();
    private final Map<BlockPos,Integer> placeAttempts=new HashMap<>();
    private final Set<BlockPos> nativePlacement=new HashSet<>();
    private final Set<BlockState> nativePlacementStates=new HashSet<>();
    private final Map<BlockPos,GhastWorkMaterials.Requirement> workMaterials=new HashMap<>();
    private final Set<BlockPos> deferredPlacement=new HashSet<>();
    private GhastDeferredWork deferred=new GhastDeferredWork();
    private boolean retryingLayer,layerStarted,workHeightKnown,enteringLayer,finishingLayer;
    private int resumeLayer=Integer.MIN_VALUE;
    private double resumeHeight=Double.NaN;
    private BlockPos retryTarget;
    private Map<BlockPos,BlockState> current=Map.of();
    private long confirmed,totalTargets=-1;
    private long auditedRemaining=Long.MAX_VALUE;
    private int unchangedAudits;
    private final BuildUsageClock usageClock=new BuildUsageClock();
    private boolean reconciling;
    private Vec3 supplyPosition;
    private int supplyLayer;
    private boolean printAfterSupply;
    private boolean routeRefill;
    private boolean layerMaterialsChecked;
    private boolean continuous,resumeCruise;
    private Vec3 cruiseGoal;
    private double routeRadius;
    private double repairReturnY=Double.NaN;
    private String afterSettle="";
    private int continuousFailures,localVisibleSince,confirmationWaits;
    private long warningAt;
    private boolean projectionRepair;
    private String projectionFrom="";
    private int projectionAttempts;
    private BlockPos repairTarget;
    private GhastHorizontalRoute.Search repairSearch;
    private boolean repairUnloaded;

    public static void install() {
        if(installed)return;installed=true;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if(running && instance!=null) {
                var run=instance;run.recordUsage(run.phase(),true);run.tick();run.printerPermitted=permits();run.publishProgress();
            }
        });
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((message,overlay)->{
            if(!overlay && instance!=null && instance.supply!=null && MC.getConnection()==instance.connection)
                instance.supply.message(message.getString());
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> pause("客户端退出"));
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player,world,hand,hit)->{
            if(player!=MC.player || !permits())return net.minecraft.world.InteractionResult.PASS;
            var run=instance;var pos=hit.getBlockPos();
            var wanted=run.targetAt(pos);
            var required=wanted==null?ItemStack.EMPTY:run.requiredItem(pos,wanted);
            if(wanted==null || run.plan.matchesAt(pos,wanted,world.getBlockState(pos))
                    || !required.isEmpty() && !required.is(player.getItemInHand(hand).getItem())) {
                pos=pos.relative(hit.getDirection());wanted=run.targetAt(pos);
            }
            if(wanted==null)return net.minecraft.world.InteractionResult.PASS;
            if(!run.placeable(pos,wanted))return net.minecraft.world.InteractionResult.FAIL;
            int attempt=run.placeAttempts.merge(pos.immutable(),1,Integer::sum);
            var vec=hit.getLocation();
            run.recordLocal("place_intent",Map.of("target",pos.toShortString(),"clicked",hit.getBlockPos().toShortString(),
                "face",hit.getDirection().name(),"hit",List.of(vec.x,vec.y,vec.z),"held",player.getItemInHand(hand).toString(),
                "slot",player.getInventory().getSelectedSlot(),"wanted",wanted.toString(),"actualBefore",world.getBlockState(pos).toString(),
                "attempt",attempt,"camera",List.of(player.getYRot(),player.getXRot())));
            if(attempt>8) {
                run.recordLocal("placement_attempt_limit",Map.of("position",pos.toShortString(),"attempt",attempt,"wanted",wanted.toString()));
                run.deferPlacement(pos,"连续8次放置未确认");
                return net.minecraft.world.InteractionResult.FAIL;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
    }
    public static boolean active(){return running;}
    public static boolean pendingOrder(){return instance!=null && instance.supply!=null && instance.supply.pending();}
    public static fi.dy.masa.litematica.world.WorldSchematic projectionWorld(){return running && instance!=null && instance.plan!=null?instance.plan.projectedWorld():null;}
    public static String status(){return instance==null?"未开始":instance.status;}
    public static List<String> progress(){return instance==null?List.of():instance.progress;}
    public static Path logDirectory(){return instance==null || instance.journal==null?null:instance.journal.directory();}
    public static void start() throws Exception {
        install();
        if(running)throw new IllegalStateException("已有自动建造任务");
        dev.cloudflight.compat.AutomationCameraGuard.requireBody();
        BuildProjects.prepare();
        var project=BuildProjects.selected();var initialGear=GhastEquipment.read(MC.player);
        if(project!=null && !project.mount().isEmpty() && !project.mount().equals(String.valueOf(initialGear.mount())))
            throw new IllegalStateException("当前乐魂未通过工程开工检查，请检查坐骑与未结订单");
        boolean knownBack=project!=null && !project.journal().isEmpty() && initialGear.onBack()
            && project.mount().equals(String.valueOf(initialGear.mount()));
        if((!initialGear.driver() && !knownBack) || !initialGear.harness() || !initialGear.chest())
            throw new IllegalStateException("请坐进装备安宁、稚形 III 挽具的乐魂驾驶位，并穿延展 IV 胸甲或鞘翅；恢复时也可站在绑定乐魂背顶");
        var app=FlightClient.instance();
        if(app.flying() || app.repairing())throw new IllegalStateException("请先结束飞行或修装备任务");
        if(!app.warehouse().loggedIn() || app.warehouse().owner().isBlank() || !app.warehouse().owner().equals(app.warehouse().defaultOwner()))throw new IllegalStateException("请登录并选择本次默认云仓");
        if(instance!=null && instance.phase().equals("paused") && !BuildProjects.ownsJournal(instance.journal.directory())) {
            if(instance.supply!=null && instance.supply.pending())throw new IllegalStateException("原建筑有未结清订单，请先回原建筑核对");
            instance.journal.flush();instance=null;
        }
        if(instance!=null && instance.phase().equals("paused")) {
            if(MC.getConnection()==instance.connection && instance.plan.current() && instance.mountId.equals(initialGear.mount())){instance.resume();return;}
            if(instance.supply!=null && instance.supply.pending() && !instance.mountId.equals(initialGear.mount()))
                throw new IllegalStateException("原乐魂有未结清订单，需先核对，不能更换绑定");
            var prior=GhastEquipment.read(MC.player);
            knownBack=prior.onBack() && instance.mountId.equals(prior.mount());
            // A bot receipt can arrive after pause. Persist the latest in-memory order before reopening it.
            checkpoint();
            instance.journal.flush();
            if(!instance.journal.failure().isEmpty())throw new IllegalStateException("施工记录写入失败 "+instance.journal.failure());
            instance=null;
        }
        if(MC.player==null || MC.level==null || MC.gameMode==null)throw new IllegalStateException("请进入投影所在世界");
        if(!FabricLoader.getInstance().isModLoaded("litematica-printer"))throw new IllegalStateException("请启用已适配的 EMT 投影打印器");
        var equipment=GhastEquipment.read(MC.player);
        if((!equipment.driver() && !knownBack) || !equipment.harness() || !equipment.chest())throw new IllegalStateException("请坐进装备安宁、稚形 III 挽具的乐魂驾驶位，并穿延展 IV 胸甲或鞘翅");
        var run=new GhastBuilder();
        run.mountId=equipment.mount();run.connection=MC.getConnection();
        run.observeMount();
        run.plan=new GhastProjectionPlan();
        var base=FabricLoader.getInstance().getConfigDir().resolve("flight-console/build-runs")
            .resolve(app.serverScope()).resolve(MC.player.getUUID().toString());
        Path old=BuildProjects.previousJournal(base);
        String previousMount="";
        long priorMillis=project==null?0:BuildProjects.metric(BuildProjects.data().metrics(project.id()),"activeMillis");
        if(old!=null) {
            if(Files.isRegularFile(old.resolve("checkpoint.json"))) {
                var saved=JsonParser.parseString(Files.readString(old.resolve("checkpoint.json"))).getAsJsonObject();
                if(saved.has("mainLayer"))run.resumeLayer=saved.get("mainLayer").getAsInt();
                else if(saved.has("layer")&&!Set.of("scan","preflight").contains(dev.cloudflight.HubCloudApi.text(saved,"phase","")))run.resumeLayer=saved.get("layer").getAsInt();
                if(saved.has("workingHeight")){run.resumeHeight=saved.get("workingHeight").getAsDouble();if(!Double.isFinite(run.resumeHeight))throw new IllegalStateException("施工高度记录无效");}
                if(saved.has("deferredWork"))run.deferred=GhastDeferredWork.read(saved.getAsJsonObject("deferredWork"));
                else if(saved.has("layer") && !Set.of("scan","preflight").contains(dev.cloudflight.HubCloudApi.text(saved,"phase","")))run.deferred.completed(saved.get("layer").getAsInt()-1);
                if(project!=null && project.id().equals(dev.cloudflight.HubCloudApi.text(saved,"projectId","")))
                    priorMillis=Math.max(priorMillis,dev.cloudflight.HubCloudApi.number(saved,"activeMillis",0));
                if(saved.has("mount"))previousMount=saved.get("mount").getAsString();
                if(saved.has("unresolvedOrder") && saved.get("unresolvedOrder").getAsBoolean()) {
                    if(!saved.get("projection").getAsString().equals(run.plan.fingerprint())
                            || !saved.get("mount").getAsString().equals(run.mountId.toString()))
                        throw new IllegalStateException("上一工程有未决订单，需要先回原投影和乐魂核对");
                    run.supply=GhastSupply.recover(saved.getAsJsonObject("supply"));run.reconciling=true;
                    if(saved.has("supplyAnchor")) {
                        var anchor=saved.getAsJsonObject("supplyAnchor");var pos=anchor.getAsJsonArray("position");
                        double x=pos.get(0).getAsDouble(),y=pos.get(1).getAsDouble(),z=pos.get(2).getAsDouble();
                        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))throw new IllegalStateException("补货工位记录无效");
                        run.supplyPosition=new Vec3(x,y,z);run.supplyLayer=anchor.get("layer").getAsInt();
                        run.printAfterSupply=anchor.get("continuePrint").getAsBoolean();
                    }
                }
            }
        }
        run.usageClock.restore(priorMillis);
        run.journal=new GhastBuildJournal(BuildProjects.journalBase(base));
        int restored=run.deferred.recoverFrontier(run.resumeLayer,run.resumeHeight);
        if(restored!=run.resumeLayer){
            run.recordLocal("frontier_recovered",Map.of("previousLayer",run.resumeLayer,"layer",restored,"previousHeight",run.resumeHeight,"reason","旧版未到工作高度即推进楼层"));
            run.resumeLayer=restored;run.resumeHeight=Double.NaN;
        }
        if(!previousMount.isEmpty() && !previousMount.equals(run.mountId.toString()))
            run.journal.event("mount_changed",Map.of("previousMount",previousMount,"mount",run.mountId.toString(),"previousJournal",old.toString()));
        try(var build=GhastBuilder.class.getResourceAsStream("/assets/flight_console/build-target.json")) {
            if(build!=null)run.journal.event("client_build",Map.of("metadata",JsonParser.parseString(new String(build.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8))));
        }
        var source=fi.dy.masa.litematica.data.DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement().getSchematicFile();
        if(source!=null && Files.isRegularFile(source)) {
            Files.copy(source,run.journal.directory().resolve("projection.litematic"));
            run.journal.event("projection_source",Map.of("file",source.toString(),"sha256",HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)))));
        }
        instance=run;
        try {
            run.printer=new GhastPrinter();
            run.continuous=run.printer.continuous();run.flight.fixedCamera(run.continuous);
            GhastPacketTrace.install();
            running=true;
            run.transition("scan","核算投影与现场");
            BuildAutoResume.started();
            run.recordLocal("started",Map.of("projection",run.plan.fingerprint(),"mount",run.mountId.toString(),"position",position(),
                "equipment",equipment,"reach",MC.player.blockInteractionRange(),"inventory",GhastInventory.snapshot(),"clientVersion",
                FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString(),"mountState",run.mountState()));
            run.recordLocal("printer_mode",Map.of("continuous",run.continuous,"protocol",fi.dy.masa.litematica.util.PlacementHandler.getEffectiveProtocolVersion().toString()));
            MinecraftCompat.setScreen(MC,null);
            checkpoint();
        }catch(Exception | LinkageError failure){
            running=true;
            pause("启动失败 · "+FlightClient.message(failure));
            throw failure;
        }
    }
    private void resume() throws Exception {
        if(MC.player==null || MC.getConnection()!=connection || !plan.current())throw new IllegalStateException("世界或投影变化，需结束旧任务后重新核算");
        var equipment=GhastEquipment.read(MC.player);
        if(!equipment.harness() || !equipment.chest() || !mountId.equals(equipment.mount()))throw new IllegalStateException("请回到绑定乐魂并核对装备");
        observeMount();
        resumeLayer=layer;if(workHeightKnown)resumeHeight=workY;
        repairTarget=null;repairSearch=null;
        printer=new GhastPrinter();continuous=printer.continuous();flight.fixedCamera(continuous);continuousFailures=0;placeAttempts.clear();deferredPlacement.clear();
        printerPermitted=false;GhastPacketTrace.install();running=true;
        String next=supply!=null && supply.pending()?"supply":"scan";
        if(next.equals("supply"))back("supply");
        else {supply=null;printAfterSupply=false;supplyPosition=null;plan=new GhastProjectionPlan();transition("scan","恢复前重新核算全局材料与现场");}
        MinecraftCompat.setScreen(MC,null);recordLocal("resumed",Map.of("next",next));BuildAutoResume.started();
    }
    public static void pause(String reason) {
        if(instance==null || !running){if(reason.equals("玩家按下停止"))BuildAutoResume.cancelWaiting();return;}
        var run=instance;run.beforePause=run.phase();
        run.recordUsage(run.phase(),false);
        var stop=BuildFeedback.stopped(run.phase(),run.status,reason,run.layer,run.supply!=null && run.supply.pending());
        running=false;run.printerPermitted=false;run.moveState("paused",reason);run.status=reason;
        var cleanup=new ArrayList<String>();
        try{BuildAutoResume.paused(reason);}catch(Throwable e){cleanup.add("保存自动续建状态："+FlightClient.message(e));}
        try{run.flight.release();}catch(Throwable e){cleanup.add("释放移动输入："+FlightClient.message(e));}
        try{run.inventory.cancel();}catch(Throwable e){cleanup.add("归还盒子操作："+FlightClient.message(e));}
        try{if(run.printer!=null)run.printer.close();}catch(Throwable e){cleanup.add("恢复打印设置："+FlightClient.message(e));}
        try{FlightClient.instance().warehouse().buildingStopped();}catch(Throwable e){cleanup.add("停止云仓本地等待："+FlightClient.message(e));}
        stop=stop.withCleanup(cleanup);
        if(!cleanup.isEmpty())run.status+=" · 停止操作仍需核对，详见诊断";
        BuildProjects.interrupted(stop);
        run.publishProgress();
        run.recordLocal("paused",Map.of("reason",reason,"from",run.beforePause,"layer",run.layer,"interruption",stop,"cleanupFailures",cleanup));
        report(stop.advice().title()+" · "+BuildFeedback.phaseName(stop.phase())+" · "+reason+"\n"+stop.advice().next());
        if(!cleanup.isEmpty())report("停止时有操作尚未确认 · "+String.join("；",cleanup)+"。请保留现场并复制诊断。");
        checkpoint();run.journal.flush();
        if(!BuildProjects.warning().isEmpty())report(BuildProjects.warning()+"。工程索引尚未保存，请保留原文件并检查磁盘空间与权限。");
        if(!run.journal.failure().isEmpty())report("施工记录保存失败 · "+run.journal.failure()+"。请保留原文件并检查磁盘空间。");
        var project=BuildProjects.running();if(project!=null)BuildProjects.requestHistory(project.id(),true);
    }
    /** Local history plus the short HUD notice. No server chat message is sent. */
    public static void report(String message){
        FlightClient.instance().notifyUser(message.replace('\n',' '));
        if(MC.player!=null)MinecraftCompat.chat(MC).addClientSystemMessage(net.minecraft.network.chat.Component.literal("[自动建造] "+message));
    }
    public static void warning(String message){
        var run=instance;long now=System.currentTimeMillis();
        if(!running || run==null || now-run.warningAt<30000)return;
        run.warningAt=now;run.recordLocal("retry_notice",Map.of("phase",run.phase(),"message",message));
        report(message+"。正在按既有间隔重试，可按 Esc 暂停。");
    }
    public static void finishPaused() {
        if(running)pause("已结束本次任务");
        if(instance!=null && instance.supply!=null && instance.supply.pending())throw new IllegalStateException("有未结清订单，请先在原乐魂背上核对");
        instance=null;
    }
    private HappyGhast mount() {
        if(MC.player.getVehicle() instanceof HappyGhast g && g.getUUID().equals(mountId))return g;
        return MC.level.getEntitiesOfClass(HappyGhast.class,MC.player.getBoundingBox().inflate(32),g->g.getUUID().equals(mountId)).stream().findFirst().orElseThrow(() ->
            new IllegalStateException("绑定乐魂不在已加载范围"));
    }
    public static boolean onBack() {
        if(instance==null || MC.player==null)return false;
        var e=GhastEquipment.read(MC.player);
        return e.onBack() && e.mount().equals(instance.mountId);
    }
    public static boolean permits() {
        if(!running)return false;
        var run=instance;if(run==null)return false;
        // EMT also asks from Netty to reset its packet clock. World/entity reads belong to the client thread.
        if(!MC.isSameThread())return run.printerPermitted;
        if(!run.machine.prints(run.continuous,run.supply!=null&&run.supply.pending()) || MC.player==null || MC.level==null || MC.getConnection()!=run.connection)return false;
        if(run.continuous && run.phase().equals("cruise") && !GhastFlight.printHeight(run.mount().getY(),run.workY))return false;
        var equipment=GhastEquipment.read(MC.player);
        return MinecraftCompat.screen(MC)==null
            && !run.inventory.active() && run.plan.current() && run.mountId.equals(equipment.mount())
            && (equipment.driver() || equipment.onBack());
    }
    public static boolean continuousPrinting(){return running && instance!=null && instance.continuous;}
    public static boolean stationaryPrinting(){return running && instance!=null && instance.phase().equals("print");}
    public static Vec3 cameraMotion() {
        var run=instance;
        if(!running || run==null || !run.continuous || run.inventory.active() || MC.player==null
                || MC.player.getVehicle()!=run.observedMount || MC.getConnection()!=run.connection)return null;
        return run.phase().equals("cruise") || run.phase().equals("fly") || run.phase().equals("settle")
            ?run.observedMount.getDeltaMovement():null;
    }
    public static boolean nativePlacement(BlockPos pos,BlockState state) {
        return GhastPlacement.support(state)!=null && MC!=null && (!MC.isSameThread()
                || MC.level!=null && GhastPlacement.supportAt(MC.level,pos,state)!=null)
            || GhastPrinter.requiresLook(state) || instance!=null
            && (instance.nativePlacement.contains(pos) || instance.nativePlacementStates.contains(state));
    }
    public static boolean contains(BlockPos p) {
        var run=instance;
        if(!running || run==null)return false;
        var wanted=run.targetAt(p);
        return wanted!=null && (!MC.isSameThread() || run.placeable(p,wanted))
            && !(run.continuous && run.phase().equals("cruise")
                && (nativePlacement(p,wanted) && !GhastPlacement.faceOnly(wanted)
                    || MC.isSameThread() && run.stationaryPlacement(p,wanted)));
    }
    private BlockState targetAt(BlockPos p) {
        return current.get(p);
    }
    private boolean placeable(BlockPos p,BlockState wanted) {
        return !deferredPlacement.contains(p) && GhastProjectionPlan.canWork(MC.level,p,wanted);
    }
    private boolean rememberNative(BlockPos pos,BlockState wanted) {
        nativePlacementStates.add(wanted);
        return nativePlacement.add(pos.immutable());
    }
    public static void observeWorkItems(BlockPos pos,BlockState actual,Item[] items) {
        var run=instance;if(!permits() || run==null || run.targetAt(pos)==null)return;
        var next=GhastWorkMaterials.observe(actual,items);var previous=run.workMaterials.put(pos.immutable(),next);
        if(!next.equals(previous))record("printer_work_materials",Map.of("position",pos.toShortString(),"actual",actual.toString(),
            "items",next.items().stream().map(i->net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).toString()).toList()));
    }
    private GhastWorkMaterials.Requirement workAt(BlockPos pos) {
        var work=workMaterials.get(pos);return work!=null && work.current(MC.level.getBlockState(pos))?work:null;
    }
    private boolean toolHeld(Item item) {
        for(int slot=0;slot<36;slot++){
            var stack=MC.player.getInventory().getItem(slot);
            if(stack.is(item) && (!stack.isDamageableItem() || stack.getDamageValue()<stack.getMaxDamage()))return true;
        }
        return false;
    }
    private java.util.stream.Stream<Map.Entry<BlockPos,BlockState>> visibleTargets() {
        return current.entrySet().stream();
    }
    private void deferPlacement(BlockPos p,String reason) {
        var wanted=current.get(p);if(wanted==null)return;
        deferred.defer(p,wanted.toString(),reason,retryingLayer);current.remove(p);
        if(deferredPlacement.add(p.immutable()))recordLocal("placement_deferred",Map.of("position",p.toShortString(),"layer",layer,"reason",reason,"final",retryingLayer));
    }
    private void advanceLayer(int next) {
        for(var p:deferredPlacement)placeAttempts.remove(p);
        deferredPlacement.clear();
        layer=next;layerStarted=true;workHeightKnown=false;enteringLayer=finishingLayer=false;routeRefill=layerMaterialsChecked=false;current=new LinkedHashMap<>();
        var row=targets.get(layer);if(row!=null)row.forEach((p,state)->{if(!deferred.excluded(p))current.put(p,state);});
        routeRound=continuousFailures=confirmationWaits=0;
        route=List.of();stop=0;
    }
    public static void record(String type,Map<String,?> data) {
        var run=instance;if(run!=null && run.journal!=null)run.journal.event(type,data);
        if(run!=null && type.equals("place_packet"))run.lastPlace=System.currentTimeMillis();
    }
    private void recordLocal(String type,Map<String,?> data){journal.event(type,data);}
    private void recordUsage(String next,boolean active){
        for(var interval:usageClock.update(next,active,java.time.Instant.now(),System.nanoTime()))recordLocal("usage_interval",interval);
    }
    private void publishProgress() {
        String part=supply!=null && (phase().equals("supply") || phase().equals("preflight"))?supply.step()
            :inventory.active()?inventory.step():"";
        String step=phase()+"|"+part+"|"+layer+"|"+stop;
        if(retryingLayer)step+="|"+String.valueOf(repairTarget!=null?repairTarget:retryTarget);
        long now=System.currentTimeMillis();
        if(!step.equals(progressStep)) {
            progressStep=step;progressStarted=now;
            recordLocal("step_started",Map.of("phase",phase(),"step",part,"layer",layer,"stop",stop,"detail",status));
        }
        long seconds=Math.max(0,(now-progressStarted)/1000);
        String elapsed=seconds<60?seconds+" 秒":seconds/60+" 分 "+seconds%60+" 秒";
        long remaining=targets.values().stream().mapToLong(Map::size).sum();
        String place="Y"+layer+(route.isEmpty()?"":" · "+(continuous?"路线点 ":"工位 ")+Math.min(stop,route.size())+"/"+route.size());
        if(retryingLayer){
            String ys=current.keySet().stream().map(BlockPos::getY).distinct().sorted().map(y->"Y"+y).collect(java.util.stream.Collectors.joining("/"));
            place="主施工 Y"+layer+(ys.isEmpty()?" · 补放核对":" · 补放 "+ys);
        }
        String counts=phase().equals("verify")?"正在逐格回查整座建筑":!plan.done()?"材料及剩余数量核算中"
            :place+(retryingLayer?" · 补放剩 ":" · 本层剩 ")+current.size()+" · 总剩 "+remaining+" 格";
        if(phase().equals("complete"))remaining=0;
        else if(phase().equals("verify")&&plan.done())remaining=plan.targets().values().stream().mapToLong(Map::size).sum();
        progress=List.of("累计运行 · "+BuildProjectHistory.duration(usageClock.activeMillis()),
            BuildFeedback.progress(totalTargets,remaining),"当前 · "+status+" · "+elapsed,counts);
    }
    public static void blockEcho(BlockPos p,BlockState state) {
        if(!running || instance==null)return;
        var run=instance;
        var layer=run.plan.targets().get(p.getY());
        if(layer!=null && layer.containsKey(p)) {
            run.echoed.put(p.immutable(),state);
            record("server_block",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString()));
            var wanted=layer.get(p);
            if(run.continuous && run.placeAttempts.containsKey(p) && GhastPrinter.protocolRejected(wanted,state)
                    && run.rememberNative(p,wanted))
                record("printer_protocol_rejected",Map.of("position",p.toShortString(),"wanted",wanted.toString(),
                    "actual",state.toString(),"attempt",run.placeAttempts.get(p)));
            var remaining=run.targets.get(p.getY());
            if((remaining==null || !remaining.containsKey(p)) && !run.plan.matchesAt(p,layer.get(p),state)) {
                if(remaining==null){remaining=new LinkedHashMap<>();run.targets.put(p.getY(),remaining);}
                remaining.put(p.immutable(),layer.get(p));
                record("confirmed_block_changed",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString(),"activeLayer",run.layer));
            }
        }
    }
    public static void checkpoint() {
        var run=instance;if(run==null || run.journal==null)return;
        var state=new LinkedHashMap<String,Object>();
        state.put("machine",run.machine.snapshot());state.put("phase",run.phase());state.put("status",run.status);state.put("projection",run.plan.fingerprint());state.put("mount",run.mountId.toString());
        var project=BuildProjects.running();if(project!=null){state.put("projectId",project.id());state.put("projectName",project.name());}
        state.put("layer",run.layer);state.put("confirmed",run.confirmed);state.put("position",position());
        state.put("activeMillis",run.usageClock.activeMillis());
        state.put("deferredWork",run.deferred.snapshot());
        int main=run.layerStarted||run.retryingLayer||run.plan.done()?run.layer:run.resumeLayer;
        if(main!=Integer.MIN_VALUE)state.put("mainLayer",main);
        if(run.workHeightKnown)state.put("workingHeight",run.workY);
        else if(main==run.resumeLayer && Double.isFinite(run.resumeHeight))state.put("workingHeight",run.resumeHeight);
        long remaining=0;for(var row:run.targets.values())remaining+=row.size();state.put("remainingBlocks",remaining);
        if(run.supply!=null) {state.put("unresolvedOrder",run.supply.pending());state.put("order",run.supply.pendingOrder());state.put("supply",run.supply.checkpoint());}
        if(run.supplyPosition!=null)state.put("supplyAnchor",Map.of("position",List.of(run.supplyPosition.x,run.supplyPosition.y,run.supplyPosition.z),"layer",run.supplyLayer,"continuePrint",run.printAfterSupply));
        run.journal.checkpoint(state,MC.player==null?null:GhastInventory.snapshot());
        BuildProjects.checkpoint(state,run.journal.directory());
    }
    public static void persistIntent() {
        checkpoint();
        if(!BuildProjects.warning().isEmpty())throw new IllegalStateException(BuildProjects.warning());
        if(instance!=null) {
            instance.journal.flush();
            if(!instance.journal.failure().isEmpty())throw new IllegalStateException("订单意图记录失败 "+instance.journal.failure());
        }
    }
    private static List<Double> position(){return MC.player==null?List.of():List.of(MC.player.getX(),MC.player.getY(),MC.player.getZ());}
    private void moveState(String next,String detail) {
        try {recordLocal("state_transition",machine.move(GhastBuildMachine.State.read(next),supply!=null&&supply.pending(),detail,java.time.Instant.now(),System.nanoTime()));}
        catch(IllegalStateException error){recordLocal("state_transition_rejected",Map.of("phase",phase(),"next",next,"reason",error.getMessage()));throw error;}
    }
    private void transition(String next,String detail) {
        printerPermitted=false;
        moveState(next,detail);recordUsage(next,running);status=detail;age=stable=0;
        recordLocal("phase",Map.of("phase",next,"detail",detail,"layer",layer,"position",position()));
        checkpoint();
    }
    private void back(String next) {
        back(next,phase().equals("print") || phase().equals("cruise"));
    }
    private void back(String next,boolean continueHere) {
        if(next.equals("supply") && !phase().equals("paused") && !reconciling) {
            supplyPosition=null;supplyLayer=layer;printAfterSupply=continueHere;
            supplyWindow=Map.of();supplyBatches=0;supplyStarted=System.currentTimeMillis();supplyCycle=Map.of();
        }
        printer.pause();flight.release();afterBack=next;transition("back","下鞍并在乐魂背顶站稳");
    }
    private void checkSupplyPosition() {
        if(supplyPosition==null || layer!=supplyLayer || mount().position().distanceToSqr(supplyPosition)>.04)
            throw new IllegalStateException("补货期间工位或施工层发生变化，已停止自动走位");
    }
    private void observeMount() {
        observedMount=mount();mountEntityId=observedMount.getId();mountHealth=observedMount.getHealth();mountWasHurt=false;
        if(!observedMount.isAlive() || mountHealth<=0)throw new IllegalStateException("乐魂已无生命值，不能施工");
    }
    private Map<String,Object> mountState() {
        var g=observedMount;
        return Map.of("entityId",g.getId(),"health",g.getHealth(),"maxHealth",g.getMaxHealth(),"hurtTicks",g.hurtTime,
            "deathTicks",g.deathTime,"removed",g.isRemoved(),"removalReason",String.valueOf(g.getRemovalReason()),
            "inWall",g.isInWall(),"onFire",g.isOnFire(),"noAI",g.isNoAi());
    }
    public static boolean tracesEntity(int id) {
        if(!running)return false;
        var run=instance;return run!=null && run.mountEntityId==id;
    }
    public static void mountDamage(int id,net.minecraft.world.damagesource.DamageSource source,int causeId,int directId) {
        if(!tracesEntity(id))return;
        var run=instance;run.mountWasHurt=true;
        run.recordLocal("mount_damage",Map.of("entityId",id,"source",source.getMsgId(),"damageSource",source.toString(),
            "causeEntityId",causeId,"directEntityId",directId,
            "causeEntity",source.getEntity()==null?"unloaded":source.getEntity().getType()+" "+source.getEntity().getUUID(),
            "directEntity",source.getDirectEntity()==null?"unloaded":source.getDirectEntity().getType()+" "+source.getDirectEntity().getUUID(),
            "mountState",run.mountState()));
    }
    private void checkMountHealth() {
        float health=observedMount.getHealth();
        if(mountWasHurt || health<mountHealth || !observedMount.isAlive() || observedMount.isRemoved()) {
            recordLocal("mount_unsafe",Map.of("previousHealth",mountHealth,"mountState",mountState(),"damageSignal",mountWasHurt));
            throw new IllegalStateException(observedMount.isRemoved()?"绑定乐魂已消失，施工已暂停":"乐魂受伤，已停止施工以免继续受损");
        }
        mountHealth=health;
    }
    private void tick() {
        try {
            ticks++;age++;
            dev.cloudflight.compat.AutomationCameraGuard.requireBody();
            if(MC.player==null || MC.level==null || MC.getConnection()!=connection)throw new IllegalStateException("客户端连接变化");
            if(!journal.failure().isEmpty())throw new IllegalStateException("施工记录写入失败 "+journal.failure());
            var equipment=GhastEquipment.read(MC.player);
            if(!equipment.chest())throw new IllegalStateException("延展 IV 装备被更换");
            if(MC.player.getHealth()<10)throw new IllegalStateException("角色生命值过低");
            if(MC.player.getFoodData().getFoodLevel()<=6)throw new IllegalStateException("角色需要补充食物");
            GhastPacketTrace.drain();
            checkMountHealth();
            if(!plan.current()){repairProjection();return;}
            if(ticks%20==0) {
                recordLocal("sample",Map.of("phase",phase(),"layer",layer,"remaining",current.size(),"confirmed",confirmed,"position",position(),
                    "mountPosition",mount().position().toString(),"pose",equipment.pose(),"health",MC.player.getHealth(),"inventory",GhastInventory.snapshot(),
                    "flight",Map.of("velocity",mount().getDeltaMovement().toString(),"mountYaw",mount().getYRot(),"playerYaw",MC.player.getYRot(),
                        "playerPitch",MC.player.getXRot(),"target",String.valueOf(flight.goal()),
                        "selectedSlot",MC.player.getInventory().getSelectedSlot(),"heldItem",MC.player.getMainHandItem().toString(),
                        "mountEntityId",mount().getId(),"playerEntityId",MC.player.getId(),"mountState",mountState())));
                checkpoint();
            }
            if(MinecraftCompat.screen(MC)!=null && !inventory.active())throw new IllegalStateException("玩家打开界面，施工交还手动操作");
            switch(phase()) {
                case "projection" -> finishProjectionRepair();
                case "scan" -> scan();
                case "back" -> {
                    var ghast=mount();
                    if(equipment.driver()) {
                        if(continuous && ghast.getDeltaMovement().lengthSqr()>1e-8) {
                            flight.coast();status="补货前先停止移动，再下鞍站稳";
                            if(age>200)throw new IllegalStateException("补货前乐魂未能停稳");
                            return;
                        }
                        if(!MC.level.noCollision(MC.player,flight.riderSpace(ghast)))throw new IllegalStateException("乐魂背顶头顶空间不足，无法安全下鞍，请先移至开阔位置");
                        flight.dismount();return;
                    }
                    flight.release();
                    if(onBack()) { if(++stable>=8) {
                        if(afterBack.equals("supply") && supplyPosition==null) {
                            supplyPosition=ghast.position();supplyLayer=layer;
                            recordLocal("supply_anchor",Map.of("layer",layer,"position",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"continuePrint",printAfterSupply,"stop",stop));
                        }
                        transition(afterBack,"背顶站稳，执行"+afterBack);
                    } }
                    else { stable=0;if(age>160)throw new IllegalStateException("下鞍后未能站在乐魂背顶"); }
                }
                case "preflight" -> {
                    if(supply==null)supply=GhastSupply.direct(allDemand(),true);
                    supply.tick();status="核料与合成 · "+supply.status();
                    if(supply.ready()){supply=null;transition("choose","全部用料已核实，规划当前层");}
                }
                case "supply" -> supply();
                case "choose" -> choose();
                case "arm" -> {
                    if(equipment.driver() && mountId.equals(equipment.mount())) {
                        flight.release();
                        if(!supplyCycle.isEmpty()){
                            var cycle=new LinkedHashMap<String,Object>(supplyCycle);cycle.put("elapsedMs",supplyStarted==0?0:Math.min(1_000_000_000L,Math.max(0,System.currentTimeMillis()-supplyStarted)));
                            recordLocal("supply_cycle_finished_v1",cycle);supplyCycle=Map.of();
                        }
                        if(printAfterSupply) {
                            checkSupplyPosition();printAfterSupply=false;lastProgress=ticks;lastRemaining=current.size();
                            printer.layer(layer);
                            if(continuous && resumeCruise && cruiseGoal!=null)resumeCruise("原位补货完成，继续沿路打印");
                            else {transition("print","原位补货完成，继续当前工位");printer.print();}
                            recordLocal("supply_same_stop_resumed",Map.of("layer",layer,"position",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"stop",stop));
                        }else beginRoute();
                        return;
                    }
                    // Mount prediction can report a passenger before the server confirms the driving seat.
                    if(MC.player.getVehicle() instanceof HappyGhast g && g.getUUID().equals(mountId)) {
                        flight.release();
                        if(age>160)throw new IllegalStateException("重新骑乘未获服务端驾驶位确认");
                        if(age%20==0)recordLocal("mount_confirmation_wait",Map.of("ticks",age,"mount",mountId.toString(),"pose",equipment.pose()));
                        return;
                    }
                    if(!onBack())throw new IllegalStateException("请站在绑定乐魂背顶");
                    if(age%15==1)flight.mount(mount());
                    if(age>160)throw new IllegalStateException("重新骑乘未获服务端确认");
                }
                case "fly" -> {
                    if(!equipment.driver() || !mountId.equals(equipment.mount()))throw new IllegalStateException("飞行时失去绑定乐魂驾驶位");
                    if(prepareRepairRoute())return;
                    if(flight.move(mount())) {
                        flight.release();
                        if(enteringLayer){enteringLayer=false;nextStop();return;}
                        if(raiseForPlacement(equipment))return;
                        lastProgress=ticks;lastRemaining=current.size();transition("print","在工位范围打印");printer.print();
                    }
                }
                case "cruise" -> cruise(equipment);
                case "settle" -> {
                    printer.pause();flight.coast();
                    if((!equipment.driver() && !onBack()) || !mountId.equals(equipment.mount()))throw new IllegalStateException("停稳时失去绑定乐魂");
                    if(age>200)throw new IllegalStateException("乐魂未能停稳，已暂停");
                    if(mount().getDeltaMovement().lengthSqr()>1e-8){stable=0;return;}
                    if(++stable<3)return;
                    if(afterSettle.equals("supply")){supply=null;back("supply",true);}
                    else if(afterSettle.equals("arm"))transition("arm","交互完成，回到驾驶位");
                    else {lastProgress=ticks;transition("print","停稳后处理放置或状态修正");printer.print();}
                }
                case "recover_flight" -> {
                    flight.release();
                    if(!equipment.driver() || !equipment.harness() || !mountId.equals(equipment.mount()))throw new IllegalStateException("等待停稳时失去绑定乐魂驾驶位");
                    if(age>200)throw new IllegalStateException("乐魂未能在十秒内停稳");
                    if(age<40 || mount().getDeltaMovement().lengthSqr()>.001225){stable=0;return;}
                    if(++stable>=5)transition("arm","乐魂已停稳，重新规划当前层工位");
                }
                case "confirm" -> confirm();
                case "print" -> print(equipment);
                case "unpack","packing" -> {
                    printer.pause();inventory.tick();status="结清先前物品操作 · "+inventory.status();
                    if(!inventory.active())transition("choose","先前物品操作已结清，重新核对施工材料");
                }
                case "verify" -> verify();
                default -> throw new IllegalStateException("未知施工阶段 "+phase());
            }
        }catch(Throwable failure) {
            if((retryingLayer||finishingLayer) && retryTarget!=null && GhastRecovery.retryFlight(failure.getMessage(),0)){
                var gear=GhastEquipment.read(MC.player);
                if(gear.driver() && mountId.equals(gear.mount())){deferPlacement(retryTarget,failure.getMessage());printer.pause();flight.coast();nextStop();return;}
            }
            if((phase().equals("fly") || phase().equals("cruise")) && failure instanceof IllegalStateException
                    && GhastRecovery.retryFlight(failure.getMessage(),routeRound)) {
                var equipment=GhastEquipment.read(MC.player);
                if(equipment.driver() && equipment.harness() && equipment.chest() && mountId.equals(equipment.mount())) {
                    flight.release();printer.pause();
                    recordLocal("flight_recovery_wait",Map.of("attempt",routeRound+1,"reason",failure.getMessage(),"layer",layer));
                    transition("recover_flight","通道受阻或移动停滞，停稳后重规划当前层");return;
                }
            }
            recordLocal("failure",Map.of("exception",failure.getClass().getName(),"reason",FlightClient.message(failure),"trace",Arrays.toString(failure.getStackTrace())));
            pause(FlightClient.message(failure));
        }
    }
    private void scan()throws Exception {
        plan.tick();status=plan.progress();
        if(!plan.done())return;
        if(plan.unknown()>0 || plan.unknownCost()>0)throw new IllegalStateException("投影仍有待勘测或用料未知格 "+plan.omissions());
        BuildProjects.recordMaterials(plan);
        if(!reconciling)BuildProjects.requireCapacity(plan);
        var blockers=BuildProjects.blockers(onBack());if(!blockers.isEmpty())throw new IllegalStateException(String.join("；",blockers));
        targets.clear();
        routeRound=0;deferredPlacement.clear();placeAttempts.clear();
        plan.targets().forEach((y,map)->targets.put(y,new LinkedHashMap<>(map)));
        totalTargets=plan.totalTargets();
        if(!targets.isEmpty() && !reconciling && !deferred.retrying()){
            int previous=resumeLayer;
            resumeLayer=GhastProjectionPlan.startingLayer(targets,plan.highestPlaced()).orElse(plan.highestPlaced());
            if(resumeLayer!=previous)resumeHeight=Double.NaN;
            recordLocal("starting_layer_selected",Map.of("layer",resumeLayer,"highestPlaced",plan.highestPlaced(),"reason","按投影内已有方块的最高层接续，无已建方块则从最低未建层开始"));
        }
        reconcileDeferred();
        seedNativeRepairs();
        recordLocal("projection_scanned",Map.of("targets",targets.values().stream().mapToLong(Map::size).sum(),"materials",GhastSupply.ids(allDemand())));
        if(targets.isEmpty() && !reconciling){complete();return;}
        retryingLayer=finishingLayer=routeRefill=layerMaterialsChecked=false;layerStarted=false;workHeightKnown=false;current=new LinkedHashMap<>();
        layer=reconciling && supplyPosition!=null?supplyLayer:resumeLayer!=Integer.MIN_VALUE?resumeLayer:targets.isEmpty()?0:targets.firstKey();
        if(deferred.retrying()){
            retryingLayer=true;for(var pos:deferred.beginRetry()){var row=targets.get(pos.getY());if(row!=null&&row.containsKey(pos))current.put(pos,row.get(pos));}
            layer=deferred.completedThrough();workY=deferred.retryHeight();workHeightKnown=true;
        }
        printer.layer(layer);
        if(current.isEmpty())printAfterSupply=false;
        back(reconciling?"supply":"preflight");
    }
    private void repairProjection()throws Exception {
        printer.pause();flight.release();
        if(!projectionRepair){projectionRepair=true;projectionFrom=phase();projectionAttempts=0;transition("projection","投影被关闭或改变，停止打印并恢复工程投影");}
        if(inventory.active()){inventory.tick();status="先完成当前物品操作，再恢复工程投影";return;}
        if(++projectionAttempts>3)throw new IllegalStateException("工程投影连续恢复仍不稳定，请关闭干扰投影的操作后继续");
        BuildProjects.restoreBoundProjection();plan=new GhastProjectionPlan();
        recordLocal("projection_restore_started",Map.of("from",projectionFrom,"attempt",projectionAttempts));
    }
    private void finishProjectionRepair()throws Exception {
        printer.pause();flight.release();plan.tick();status="恢复工程投影并重新核对现场 · "+plan.progress();if(!plan.done())return;
        if(plan.unknown()>0 || plan.unknownCost()>0)throw new IllegalStateException("投影恢复后仍有未加载区域、重叠或未知用料 · "+plan.omissions());
        BuildProjects.recordMaterials(plan);
        if(BuildProjects.data().firstStart(BuildProjects.selected().id()))BuildProjects.requireCapacity(plan);
        targets.clear();plan.targets().forEach((y,row)->targets.put(y,new LinkedHashMap<>(row)));
        totalTargets=plan.totalTargets();
        seedNativeRepairs();
        reconcileDeferred();boolean materialOperation=supply!=null;
        if(materialOperation && supplyPosition!=null)layer=supplyLayer;
        current=new LinkedHashMap<>();
        if(retryingLayer){for(var pos:deferred.beginRetry()){var row=targets.get(pos.getY());if(row!=null&&row.containsKey(pos))current.put(pos,row.get(pos));}}
        else {var row=targets.get(layer);if(row!=null)row.forEach((pos,state)->{if(!deferred.excluded(pos))current.put(pos,state);});}
        resumeCruise=false;cruiseGoal=null;routeRound=0;projectionRepair=layerMaterialsChecked=false;
        recordLocal("projection_restored",Map.of("from",projectionFrom,"remaining",targets.values().stream().mapToLong(Map::size).sum(),"pendingOrder",supply!=null&&supply.pending()));
        var p=BuildProjects.running();if(p!=null)BuildProjects.log(p,"projection_restored","已恢复绑定投影并重新核对现场",Map.of("from",projectionFrom));
        if(projectionFrom.equals("scan")||projectionFrom.equals("preflight")||projectionFrom.equals("back")&&afterBack.equals("preflight"))back("preflight",false);
        else if(materialOperation){reconciling=true;if(supplyPosition==null){supplyPosition=mount().position();supplyLayer=layer;}back("supply",printAfterSupply);}
        else {supply=null;printAfterSupply=false;transition("choose","工程投影已恢复，重新规划当前层");}
    }
    private Map<Item,Long> allDemand() {
        var blocks=new LinkedHashMap<BlockPos,BlockState>();
        targets.values().forEach(row->row.forEach((p,state)->{if(!deferred.failed(p))blocks.put(p,state);}));
        return layerDemand(blocks);
    }
    private Map<Item,Long> windowDemand() {
        var candidates=visibleTargets().filter(e->!plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))).toList();
        var blocks=new LinkedHashMap<BlockPos,BlockState>();double reach=MC.player.blockInteractionRange()-.25;
        int slots=Math.max(1,GhastMaterialWindow.receiptSlots(GhastInventory.workingSlots(plan.buildItems())));
        int blockLimit=Math.multiplyExact(slots,plan.buildItems().stream().mapToInt(i->i.getDefaultInstance().getMaxStackSize()).max().orElse(64));
        candidates.stream().filter(e->MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach)
            .sorted(Comparator.comparingDouble(e->MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(e.getKey())))).limit(blockLimit)
            .forEach(e->blocks.put(e.getKey(),e.getValue()));
        double futureEyeY=(routeRadius>0?workY:layer+1.3)+MC.player.getEyeY()-mount().getY();
        double radius=routeRadius>0?routeRadius:Math.max(.5,reach-3);
        var futureRoute=LayerRoute.plan(candidates.stream().map(e->new LayerRoute.Point(e.getKey().getX()+.5,e.getKey().getZ()+.5)).toList(),
            new LayerRoute.Point(mount().getX(),mount().getZ()),radius,4).stops();
        int plannedStops=0;
        for(int i=0;i<futureRoute.size() && blocks.size()<blockLimit;i++){
            plannedStops=i+1;
            var point=futureRoute.get(i);
            candidates.stream().filter(e->!blocks.containsKey(e.getKey()) && Math.abs(futureEyeY-e.getKey().getY()-.5)<reach
                    && Math.hypot(e.getKey().getX()+.5-point.x(),e.getKey().getZ()+.5-point.z())<=radius)
                .sorted(Comparator.comparingDouble(e->Math.hypot(e.getKey().getX()+.5-point.x(),e.getKey().getZ()+.5-point.z())))
                .limit(blockLimit-blocks.size()).forEach(e->blocks.put(e.getKey(),e.getValue()));
        }
        if(futureRoute.isEmpty() || blocks.isEmpty())candidates.stream().filter(e->!blocks.containsKey(e.getKey()))
            .sorted(Comparator.comparingDouble(e->MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(e.getKey()))))
            .limit(blockLimit-blocks.size()).forEach(e->blocks.putIfAbsent(e.getKey(),e.getValue()));
        int routeBlocks=blocks.size();
        // Support readiness controls execution, not supplies: reserve this layer's later attachments too.
        current.forEach((pos,state)->{
            if(!plan.matchesAt(pos,state,MC.level.getBlockState(pos)))blocks.putIfAbsent(pos,state);
        });
        var needed=layerDemand(blocks);var demand=new LinkedHashMap<Item,Long>();
        GhastWorkBatch.plan(needed,needed,slots,i->i.getDefaultInstance().getMaxStackSize())
            .forEach((item,n)->demand.put(item,n.longValue()));
        recordLocal("direct_supply_route_planned",Map.of("layer",layer,"fromStop",0,"throughStop",plannedStops,
            "blocks",routeBlocks,"layerTargets",current.size(),"blockLimit",blockLimit,"workingSlots",slots,"pickupSlots",GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots()),"demand",GhastSupply.ids(demand)));
        return demand;
    }
    private void seedNativeRepairs(){
        targets.values().forEach(row->row.forEach((p,state)->{
            if(GhastPrinter.protocolRejected(state,MC.level.getBlockState(p)))rememberNative(p,state);
        }));
    }
    private ItemStack requiredItem(BlockPos pos,BlockState wanted){
        var work=workAt(pos);if(work!=null)return new ItemStack(work.preferred(MC.player.getMainHandItem().getItem()));
        if(GhastBuildTools.toggleOnly(wanted,MC.level.getBlockState(pos)))return ItemStack.EMPTY;
        return GhastBuildTools.ignitionRequired(wanted,MC.level.getBlockState(pos))?new ItemStack(Items.FIRE_CHARGE)
            :MaterialCache.getInstance().getRequiredBuildItemForState(wanted);
    }
    private void supply()throws Exception {
        checkSupplyPosition();
        if(inventory.active())throw new IllegalStateException("补货前盒子操作尚未对账，请保留现场");
        if(supply==null){
            if(!reconciling){
                prune();
                if(current.isEmpty() || awaitingConfirmation()){
                    supplyWindow=Map.of();printAfterSupply=false;
                    transition(current.isEmpty()?"choose":"confirm","补料前已完成当前层放置，先核对服务端确认");return;
                }
                if(!hasPlaceableTarget()){
                    supplyWindow=Map.of();printAfterSupply=false;
                    transition("choose","剩余位置当前不可施工，先核对放置条件而非重复补货");return;
                }
            }
            if(supplyWindow.isEmpty())supplyWindow=windowDemand();
            if(supplyWindow.isEmpty())throw new IllegalStateException("当前路线没有可补充的用料，请重新核对现场");
            supply=GhastSupply.direct(supplyWindow,false);
        }
        supply.tick();status=(reconciling?"背顶核对原单":"背顶云仓批量补货")+" · "+supply.status();
        if(!supply.ready())return;
        if(reconciling)BuildProjects.requireCapacity(plan);
        supply=null;
        supplyBatches++;
        var have=GhastInventory.counts(false);
        long missing=supplyWindow.entrySet().stream().mapToLong(e->Math.max(0,e.getValue()-have.getOrDefault(e.getKey(),0L))).sum();
        var cycle=Map.<String,Object>of("retry",supplyBatches,"elapsedMs",supplyStarted==0?0:Math.max(0,System.currentTimeMillis()-supplyStarted),
            "count",1,"remaining",missing,"itemTypes",supplyWindow.size(),"outcome",reconciling?"original_reconciled":missing==0?"window_ready":"capacity_reached");
        recordLocal("supply_materials_ready_v1",cycle);
        supplyWindow=Map.of();
        // Recovered orders retain their delivery anchor, but not the old route or work height.
        if(reconciling){reconciling=false;printAfterSupply=false;supplyPosition=null;plan=new GhastProjectionPlan();transition("scan","原单已结清，重新核对全局材料与施工路线");}
        else{reconciling=false;supplyCycle=cycle;transition("arm","本批散装用料已核对，回到驾驶位施工");}
    }
    private Map<Item,Long> layerDemand(Map<BlockPos,BlockState> blocks) {
        var result=new LinkedHashMap<Item,Long>();
        var auxiliary=new LinkedHashMap<Item,Long>();var loose=GhastInventory.counts(false);
        for(var entry:blocks.entrySet()) {
            var state=entry.getValue();
            if(state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                && state.getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER)continue;
            if(state.getBlock() instanceof net.minecraft.world.level.block.BedBlock
                && state.getValue(net.minecraft.world.level.block.BedBlock.PART)==net.minecraft.world.level.block.state.properties.BedPart.HEAD)continue;
            if(GhastBuildTools.wantsIgnition(state))result.merge(Items.FIRE_CHARGE,1L,Long::sum);
            if(GhastBuildTools.ignitionRequired(state,MC.level.getBlockState(entry.getKey())))continue;
            var actual=MC.level.getBlockState(entry.getKey());
            GhastWorkMaterials.remaining(MaterialCache.getInstance().getItems(state),actual.isAir()?List.of():MaterialCache.getInstance().getItems(actual))
                .forEach((item,n)->result.merge(item,n,Long::sum));
            var work=workAt(entry.getKey());
            if(work!=null && !work.ready(loose,this::toolHeld) && !work.items().isEmpty()){
                var item=work.items().getFirst();
                auxiliary.merge(item,1L,item.getDefaultInstance().isDamageableItem()?Math::max:Long::sum);
            }
        }
        auxiliary.forEach((item,n)->result.merge(item,n,Math::max));
        return result;
    }
    private void prune() {
        var completed=new ArrayList<BlockPos>();
        for(var e:visibleTargets().toList()) {
            var actual=MC.level.getBlockState(e.getKey());
            var echo=echoed.get(e.getKey());
            if(echo!=null && plan.matchesAt(e.getKey(),e.getValue(),echo) && plan.matchesAt(e.getKey(),e.getValue(),actual))completed.add(e.getKey());
        }
        var placedItems=new LinkedHashMap<String,Long>();
        for(var p:completed)if(placeAttempts.containsKey(p))placedItems.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(targetAt(p).getBlock()).toString(),1L,Long::sum);
        long placed=placedItems.values().stream().mapToLong(Long::longValue).sum();
        for(var p:completed){targets.get(p.getY()).remove(p);current.remove(p);deferred.resolved(p);echoed.remove(p);placeAttempts.remove(p);nativePlacement.remove(p);workMaterials.remove(p);deferredPlacement.remove(p);}
        var rows=targets.headMap(layer,true).entrySet().iterator();
        while(rows.hasNext()) {
            var row=rows.next();
            if(row.getValue().isEmpty()) {
                recordLocal("layer_completed",Map.of("layer",row.getKey(),"confirmed",confirmed+completed.size()));
                rows.remove();
            }
        }
        if(!completed.isEmpty()) {
            confirmed+=completed.size();lastProgress=ticks;routeRound=0;continuousFailures=confirmationWaits=0;
            recordLocal("blocks_confirmed",Map.of("layer",layer,"positions",completed.stream().map(BlockPos::toShortString).toList(),"remaining",current.size(),"total",confirmed,"placed",placed,"items",placedItems));
        }
    }
    private void choose() {
        if(continuous)flight.coast();prune();
        for(var e:deferred.entries())if(MC.level.hasChunkAt(e.pos())){
            var row=targets.get(e.pos().getY());
            if(row!=null && row.containsKey(e.pos()) && plan.matchesAt(e.pos(),row.get(e.pos()),MC.level.getBlockState(e.pos()))){row.remove(e.pos());current.remove(e.pos());deferred.resolved(e.pos());}
        }
        if(current.isEmpty()){
            finishingLayer=layerMaterialsChecked=false;
            if(retryingLayer){deferred.finishRetry();retryingLayer=false;retryTarget=null;}
            else if(layerStarted && layer>deferred.completedThrough()){
                deferred.completed(layer);recordLocal("layer_processed",Map.of("layer",layer,"deferred",deferred.entries().size()));
            }
            layerStarted=false;
            var due=deferred.beginRetry();
            if(!due.isEmpty()){
                retryingLayer=true;current=new LinkedHashMap<>();
                for(var pos:due){var row=targets.get(pos.getY());if(row!=null&&row.containsKey(pos))current.put(pos,row.get(pos));else deferred.resolved(pos);}
                if(!Double.isFinite(deferred.retryHeight()))deferred.retryHeight(mount().getY());
                workY=deferred.retryHeight();workHeightKnown=true;
                recordLocal("deferred_retry_started",Map.of("afterLayer",layer,"count",current.size(),"height",workY));
                if(current.isEmpty()){transition("choose","缓存已在现场完成，继续向上施工");return;}
            }else{
                var next=targets.entrySet().stream().filter(e->e.getKey()>deferred.completedThrough()
                    && e.getValue().keySet().stream().anyMatch(p->!deferred.excluded(p))).findFirst();
                if(next.isEmpty()){deferred.finishTop();transition("verify","正常施工结束，核对已放置与遗留清单");return;}
                // Empty physical layers also complete the preceding cache's Y+1 dependency.
                if(next.get().getKey()>deferred.completedThrough()+1L && deferred.completedThrough()!=Integer.MIN_VALUE){
                    deferred.completed(next.get().getKey()-1);transition("choose","跨过无施工目标的高度，检查到期补放");return;
                }
                advanceLayer(next.get().getKey());
            }
        }
        for(var e:List.copyOf(current.entrySet())){
            if(!MC.level.hasChunkAt(e.getKey())){status="等待当前工位区块加载";if(age>200)throw new IllegalStateException(status);return;}
            if(retryingLayer && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))
                    && !placeable(e.getKey(),e.getValue()))deferPlacement(e.getKey(),"上层完成后仍不满足支撑或放置条件");
        }
        if(current.isEmpty()){transition("choose","本批无法放置位置已记录，继续向上");return;}
        if(awaitingConfirmation()){printer.pause();flight.coast();transition("confirm","本层已放置，等待服务端确认");return;}
        if(!hasPlaceableTarget()){
            for(var e:List.copyOf(current.entrySet()))if(!plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                deferPlacement(e.getKey(),"本层施工后仍不满足支撑或放置条件");
            transition("choose","本层仅剩暂不可放置位置，已记录后继续");return;
        }
        var loose=GhastInventory.counts(false);
        if(!layerMaterialsChecked){
            var window=windowDemand();layerMaterialsChecked=true;
            if(window.entrySet().stream().anyMatch(e->loose.getOrDefault(e.getKey(),0L)<e.getValue())){
                routeRefill=false;supply=null;back("supply");supplyWindow=window;return;
            }
        }
        if(routeRefill || !hasLayerMaterial(loose)) {routeRefill=false;supply=null;back("supply");return;}
        transition("arm",retryingLayer?"保持当前高度，准备补试缓存位置":"准备前往施工工位");
    }
    private void confirm(){
        printer.pause();flight.coast();prune();
        if((retryingLayer||finishingLayer)&&retryTarget!=null&&!current.containsKey(retryTarget)){
            retryTarget=null;transition("choose","当前目标已获确认，继续处理本层剩余");return;
        }
        if(current.isEmpty())transition("choose","本层服务端确认完成");
        else if(age>80){
            recordLocal("continuous_confirmation_timeout",Map.of("layer",layer,"remaining",current.size(),"attempt",++confirmationWaits));
            if(confirmationWaits>2)throw new IllegalStateException("已放置方块持续未获服务端确认，保留本层与原单，请检查连接后继续");
            transition("choose","确认超时，重新核对未确认部分");
        }
    }
    private boolean hasLayerMaterial(Map<Item,Long> loose){
        return current.entrySet().stream().anyMatch(e->placeable(e.getKey(),e.getValue()) && hasWorkMaterial(e,loose)
            && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
    }
    private boolean hasPlaceableTarget(){
        return current.entrySet().stream().anyMatch(e->placeable(e.getKey(),e.getValue())
            && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
    }
    private boolean awaitingConfirmation(){
        return !current.isEmpty() && current.entrySet().stream().allMatch(e->plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
    }
    private boolean hasWorkMaterial(Map.Entry<BlockPos,BlockState> target,Map<Item,Long> loose){
        var work=workAt(target.getKey());if(work!=null)return work.ready(loose,this::toolHeld);
        if(GhastBuildTools.toggleOnly(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        if(GhastProjectionPlan.requiresRepair(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        var item=requiredItem(target.getKey(),target.getValue());
        if(!item.isEmpty())return loose.getOrDefault(item.getItem(),0L)>0;
        return MaterialCache.getInstance().getItems(target.getValue()).stream().anyMatch(part->!part.isEmpty() && loose.getOrDefault(part.getItem(),0L)>0);
    }
    private void beginRoute() {
        repairTarget=null;repairSearch=null;repairReturnY=Double.NaN;enteringLayer=false;
        printer.layer(layer);
        var ghast=mount();
        if(retryingLayer||finishingLayer){
            if(retryingLayer){workY=deferred.retryHeight();workHeightKnown=true;}
            route=List.of();stop=0;nextStop();return;
        }
        double collisionTop=1;
        for(var e:current.entrySet()) {
            var shape=e.getValue().getCollisionShape(plan.projectedWorld(),e.getKey());
            if(!shape.isEmpty())collisionTop=Math.max(collisionTop,shape.max(net.minecraft.core.Direction.Axis.Y));
            if(e.getValue().getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                    && e.getValue().getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER)
                collisionTop=Math.max(collisionTop,2);
        }
        workY=layer+collisionTop+.3;
        if(resumeLayer==layer && Double.isFinite(resumeHeight))workY=Math.max(workY,resumeHeight);
        resumeHeight=Double.NaN;workHeightKnown=true;
        double eyeOffset=MC.player.getEyeY()-ghast.getY();
        double reach=MC.player.blockInteractionRange()-.3;
        // Revisit a lower layer from above the completed floor when it remains within reach.
        double higherVertical=ghast.getY()+eyeOffset-(layer+.5);
        double higherRadius=Math.sqrt(Math.max(0,reach*reach-higherVertical*higherVertical))-.65;
        double descent=Math.min(0,workY-ghast.getY());
        boolean descentFree=MC.level.noCollision(ghast,ghast.getBoundingBox().expandTowards(0,descent,0).inflate(.04))
            && MC.level.noCollision(MC.player,flight.riderSpace(ghast).expandTowards(0,descent,0).inflate(.03));
        if(ghast.getY()>workY && higherRadius>=.5 && !descentFree) {
            workY=ghast.getY();
            recordLocal("repair_height_retained",Map.of("layer",layer,"mountY",workY,"radius",higherRadius));
        }
        double vertical=workY+eyeOffset-(layer+.5);
        double radius=Math.sqrt(Math.max(0,reach*reach-vertical*vertical))-(continuous?.85:.65);
        if(radius<.5)throw new IllegalStateException("骑乘眼位超出有效打印距离");
        var loose=GhastInventory.counts(false);
        var points=current.entrySet().stream().filter(e->placeable(e.getKey(),e.getValue()) && hasWorkMaterial(e,loose))
            .map(e->new LayerRoute.Point(e.getKey().getX()+.5,e.getKey().getZ()+.5)).toList();
        if(points.isEmpty()){transition("choose","本批可用材料已用完，重新核对补料");return;}
        var planned=LayerRoute.plan(points,new LayerRoute.Point(ghast.getX(),ghast.getZ()),radius,4);
        route=planned.stops();stop=0;routeRound++;
        routeRadius=radius;lastProgress=ticks;localVisibleSince=0;resumeCruise=false;cruiseGoal=null;
        if(routeRound>3) {
            if(!GhastFlight.printHeight(ghast.getY(),workY))throw new IllegalStateException("尚未到达本层工作高度，保留本层，不能跳层");
            finishingLayer=true;route=List.of();stop=0;nextStop();return;
        }
        recordLocal("route_planned",Map.of("layer",layer,"remaining",current.size(),"stops",route,"distance",planned.distance(),"radius",radius,"mountY",workY));
        var heightTarget=GhastFlight.heightTarget(ghast.position(),workY);
        if(heightTarget!=null){
            enteringLayer=true;printer.pause();flight.target(heightTarget);
            recordLocal("layer_entry_started",Map.of("layer",layer,"fromY",ghast.getY(),"workY",workY));
            transition("fly","先到达 Y"+layer+" 的工作高度，再沿本层铺放");return;
        }
        nextStop();
    }
    private void nextStop() {
        if(!Double.isNaN(repairReturnY)){
            workY=repairReturnY;repairReturnY=Double.NaN;
            recordLocal("repair_height_restored",Map.of("layer",layer,"mountY",workY));
        }
        if(!continuous)printer.pause();prune();
        if(current.isEmpty()){printer.pause();flight.coast();transition("choose","本层核对完成");return;}
        if(awaitingConfirmation()){printer.pause();flight.coast();transition("confirm","本批已放置，等待服务端确认");return;}
        if(retryingLayer||finishingLayer){
            if(retryTarget!=null && current.containsKey(retryTarget)){
                var wanted=current.get(retryTarget);
                if(System.currentTimeMillis()-lastPlace<300){printer.pause();flight.coast();status="等待当前目标放置回执";return;}
                if(plan.matchesAt(retryTarget,wanted,MC.level.getBlockState(retryTarget))){
                    printer.pause();flight.coast();transition("confirm","当前目标已放置，等待服务端确认");return;
                }
                if(!hasWorkMaterial(Map.entry(retryTarget,wanted),GhastInventory.counts(false))){
                    retryTarget=null;routeRefill=true;printer.pause();flight.coast();transition("choose","当前目标需要补料，保留后核对材料");return;
                }
                if(continuousFailures++==0 && MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(retryTarget))<Math.pow(MC.player.blockInteractionRange()-.25,2)){
                    lastProgress=ticks;transition("print","缓存工位已可交互，进行本轮补放确认");printer.print();return;
                }
                deferPlacement(retryTarget,retryingLayer?"上一层补放路线完成后仍未确认":"同层换位施工后仍未获确认，延后一层补试");
            }
            retryTarget=null;
            var loose=GhastInventory.counts(false);
            if(!hasLayerMaterial(loose)){
                printer.pause();flight.coast();transition("choose","缓存补放可用材料已用完，先核对补料");return;
            }
            var next=current.entrySet().stream().filter(e->placeable(e.getKey(),e.getValue()) && hasWorkMaterial(e,loose)
                    && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                .min(Comparator.comparingDouble(e->Vec3.atCenterOf(e.getKey()).distanceToSqr(mount().position())));
            if(next.isEmpty()){transition("choose","本轮缓存补放已结束");return;}
            repairTarget=next.get().getKey();repairSearch=null;printer.pause();flight.coast();
            transition("fly",retryingLayer?"检查上层完成后的缓存补放位置":"检查本层剩余位置，继续正常铺放");return;
        }
        var loose=GhastInventory.counts(false);
        if(!hasLayerMaterial(loose)){
            printer.pause();flight.coast();transition("choose","本批可用材料已用完，核对同层补料后继续");return;
        }
        double radius=continuous?routeRadius:MC.player.blockInteractionRange()-1;
        if(stop<route.size()){
            var ready=current.entrySet().stream().filter(e->placeable(e.getKey(),e.getValue()) && hasWorkMaterial(e,loose)
                    && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                .map(e->new LayerRoute.Point(e.getKey().getX()+.5,e.getKey().getZ()+.5)).toList();
            int preferred=LayerRoute.readyStop(route,stop,ready,new LayerRoute.Point(mount().getX(),mount().getZ()),radius);
            if(preferred>stop){
                var reordered=new ArrayList<>(route);Collections.swap(reordered,stop,preferred);route=List.copyOf(reordered);
                recordLocal("route_carried_material_priority",Map.of("layer",layer,"stop",stop,"preferred",preferred));
            }
        }
        while(stop<route.size()) {
            var point=route.get(stop++);
            double r=radius;
            if(current.entrySet().stream().noneMatch(e->placeable(e.getKey(),e.getValue())
                    && hasWorkMaterial(e,loose)
                    && Math.hypot(e.getKey().getX()+.5-point.x(),e.getKey().getZ()+.5-point.z())<=r
                    && (!continuous || !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))))) {
                recordLocal("route_point_skipped",Map.of("layer",layer,"stop",stop,"reason","范围内已无待放方块"));continue;
            }
            Vec3 dest=new Vec3(point.x(),workY,point.z());
            clearanceRaises=0;
            var ghast=mount();
            if(!flight.clearPath(ghast,dest,dest) || !flight.clearPath(ghast,ghast.position(),dest)) {
                recordLocal("route_point_blocked",Map.of("layer",layer,"stop",stop,"goal",dest.toString(),"reason","保留目标，继续尝试其他本层工位"));
                continue;
            }
            if(continuous){flight.continueTo(dest);transition("cruise","沿本层路线连续打印 · "+stop+"/"+route.size());printer.print();}
            else {flight.target(dest);transition("fly","前往 Y"+layer+" 工位 "+stop+"/"+route.size());}
            return;
        }
        printer.pause();flight.release();
        boolean predicted=continuous && current.entrySet().stream().allMatch(e->plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
        if(!predicted && current.entrySet().stream().anyMatch(e->placeable(e.getKey(),e.getValue())
                && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && !hasWorkMaterial(e,loose))){
            routeRefill=true;transition("choose","本层仍有缺料目标，先核对补料再继续铺放");return;
        }
        if(!predicted && hasLayerMaterial(loose) && routeRound<3){
            recordLocal("normal_layer_remaining",Map.of("layer",layer,"remaining",current.size(),"round",routeRound));
            transition("choose","本层尚未铺完，继续规划剩余正常施工位置");return;
        }
        // Individual same-layer stands retain their own bounded stationary printing opportunity.
        if(!predicted){finishingLayer=true;transition("choose","逐个核实同层剩余位置，继续本层施工");return;}
        transition("confirm","等待本层最后一批服务端确认");
    }
    private boolean prepareRepairRoute(){
        if(repairTarget==null)return false;
        printer.pause();flight.coast();var ghast=mount();
        if(!MC.level.hasChunkAt(repairTarget)){status="等待补放位置区块加载";if(age>200)throw new IllegalStateException(status);return true;}
        var target=Vec3.atCenterOf(repairTarget);var eyeOffset=MC.player.getEyePosition().subtract(ghast.position());
        double reach=MC.player.blockInteractionRange()-.4,vertical=workY+eyeOffset.y-target.y;
        if(Math.abs(vertical)>=reach){
            var outOfReach=repairTarget;repairTarget=null;repairSearch=null;
            deferPlacement(outOfReach,"当前固定高度无法覆盖交互距离");nextStop();return true;
        }
        if(repairSearch==null){
            repairUnloaded=false;
            repairSearch=new GhastHorizontalRoute.Search(new Vec3(ghast.getX(),workY,ghast.getZ()),target.subtract(eyeOffset),
                plan.approachBox(MC.player.blockInteractionRange()),Math.sqrt(reach*reach-vertical*vertical));
        }
        var actual=MC.level.getBlockState(repairTarget);var wanted=current.get(repairTarget);
        if(wanted==null){repairTarget=null;repairSearch=null;nextStop();return true;}
        boolean rangeOnly=GhastPlacement.rangeOnly(continuous,nativePlacement(repairTarget,wanted),actual);
        var side=GhastPlacement.supportAt(MC.level,repairTarget,wanted);
        boolean support=side!=null && (actual.isAir()||actual.canBeReplaced());
        var aim=support?target.add(side.getStepX()*.501,side.getStepY()*.501,side.getStepZ()*.501):target;
        var clicked=support?repairTarget.relative(side):repairTarget;
        repairSearch.tick((from,to)->{
            boolean clear=flight.clearPath(ghast,from,to);if(!flight.pathLoaded())repairUnloaded=true;return clear;
        },stand->{
            if(!MC.level.hasChunkAt(BlockPos.containing(stand))){repairUnloaded=true;return false;}
            var eye=stand.add(eyeOffset);if(eye.distanceTo(target)>reach)return false;
            if(rangeOnly)return true;
            var hit=MC.level.clip(new net.minecraft.world.level.ClipContext(eye,aim,
                net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,MC.player));
            return hit.getBlockPos().equals(clicked);
        });
        status=(repairSearch.routing()?(retryingLayer?"规划补放路线":"规划同层余项路线"):"检查目标附近可交互位置")+" · 剩余 "+current.size()+" 处";
        if(!repairSearch.done())return true;
        recordLocal("horizontal_retry_checked",Map.of("position",repairTarget.toShortString(),"height",workY,
            "outcome",repairSearch.outcome().name(),"ticks",repairSearch.ticks(),"visited",repairSearch.visited(),
            "candidates",repairSearch.candidates(),"interactionMode",rangeOnly?"range_printer":"native_click","stands",repairSearch.stands(),"unloaded",repairUnloaded,"afterLayerRetry",retryingLayer));
        if(repairSearch.result().isEmpty()&&repairUnloaded){
            repairSearch=null;status="等待补放区域区块加载";if(age>200)throw new IllegalStateException(status);return true;
        }
        if(repairSearch.outcome()==GhastHorizontalRoute.Outcome.SCENE_CHANGED){
            repairSearch=null;status="目标附近发生变化，重新核对可放位置";if(age>200)throw new IllegalStateException("目标附近持续变化，请现场稳定后继续");return true;
        }
        String reason=switch(repairSearch.outcome()){
            case NO_VIEW->rangeOnly?"当前高度与距离内没有快速打印交互落点":"当前高度与距离内没有可见交互落点";
            case NO_CLEAR_STAND->"可见交互位置未通过乐魂与骑乘者净空检查";
            case START_BLOCKED->"当前位置无法连接到水平通道";
            case NODE_LIMIT,TIME_LIMIT->"补放搜索预算耗尽，未证实目标不可达";
            default->"可见交互落点与当前位置之间没有已核实的水平通道";
        };
        var points=repairSearch.result();var repaired=repairTarget;repairTarget=null;repairSearch=null;
        if(points.isEmpty()){
            deferPlacement(repaired,reason);nextStop();return true;
        }
        flight.route(points);retryTarget=repaired;continuousFailures=0;lastProgress=ticks;
        recordLocal("horizontal_retry_route",Map.of("position",repaired.toShortString(),"height",workY,"points",points.stream().map(Vec3::toString).toList(),"afterLayerRetry",retryingLayer));
        transition("cruise",retryingLayer?"固定高度补放上一层缓存":"沿本层水平路线处理剩余正常铺放");printer.print();return true;
    }
    private void settle(String next,String reason) {
        cruiseGoal=flight.goal();resumeCruise=true;afterSettle=next;
        printer.pause();flight.release();recordLocal("continuous_special_stop",Map.of("reason",reason,"next",next,"layer",layer,"stop",stop));
        transition("settle",reason+" · 先停稳");
    }
    private void resumeCruise(String reason) {
        var goal=cruiseGoal;resumeCruise=false;cruiseGoal=null;
        if(goal==null){nextStop();return;}
        flight.continueTo(goal);lastProgress=ticks;localVisibleSince=0;transition("cruise",reason);printer.print();
    }
    private boolean stationaryPlacement(Map.Entry<BlockPos,BlockState> target){
        return stationaryPlacement(target.getKey(),target.getValue());
    }
    private boolean stationaryPlacement(BlockPos pos,BlockState wanted){
        var actual=MC.level.getBlockState(pos);
        return GhastPlacement.stationary(wanted,actual,nativePlacement(pos,wanted));
    }
    private static double cruiseSpeed(double reach,double vertical,int pending,boolean edgeBacklog){
        if(edgeBacklog)return 0;
        if(pending==0)return .34;
        double radius=Math.sqrt(Math.max(0,reach*reach-vertical*vertical))-.85;
        return Math.min(.34,Math.max(.06,radius*4/pending));
    }
    private void cruise(GhastEquipment equipment) {
        if(!equipment.driver()) {
            if(onBack()){settle("arm","交互触发下鞍");return;}
            throw new IllegalStateException("连续施工时失去绑定乐魂驾驶位");
        }
        if(!mountId.equals(equipment.mount()))throw new IllegalStateException("连续施工坐骑发生变化");
        if(ticks%5==0)prune();
        if((retryingLayer||finishingLayer) && retryTarget!=null && !current.containsKey(retryTarget)){
            printer.pause();flight.coast();nextStop();return;
        }
        if(current.isEmpty()) {
            if(System.currentTimeMillis()-lastPlace<300){flight.coast();return;}
            printer.pause();flight.coast();transition("choose","本层已确认完成，继续上一层");return;
        }
        if(awaitingConfirmation()){
            printer.pause();flight.coast();transition("confirm","最后一批已放置，等待服务端确认后继续");return;
        }
        if(!hasPlaceableTarget()){
            printer.pause();flight.coast();transition("choose","剩余位置当前不可施工，重新核对支撑与放置条件");return;
        }
        if(!GhastFlight.printHeight(mount().getY(),workY)) {
            if(flight.glide(mount(),.25))nextStop();
            return;
        }
        var previousGoal=flight.goal();
        if(raiseForPlacement(equipment)){cruiseGoal=previousGoal;resumeCruise=true;return;}
        double reach=MC.player.blockInteractionRange()-.25;var eye=MC.player.getEyePosition();
        var goal=flight.goal();var eyeOffset=eye.subtract(mount().position());
        var eyeAtGoal=goal==null?eye:goal.add(eyeOffset);
        var loose=GhastInventory.counts(false);
        var ready=visibleTargets().filter(e->eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
                || eyeAtGoal.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach)
            .filter(e->placeable(e.getKey(),e.getValue())
                && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && hasWorkMaterial(e,loose)).toList();
        if(ready.isEmpty() && !hasLayerMaterial(loose)){
            settle("supply","本批用料已用完，从云仓批量补充后续材料");return;
        }
        var moving=ready.stream().filter(e->!stationaryPlacement(e)
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach).toList();
        boolean stopAtGoal=GhastFlight.workAtGoal(goal,eyeOffset,
            ready.stream().filter(this::stationaryPlacement).map(e->Vec3.atCenterOf(e.getKey())).toList(),reach);
        if(moving.isEmpty())localVisibleSince=0;else if(localVisibleSince==0)localVisibleSince=ticks;
        if(!moving.isEmpty() && ticks-Math.max(lastProgress,localVisibleSince)>40) {
            if(++continuousFailures>3) {
                for(var e:moving)deferPlacement(e.getKey(),"当前范围多次放置未确认");
                printer.pause();flight.coast();transition("choose","跳过暂未确认的方块，继续施工");return;
            }
            settle("print","放置未获确认，停稳重试");return;
        }
        var future=eye.add(mount().getDeltaMovement().scale(10));
        boolean edgeBacklog=moving.stream().anyMatch(e->future.distanceToSqr(Vec3.atCenterOf(e.getKey()))>(reach-.15)*(reach-.15));
        double vertical=moving.stream().mapToDouble(e->Math.abs(eye.y-e.getKey().getY()-.5)).max().orElse(0);
        double speed=cruiseSpeed(reach,vertical,moving.size(),edgeBacklog);
        if(flight.glide(mount(),speed,stopAtGoal)) {
            if(stopAtGoal){
                recordLocal("planned_native_stop",Map.of("layer",layer,"stop",stop,
                    "targets",ready.stream().filter(this::stationaryPlacement).map(e->e.getKey().toShortString()).toList()));
                // glide(stopAtGoal=true) already verified five stable ticks and the coasting endpoint.
                resumeCruise=false;cruiseGoal=null;lastProgress=ticks;lastRemaining=current.size();
                transition("print","已停稳，集中放置需要原生交互或修正状态的方块");printer.print();
            }
            else nextStop();
        }
    }
    private void print(GhastEquipment equipment) {
        if((!equipment.driver() && !onBack()) || !mountId.equals(equipment.mount()))throw new IllegalStateException("打印时失去绑定乐魂驾驶位或背顶");
        if(raiseForPlacement(equipment))return;
        if(onBack() && age==1)recordLocal("printing_on_back",Map.of("reason","打印输入触发下鞍，按工位继续"));
        if(ticks%5!=0)return;
        prune();
        if(current.isEmpty()) {
            if(System.currentTimeMillis()-lastPlace<300)return;
            printer.pause();transition("choose","本层缺块已清零");return;
        }
        if(awaitingConfirmation()){
            printer.pause();flight.coast();transition("confirm","最后一批已放置，等待服务端确认后继续");return;
        }
        double reach=MC.player.blockInteractionRange()-.25;
        var local=visibleTargets().filter(e->placeable(e.getKey(),e.getValue())
            && MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
            && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))).toList();
        var loose=GhastInventory.counts(false);
        if(!local.isEmpty() && local.stream().noneMatch(e->hasWorkMaterial(e,loose))){
            if(hasLayerMaterial(loose)){moveAfterPrint(equipment);return;}
            supply=null;back("supply");return;
        }
        if(local.isEmpty() && System.currentTimeMillis()-lastPlace>300) {moveAfterPrint(equipment);return;}
        if(me.aleksilassila.litematica.printer.utils.BreakUtils.INSTANCE.isNeedHandle() && ticks-lastProgress<400)return;
        if(ticks-lastProgress>80) {
            recordLocal("print_stalled",Map.of("layer",layer,"localRemaining",local.size(),"targets",local.stream().map(e->e.getKey().toShortString()).toList(),
                "details",local.stream().limit(8).map(e->Map.of("position",e.getKey().toShortString(),"wanted",e.getValue().toString(),
                    "actual",MC.level.getBlockState(e.getKey()).toString(),"hasMaterial",hasWorkMaterial(e,loose),
                    "hasSupport",GhastProjectionPlan.hasSupport(MC.level,e.getKey(),e.getValue()),
                    "attempts",placeAttempts.getOrDefault(e.getKey(),0),"nativePlacement",nativePlacement(e.getKey(),e.getValue()))).toList()));
            // A stalled stand does not prove every nearby target failed placement.
            // Keep untried blocks available at the next stand; route and per-block limits remain authoritative.
            // A failed special stop must advance, rather than resume and immediately stop at the same target.
            resumeCruise=false;cruiseGoal=null;
            moveAfterPrint(equipment);
        }
    }
    private boolean raiseForPlacement(GhastEquipment equipment) {
        if(retryingLayer)return false;
        var ghast=mount();var body=ghast.getBoundingBox().inflate(.05);var rider=flight.riderSpace(ghast).inflate(.03);
        var blocked=new ArrayList<BlockPos>();
        var min=BlockPos.containing(Math.min(body.minX,rider.minX),layer,Math.min(body.minZ,rider.minZ));
        var max=BlockPos.containing(Math.max(body.maxX,rider.maxX),layer,Math.max(body.maxZ,rider.maxZ));
        for(var p:BlockPos.betweenClosed(min,max)) {
            var wanted=current.get(p);if(wanted==null || !placeable(p,wanted) || plan.matchesAt(p,wanted,MC.level.getBlockState(p)))continue;
            var shape=wanted.getCollisionShape(plan.projectedWorld(),p).move(p.getX(),p.getY(),p.getZ());
            boolean intersects=shape.toAabbs().stream().anyMatch(box->body.intersects(box)||rider.intersects(box));
            if(wanted.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                    && wanted.getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                var upper=new net.minecraft.world.phys.AABB(p.above());intersects|=body.intersects(upper)||rider.intersects(upper);
            }
            if(intersects)blocked.add(p.immutable());
        }
        if(blocked.isEmpty())return false;
        printer.pause();flight.release();
        if(!equipment.driver()){transition("arm","回到驾驶位，让开待放方块");return true;}
        if(++clearanceRaises>2)throw new IllegalStateException("两次抬高后身体仍挡住待放方块，已停止打印");
        workY=Math.max(workY,ghast.getY()+.65);
        recordLocal("placement_clearance_raise",Map.of("layer",layer,"stop",stop,"attempt",clearanceRaises,"mountY",ghast.getY(),
            "targetY",workY,"blocked",blocked.stream().map(BlockPos::toShortString).toList()));
        flight.target(new Vec3(ghast.getX(),workY,ghast.getZ()));transition("fly","先抬高乐魂，让开待放方块");return true;
    }
    private void moveAfterPrint(GhastEquipment equipment) {
        printer.pause();
        if(equipment.driver() && continuous && resumeCruise && cruiseGoal!=null)resumeCruise("特殊放置完成，继续沿路打印");
        else if(equipment.driver())nextStop();
        else transition("arm","本工位完成，回驾驶位移动");
    }
    private void reconcileDeferred(){
        if(resumeLayer!=Integer.MIN_VALUE)deferred.completed(Math.max(deferred.completedThrough(),resumeLayer-1));
        for(var e:deferred.entries()){
            var row=targets.get(e.pos().getY());
            if(row==null || !row.containsKey(e.pos())){deferred.resolved(e.pos());continue;}
            if(!e.wanted().equals(row.get(e.pos()).toString()))throw new IllegalStateException("遗留位置与工程目标不一致，请核对投影");
        }
        int reopened=deferred.reopenLegacySearchFailures(e->{
            var wanted=targets.get(e.pos().getY()).get(e.pos());
            return GhastPlacement.rangeOnly(continuous,nativePlacement(e.pos(),wanted),MC.level.getBlockState(e.pos()));
        });
        if(reopened>0)recordLocal("legacy_range_failures_reopened",Map.of("count",reopened,"layer",deferred.completedThrough()-1));
        targets.headMap(deferred.completedThrough(),true).values().forEach(row->row.forEach((pos,state)->{
            if(!deferred.excluded(pos))deferred.defer(pos,state.toString(),"重新核对发现已越过楼层的缺块，保留遗留记录",true);
        }));
    }
    private void verify() {
        printer.pause();flight.coast();
        if(age==1)plan=new GhastProjectionPlan();plan.tick();status="核对施工结果与遗留清单 · "+plan.progress();
        if(!plan.done())return;
        if(plan.unknown()>0)throw new IllegalStateException("最终核对仍有未加载区域，保留现场等待核对");
        targets.clear();plan.targets().forEach((y,row)->targets.put(y,new LinkedHashMap<>(row)));reconcileDeferred();
        targets.values().forEach(row->row.forEach((pos,state)->{if(!deferred.excluded(pos))deferred.defer(pos,state.toString(),"最终核对仍未确认，保留记录不自动返工",true);}));
        deferred.finishTop();totalTargets=plan.totalTargets();
        recordLocal("final_audit",Map.of("remaining",targets.values().stream().mapToLong(Map::size).sum(),"retained",deferred.failures()));complete();
    }
    private void complete() {
        recordUsage(phase(),false);
        flight.release();printer.close();running=false;moveState("complete",deferred.failures()==0?"整座投影核对完成":"施工结束并保留遗留清单");status=deferred.failures()==0?"整座投影核对完成":"施工流程结束 · 遗留 "+deferred.failures()+" 格，可在工程日志查看";
        try{BuildAutoResume.finished();}catch(Exception error){recordLocal("auto_resume_save_failed",Map.of("reason",FlightClient.message(error)));report("自动续建停止状态保存失败 · "+FlightClient.message(error));}
        publishProgress();
        FlightClient.instance().warehouse().buildingStopped();
        recordLocal("completed",Map.of("confirmed",confirmed,"ticks",ticks,"position",position()));checkpoint();journal.flush();
        report(status+" · 可在自动建造页查看工程；打印已停止，操作已交还。");
        var project=BuildProjects.running();if(project!=null)BuildProjects.requestHistory(project.id(),true);
    }
}
