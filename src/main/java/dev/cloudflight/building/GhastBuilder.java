package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;
import static dev.cloudflight.building.BuildFaultLevel.*;

import dev.cloudflight.FlightClient;
import com.google.gson.*;
import fi.dy.masa.litematica.materials.MaterialCache;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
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
    private LayerWorkRoute workRoute;
    private int supplyPlanRetries;
    private Vec3 stripStand;
    private int stripTry,stripSince;
    private boolean stripPrinting,explicitRepair;
    private int lastCheckpointTick=-100;
    private final Set<BlockPos> pendingEvidence=new HashSet<>();
    private record Reversal(BlockState state,int tick,int count){}
    private final Map<BlockPos,Reversal> reversals=new HashMap<>();
    private final Map<BlockState,Set<BlockPos>> nativeEvidence=new HashMap<>();
    private boolean provenAir,airProbeRejected;
    private BlockPos airProbe;
    private boolean mapArt(){return plan!=null && plan.map!=null;}
    private void rescan(){
        var previous=mapArt()?plan.map:null;
        if(previous!=null&&journal!=null)journal.mapProgress(previous.progress);
        echoed.clear();resetWorkRoute();
        plan=new GhastProjectionPlan(BuildProjects.selected(),previous);plan.requireEcho(pendingEvidence);
        GhastPacketTrace.generation();
    }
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
    private int ticks,age,stable,layer,lastProgress,routeRound;
    private List<LayerRoute.Point> route=List.of();
    private int stop,clearanceRaises;
    private Map<Item,Long> supplyWindow=Map.of();
    private int supplyBatches;
    private long supplyStarted;
    private Map<String,Object> supplyCycle=Map.of();
    private double workY;
    private volatile long lastPlace;
    private long nextMapIntentSample,nextMapPacketSample;
    private volatile boolean printerPermitted;
    private volatile List<String> progress=List.of();
    private String progressStep="";
    private long progressStarted;
    private final NavigableMap<Integer,Map<BlockPos,BlockState>> targets=new TreeMap<>();
    private final Map<BlockPos,BlockState> echoed=new HashMap<>();
    private final Map<BlockPos,Integer> placeAttempts=new HashMap<>();
    private final Map<BlockPos,BlockState> adjustmentBefore=new HashMap<>(),lastNativeFailure=new HashMap<>();
    private final Set<BlockPos> nativePlacement=new HashSet<>();
    private final Set<BlockState> nativePlacementStates=new HashSet<>();
    private final Map<BlockPos,GhastWorkMaterials.Requirement> workMaterials=new HashMap<>();
    private boolean checkingWorkItems;
    private final Set<BlockPos> deferredPlacement=new HashSet<>();
    private GhastDeferredWork deferred=new GhastDeferredWork();
    private boolean retryingLayer,layerStarted,workHeightKnown,enteringLayer,finishingLayer;
    private boolean heightCalibrationTried;
    private int resumeLayer=Integer.MIN_VALUE;
    private double resumeHeight=Double.NaN;
    private BlockPos retryTarget;
    private final Map<BlockPos,Vec3> blockedStarts=new LinkedHashMap<>();
    private Vec3 blockedDeparture;
    private final List<Vec3> rejectedHeadings=new ArrayList<>();
    private BlockPos liftedDepartureTarget;
    private boolean liftingDeparture;
    private Map<BlockPos,BlockState> current=Map.of();
    // The whole layer remains in targets until server confirmation. Only the funded batch is executable.
    private final Map<BlockPos,BlockState> nextBatch=new LinkedHashMap<>();
    private final Set<BlockPos> materialShortages=new HashSet<>(),batchShortages=new LinkedHashSet<>();
    private final Map<BlockPos,Integer> missingSince=new HashMap<>();
    private int shortageReviewSince=-1;
    // null hands the projection back to Litematica. An empty managed projection hides every target between batches.
    private static final Map<BlockPos,BlockState> WAITING_FOR_BATCH=Map.of();
    private volatile Map<BlockPos,BlockState> visibleBatch;
    private long confirmed,totalTargets=-1;
    private final BuildUsageClock usageClock=new BuildUsageClock();
    private boolean reconciling,pauseAfterBatch;
    private Vec3 supplyPosition;
    private int supplyLayer;
    private boolean printAfterSupply;
    private boolean routeRefill;
    private boolean layerMaterialsChecked;
    private boolean continuous,resumeCruise;
    private boolean stationaryFallback,fallbackProgress,retriedLocal,waitingRouteChunk,retryPrinted;
    private int flightRecoveryWaits,chunkWaitSince;
    private String chunkWait="";
    private Vec3 cruiseGoal;
    private double baseWorkY=Double.NaN,upperWorkY;
    private Vec3 seatOffset;
    private final Set<BlockPos> tallCells=new HashSet<>(),replacements=new HashSet<>();
    private final Set<BlockPos> missed=new LinkedHashSet<>(),localTried=new HashSet<>();
    private final Map<BlockPos,Integer> intentTick=new HashMap<>();
    private BlockPos liveTarget,refillTarget,plannedShortage;
    private int activeLeg=-1,refillLeg=-1;
    private boolean repeatLeg;
    private List<Map<String,Object>> refillStops=List.of();
    private int etaTick=-20,layerSupplyCycles;
    private double etaSeconds,laterSeconds;
    private volatile BlockPos priorityTarget;
    private BlockPos lastMaterialTarget,stockedTarget;
    private Item lastPrintMaterial,lastConfirmedMaterial;
    private int lastConfirmedTick=-1,lastLocalWorkTick=-2;
    private double sameMaterialTicks=.5,switchMaterialTicks=1.6;
    private double cruiseLimit=.34;
    private int cruiseLimitTick=-1;

    private List<Vec3> cruiseRemainder=List.of();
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
            }else if(instance!=null && instance.supply!=null && instance.supply.pending() && client.player!=null
                    && client.level!=null && client.getConnection()==instance.connection && client.player.tickCount%5==0
                    && instance.phase().equals("paused")){
                instance.supply.observePausedPickup();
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
            if(wanted!=null && run.adjustmentBefore.containsKey(pos) && run.freshIntent(pos))return net.minecraft.world.InteractionResult.FAIL;
            var required=wanted==null?ItemStack.EMPTY:run.requiredItem(pos,wanted);
            if(wanted==null || run.plan.matchesAt(pos,wanted,world.getBlockState(pos))
                    || !required.isEmpty() && !required.is(player.getItemInHand(hand).getItem())) {
                pos=pos.relative(hit.getDirection());wanted=run.targetAt(pos);
            }
            if(wanted==null)return run.visibleBatch==null?net.minecraft.world.InteractionResult.PASS:net.minecraft.world.InteractionResult.FAIL;
            if(!run.onPass(pos))return net.minecraft.world.InteractionResult.FAIL;
            if(!run.placeable(pos,wanted))return net.minecraft.world.InteractionResult.FAIL;
            if(run.mapArt()){
                if(run.needsMapFace(pos,wanted) && world.getBlockState(pos).canBeReplaced() && run.realFace(pos)==null)return net.minecraft.world.InteractionResult.FAIL;
                run.plan.map.attempted(pos);
                if(!run.provenAir && !run.airProbeRejected && run.continuous && run.airProbe==null && run.noNeighbor(pos))run.airProbe=pos.immutable();
            }else {
                var before=world.getBlockState(pos);
                var kind=GhastBlockInteraction.difference(wanted,before);
                if(kind==GhastBlockInteraction.Kind.USE && run.freshIntent(pos))return net.minecraft.world.InteractionResult.FAIL;
                if(kind==GhastBlockInteraction.Kind.USE)run.adjustmentBefore.put(pos.immutable(),before);
                run.pendingEvidence.add(pos.immutable());run.intentTick.put(pos.immutable(),run.ticks);
            }
            int attempt=run.placeAttempts.merge(pos.immutable(),1,Integer::sum);
            var vec=hit.getLocation();
            if(!run.mapArt() || attempt==8 || run.ticks>=run.nextMapIntentSample){
                run.nextMapIntentSample=run.ticks+100;
                run.recordLocal("place_intent",Map.of("target",pos.toShortString(),"clicked",hit.getBlockPos().toShortString(),
                    "face",hit.getDirection().name(),"hit",List.of(vec.x,vec.y,vec.z),"held",player.getItemInHand(hand).toString(),
                    "slot",player.getInventory().getSelectedSlot(),"wanted",wanted.toString(),"actualBefore",world.getBlockState(pos).toString(),
                    "attempt",attempt,"camera",List.of(player.getYRot(),player.getXRot())));
            }
            if(attempt>8) {
                if(run.mapArt() && pos.equals(run.airProbe) && !run.provenAir){
                    run.airProbe=null;run.airProbeRejected=true;return net.minecraft.world.InteractionResult.FAIL;
                }
                run.recordLocal("placement_attempt_limit",Map.of("position",pos.toShortString(),"attempt",attempt,"wanted",wanted.toString()));
                run.deferUnchanged(pos,"连续8次交互未取得进展");
                return net.minecraft.world.InteractionResult.FAIL;
            }
            var held=player.getItemInHand(hand).getItem();
            if(run.hasSelectedBatch() && held instanceof BlockItem && world.getBlockState(pos).canBeReplaced()){
                run.lastMaterialTarget=pos.immutable();run.lastPrintMaterial=held;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
    }
    public static boolean active(){return running;}
    public static boolean pendingOrder(){return instance!=null && instance.supply!=null && instance.supply.pending();}
    public static JsonObject pendingSupply(){return pendingOrder()?instance.supply.checkpoint():null;}
    private long materialDisplayTick=Long.MIN_VALUE;
    private Map<String,Long> materialDisplay=Map.of();
    public static Map<String,Long> materialDemand(String projectId){
        var run=instance;var project=BuildProjects.running();
        if(!running||run==null||project==null||!project.id().equals(projectId)||MC.player==null||MC.level==null
                ||MC.getConnection()!=run.connection||!run.plan.done())return null;
        long tick=MC.player.tickCount/20;
        if(run.materialDisplayTick!=tick){
            var blocks=new LinkedHashMap<BlockPos,BlockState>();
            if(run.mapArt())blocks.putAll(run.plan.map.window(MC.level,128,false,0,0,false));
            else {
                for(var row:run.targets.tailMap(run.layer,true).values())blocks.putAll(row);
                for(var e:run.deferred.entries())if(e.pos().getY()<run.layer&&!run.deferred.failed(e.pos())){
                    var row=run.targets.get(e.pos().getY());if(row!=null&&row.containsKey(e.pos()))blocks.put(e.pos(),row.get(e.pos()));
                }
                var it=blocks.entrySet().iterator();
                while(it.hasNext()){
                    var e=it.next();var pos=e.getKey();
                    if(run.deferred.failed(pos)){it.remove();continue;}
                    if(!MC.level.hasChunkAt(pos))return null;
                    if(run.plan.matchesAt(pos,e.getValue(),MC.level.getBlockState(pos)))it.remove();
                }
            }
            run.materialDisplay=Map.copyOf(GhastSupply.ids(run.layerDemand(blocks)));run.materialDisplayTick=tick;
        }
        return run.materialDisplay;
    }
    public static void confirmLegacyPartial(String requestId){
        if(!running||!pendingOrder())throw new IllegalStateException("原取货单已经变化，请重新核对");
        instance.supply.confirmLegacyPartial(requestId);checkpoint();
    }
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
        if(instance!=null&&instance.phase().equals("paused")&&instance.mapArt()&&instance.plan.map.progress!=null)
            instance.journal.flushMapProgress(instance.plan.map.progress);
        if(instance!=null && instance.phase().equals("paused") && !BuildProjects.ownsJournal(instance.journal.directory())) {
            if(instance.supply!=null && instance.supply.pending())throw new IllegalStateException("原建筑有未结清订单，请先回原建筑核对");
            instance.journal.close();instance=null;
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
            instance.journal.close();instance=null;
        }
        if(instance!=null && instance.phase().equals("complete")){instance.journal.close();instance=null;}
        if(MC.player==null || MC.level==null || MC.gameMode==null)throw new IllegalStateException("请进入投影所在世界");
        if(!FabricLoader.getInstance().isModLoaded("litematica-printer"))throw new IllegalStateException("请启用已适配的 EMT 投影打印器");
        var equipment=GhastEquipment.read(MC.player);
        if((!equipment.driver() && !knownBack) || !equipment.harness() || !equipment.chest())throw new IllegalStateException("请坐进装备安宁、稚形 III 挽具的乐魂驾驶位，并穿延展 IV 胸甲或鞘翅");
        var run=new GhastBuilder();
        run.mountId=equipment.mount();run.connection=MC.getConnection();
        run.observeMount();
        run.rescan();
        var base=FabricLoader.getInstance().getConfigDir().resolve("flight-console/build-runs")
            .resolve(app.serverScope()).resolve(MC.player.getUUID().toString());
        Path old=BuildProjects.previousJournal(base);
        String previousMount="";
        long priorMillis=project==null?0:BuildProjects.metric(BuildProjects.data().metrics(project.id()),"activeMillis");
        if(old!=null) {
            if(Files.isRegularFile(old.resolve("checkpoint.json"))) {
                var legacy=new GhastDeferredWork[1];var saved=GhastBuildJournal.readCheckpoint(old,legacy);
                run.explicitRepair=dev.cloudflight.HubCloudApi.flag(saved,"repairMode");
                if(saved.has("mainLayer"))run.resumeLayer=saved.get("mainLayer").getAsInt();
                else if(saved.has("layer")&&!Set.of("scan","preflight").contains(dev.cloudflight.HubCloudApi.text(saved,"phase","")))run.resumeLayer=saved.get("layer").getAsInt();
                if(saved.has("replacementCells"))for(var v:saved.getAsJsonArray("replacementCells"))run.replacements.add(BlockPos.of(v.getAsLong()));
                if(saved.has("materialShortages"))for(var v:saved.getAsJsonArray("materialShortages"))run.materialShortages.add(BlockPos.of(v.getAsLong()));
                if(saved.has("workingHeight")){run.resumeHeight=saved.get("workingHeight").getAsDouble();if(!Double.isFinite(run.resumeHeight))throw new IllegalStateException("施工高度记录无效");}
                if(saved.has("deferredWork"))run.deferred=legacy[0]!=null?legacy[0]:GhastBuildJournal.readLedger(old,saved.getAsJsonObject("deferredWork"));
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
        if(project!=null && project.phase().equals("complete") && BuildProjects.workflow().action()==BuildWorkflow.Action.REPAIR){
            run.explicitRepair=true;run.deferred=new GhastDeferredWork();run.resumeLayer=Integer.MIN_VALUE;run.resumeHeight=Double.NaN;
        }
        run.usageClock.restore(priorMillis);
        run.journal=new GhastBuildJournal(BuildProjects.journalBase(base));
        try {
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
            if(project!=null){
                Path stored=Path.of(project.placement().get("schematic").getAsString()),backup=run.journal.directory().resolve("projection.litematic");
                try{Files.createLink(backup,stored);}catch(java.io.IOException|UnsupportedOperationException e){Files.copy(stored,backup);}
            }
            if(project!=null)run.journal.event("projection_source",Map.of("file",project.placement().get("schematic").getAsString(),"sha256",project.sourceSha256(),"buildingType",project.type().name()));
        }catch(Exception | LinkageError failure){run.journal.close();throw failure;}
        instance=run;
        try {
            run.printer=new GhastPrinter();
            run.continuous=run.printer.continuous();run.flight.fixedCamera(run.continuous);
            GhastPacketTrace.install();
            run.activate();
            if(run.reconciling){
                run.layer=run.supplyPosition!=null?run.supplyLayer:run.resumeLayer==Integer.MIN_VALUE?run.layer:run.resumeLayer;
                run.resumeOriginalSupply();
            }else run.transition("scan","核算投影与现场");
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
        repairTarget=null;repairSearch=null;blockedDeparture=null;rejectedHeadings.clear();liftingDeparture=false;liftedDepartureTarget=null;
        printer=new GhastPrinter();continuous=printer.continuous();flight.fixedCamera(effectiveContinuous());continuousFailures=0;placeAttempts.clear();deferredPlacement.clear();adjustmentBefore.clear();lastNativeFailure.clear();
        printerPermitted=false;GhastPacketTrace.generation();GhastPacketTrace.install();activate();
        String next=supply!=null && supply.pending()?"supply":"scan";
        if(next.equals("supply"))resumeOriginalSupply();
        else {supply=null;printAfterSupply=false;supplyPosition=null;rescan();transition("scan","恢复前重新核算全局材料与现场");}
        MinecraftCompat.setScreen(MC,null);recordLocal("resumed",Map.of("next",next));BuildAutoResume.started();
    }
    private void resumeOriginalSupply(){
        reconciling=true;supply.resumeOriginal();
        var project=BuildProjects.selected();
        if(project!=null)supply.restorePickup(project,BuildProjects.projectRoot(project));
        back("supply",false);
    }
    public static boolean pauseAfterBatch(){return running && instance!=null && instance.pauseAfterBatch;}
    public static void togglePauseAfterBatch(){
        if(!running || instance==null)return;
        instance.pauseAfterBatch=!instance.pauseAfterBatch;
        record("batch_pause_requested",Map.of("enabled",instance.pauseAfterBatch,"layer",instance.layer));
    }
    private boolean pauseAtBatchEnd(){
        if(!pauseAfterBatch)return false;
        pause("本批施工已结束，按预约暂停");return true;
    }
    public static void pause(String reason){pause(reason,false);}
    private static void pause(String reason,boolean recoverable) {
        if(instance==null || !running){if(reason.equals("玩家按下停止"))BuildAutoResume.cancelWaiting();return;}
        var run=instance;run.pauseAfterBatch=false;run.beforePause=run.phase();
        run.recordUsage(run.phase(),false);
        String step=run.status;
        if(run.retryingLayer&&!run.current.isEmpty()){
            String layers=run.current.keySet().stream().map(BlockPos::getY).distinct().sorted().map(y->"Y"+y).collect(java.util.stream.Collectors.joining("/"));
            step="补放 "+layers+"，剩 "+run.current.size()+" 格 · "+step;
        }
        var stop=BuildFeedback.stopped(run.phase(),step,reason,run.layer,run.supply!=null && run.supply.pending());
        running=false;run.printerPermitted=false;run.moveState("paused",reason);run.status=reason;
        var cleanup=new ArrayList<String>();
        try{if(recoverable)BuildAutoResume.transientPause(reason,run.mapArt()&&run.plan.map.progress!=null?run.plan.map.progress.confirmed():run.confirmed);else BuildAutoResume.paused(reason);}catch(Throwable e){cleanup.add("保存自动续建状态："+FlightClient.message(e));}
        try{run.flight.release();}catch(Throwable e){cleanup.add("释放移动输入："+FlightClient.message(e));}
        try{run.inventory.cancel();}catch(Throwable e){cleanup.add("归还盒子操作："+FlightClient.message(e));}
        try{if(run.printer!=null)run.closePrinter();}catch(Throwable e){cleanup.add("恢复打印设置："+FlightClient.message(e));}
        try{FlightClient.instance().warehouse().buildingStopped();}catch(Throwable e){cleanup.add("停止云仓本地等待："+FlightClient.message(e));}
        stop=stop.withCleanup(cleanup);
        if(!cleanup.isEmpty())run.status+=" · 停止操作仍需核对，详见诊断";
        BuildProjects.interrupted(stop);
        run.publishProgress();
        run.faultEvent(recoverable?LOCAL_RECOVER:FATAL_PAUSE,"paused",Map.of("reason",reason,"from",run.beforePause,"layer",run.layer,"interruption",stop,"cleanupFailures",cleanup));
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
        run.warningAt=now;run.faultEvent(LOCAL_RECOVER,"retry_notice",Map.of("message",message));
        report(message+"。正在按既有间隔重试，可按 Esc 暂停。");
    }
    public static void finishPaused() {
        if(running)pause("已结束本次任务");
        if(instance!=null && instance.supply!=null && instance.supply.pending())throw new IllegalStateException("有未结清订单，请先在原乐魂背上核对");
        if(instance!=null)instance.journal.close();instance=null;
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
        if(!run.chunkWait.isEmpty())return false;
        if(!(run.machine.prints(run.effectiveContinuous(),run.supply!=null&&run.supply.pending()) || run.mapArt()&&run.phase().equals("strip")&&run.stripPrinting&&(run.supply==null||!run.supply.pending())) || MC.player==null || MC.level==null || MC.getConnection()!=run.connection)return false;
        if(run.continuous && run.phase().equals("cruise") && !GhastFlight.printHeight(run.mount().getY(),run.workY))return false;
        var equipment=GhastEquipment.read(MC.player);
        return MinecraftCompat.screen(MC)==null
            && !run.inventory.active() && run.plan.current() && run.mountId.equals(equipment.mount())
            && (equipment.driver() || equipment.onBack());
    }
    public static String remoteState(){var run=instance;return run==null?"":System.identityHashCode(run)+"|"+running+"|"+BuildAutoResume.waiting();}
    /** Read on the client thread. Only confirmed world outcomes contribute to block progress. */
    public static com.google.gson.JsonObject remoteStatus(){
        var result=new com.google.gson.JsonObject();var run=instance;if(run==null)return result;
        var project=BuildProjects.running();if(project==null)return result;
        long remaining=0;for(var row:run.targets.values())remaining+=row.size();
        long total=run.totalTargets,retained=run.deferred.failures();
        if(run.mapArt()&&run.plan.map.progress!=null){total=run.plan.map.total();remaining=run.plan.map.remaining();retained=run.plan.map.progress.retained();}
        if(!run.plan.done()||total==0){total=Math.max(total,project.confirmed()+project.remaining());remaining=project.remaining();}
        boolean recovering=BuildAutoResume.waiting();
        result.addProperty("projectId",project.id());result.addProperty("phase",run.phase());result.addProperty("active",running||recovering);
        result.addProperty("status",recovering?BuildAutoResume.status():run.status);result.addProperty("runId",run.journal.directory().getFileName().toString());
        result.addProperty("total",total);result.addProperty("remaining",Math.min(total,Math.max(remaining,retained)));result.addProperty("retained",retained);
        result.addProperty("layer",run.layer);
        String activity="build",work="";
        if(recovering)activity="recover";
        else if(run.supply!=null&&(run.phase().equals("supply")||run.phase().equals("preflight"))){activity=run.supply.activity();work=run.supply.activityProgress();}
        else if(Set.of("scan","projection","verify").contains(run.phase())){activity="scan";work=run.plan.activityProgress();}
        else if(Set.of("fly","cruise","strip","back","arm","settle","recover_flight").contains(run.phase())){
            activity="travel";
            // Whole blocks ignore normal hovering jitter. Route position advances during long transfers.
            var mount=run.observedMount;
            work=run.layer+"|"+run.stop+"|"+(mount==null?"":net.minecraft.core.BlockPos.containing(mount.position()));
        }
        else if(run.inventory.active()){activity="inventory";work=run.inventory.step();}
        result.addProperty("activity",activity);
        try{result.addProperty("activityProgress",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(work.getBytes(java.nio.charset.StandardCharsets.UTF_8))));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        var stop=BuildProjects.data().interruption(project.id());
        boolean failure=!running&&!recovering&&!BuildAutoResume.noticeSuppressed(project.id())&&run.phase().equals("paused")&&stop!=null&&!stop.advice().manual();
        result.addProperty("majorFailure",failure);
        if(failure)stop.addFailureDetails(result);
        return result;
    }
    public static boolean stripActive(){return running&&instance!=null&&instance.mapArt();}
    public static boolean continuousPrinting(){return running && instance!=null && instance.continuous;}
    private boolean effectiveContinuous(){return continuous && !stationaryFallback;}
    private void degradeCruise(String reason){
        if(!effectiveContinuous())return;
        stationaryFallback=true;fallbackProgress=false;discardApproach();flight.fixedCamera(false);
        faultEvent(LOCAL_RECOVER,"cruise_degraded_to_stationary",Map.of("reason",reason,"layer",layer,"confirmed",confirmed));
    }
    private void discardApproach(){
        workRoute=null;route=List.of();stop=clearanceRaises=0;activeLeg=-1;baseWorkY=Double.NaN;
        liveTarget=retryTarget=repairTarget=null;repairSearch=null;repeatLeg=resumeCruise=false;cruiseGoal=null;cruiseRemainder=List.of();
        missed.clear();localTried.clear();
    }
    public static boolean stationaryPrinting(){return running && instance!=null && instance.phase().equals("print");}
    private static final int GUIDANCE_POINTS=10;
    private static void addGuidancePoint(List<Vec3> points,Vec3 p){
        if(p!=null && points.size()<GUIDANCE_POINTS && (points.isEmpty() || p.distanceToSqr(points.getLast())>1e-8))points.add(p);
    }
    private List<Vec3> guidanceWaypoints(String phase){
        boolean moving=phase.equals("cruise") || phase.equals("fly") || phase.equals("strip") && stripStand!=null;
        boolean parked=phase.equals("print") || phase.equals("settle") && afterSettle.equals("print");
        if(!(moving||parked) || current.isEmpty() || repairTarget!=null)return List.of();
        var points=new ArrayList<Vec3>(GUIDANCE_POINTS);
        if(moving){
            addGuidancePoint(points,flight.activeWaypoint());
            addGuidancePoint(points,flight.goal());
            for(var p:flight.queuedWaypoints()){addGuidancePoint(points,p);if(points.size()==GUIDANCE_POINTS)break;}
        }
        if(resumeCruise && cruiseGoal!=null){
            addGuidancePoint(points,cruiseGoal);
            for(var p:cruiseRemainder){addGuidancePoint(points,p);if(points.size()==GUIDANCE_POINTS)break;}
        }
        if(workRoute==null || retryingLayer || finishingLayer || mapArt() || points.size()==GUIDANCE_POINTS)return points;
        var position=observedMount.position();var offset=MC.player.getEyePosition().subtract(position);
        var last=points.isEmpty()?position:points.getLast();
        for(int i=Math.max(0,stop-(repeatLeg?1:0));i<route.size() && points.size()<GUIDANCE_POINTS;i++){
            double level=legHeight(i);
            if(workRoute.sweeping && Math.abs(last.y-level)>.2)addGuidancePoint(points,new Vec3(last.x,level,last.z));
            var p=route.get(i);last=new Vec3(p.x()-offset.x,level,p.z()-offset.z);addGuidancePoint(points,last);
        }
        return points;
    }
    static void drawGuidance(Minecraft mc){
        var run=instance;
        if(!running||run==null||mc.level==null||mc.player==null||mc.getConnection()!=run.connection||run.inventory.active())return;
        String phase=run.phase();
        var waypoints=run.observedMount!=null&&mc.player.getVehicle()==run.observedMount?run.guidanceWaypoints(phase):List.<Vec3>of();
        var block=run.repairTarget!=null?run.repairTarget:run.retryTarget;
        if(block!=null && (!run.current.containsKey(block) || !(phase.equals("cruise") || phase.equals("fly") || phase.equals("print")
                || phase.equals("settle") || phase.equals("strip") && run.stripStand!=null)))block=null;
        if(waypoints.isEmpty()&&block==null)return;
        try(var ignored=mc.collectPerTickGizmos()){
            var from=mc.player.getBoundingBox().getCenter();
            for(int i=0;i<waypoints.size();i++){
                var point=waypoints.get(i);int color=i==0?0xFF4FE1CA:0xDD86C8FF;
                Gizmos.line(from,point,color,2f);
                Gizmos.cuboid(AABB.ofSize(point,.32,.32,.32),GizmoStyle.stroke(color,2f));
                Gizmos.billboardText(Integer.toString(i+1),point.add(0,.45,0),TextGizmo.Style.forColorAndCentered(color));
                from=point;
            }
            if(block!=null)Gizmos.cuboid(block,GizmoStyle.stroke(0xFFFFBB55,2f));
        }
    }
    public static Vec3 cameraMotion() {
        var run=instance;
        if(!running || run==null || !run.effectiveContinuous() || run.inventory.active() || MC.player==null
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
        if(!running || run==null || !run.onPass(p))return false;
        if(run.phase().equals("cruise") && run.priorityTarget!=null && !p.equals(run.priorityTarget) && (!MC.isSameThread() || !run.freshIntent(run.priorityTarget)))return false;
        var wanted=run.targetAt(p);
        if(wanted!=null && MC.isSameThread()){
            var actual=MC.level.getBlockState(p);
            if(run.plan.matchesAt(p,wanted,actual))return false;
            var kind=GhastBlockInteraction.difference(wanted,actual);
            if(!run.mapArt() && (kind==GhastBlockInteraction.Kind.CONTEXT || kind==GhastBlockInteraction.Kind.FLUID))return false;
            if(!run.mapArt() && kind==GhastBlockInteraction.Kind.USE && run.phase().equals("print")
                    && GhastBuildTools.adjustmentItem(wanted,actual)==Items.AIR && emptyHandSlot(MC.player)>=0)return false;
        }
        if(wanted!=null && MC.isSameThread() && run.phase().equals("print") && run.mount().getDeltaMovement().lengthSqr()>.0004
                && !GhastPlacement.rangeOnly(run.continuous,nativePlacement(p,wanted),MC.level.getBlockState(p)))return false;
        if(wanted!=null && run.mapArt() && MC.isSameThread()){
            var shape=wanted.getCollisionShape(run.plan.projectedWorld(),p).move(p.getX(),p.getY(),p.getZ());
            var g=run.mount();if(shape.toAabbs().stream().anyMatch(b->g.getBoundingBox().intersects(b)||run.flight.riderSpace(g).intersects(b)))return false;
        }
        if(wanted!=null && run.mapArt() && MC.isSameThread() && run.phase().equals("strip") && run.needsMapFace(p,wanted)
                && MC.level.getBlockState(p).canBeReplaced() && run.realFace(p)==null)return false;
        return wanted!=null && (!MC.isSameThread() || run.placeable(p,wanted))
            && !(run.continuous && run.phase().equals("cruise")
                && (nativePlacement(p,wanted) && !GhastPlacement.faceOnly(wanted)
                    || MC.isSameThread() && run.stationaryPlacement(p,wanted)));
    }
    private BlockState targetAt(BlockPos p) {
        return current.get(p);
    }
    private static Map<BlockPos,BlockState> projectionBatch(){
        if(!running)return null;
        var run=instance;return run==null?null:run.visibleBatch;
    }
    public static boolean visibleInProjection(BlockPos p){
        var batch=projectionBatch();
        return batch==null || batch.containsKey(p);
    }
    /** Null delegates to the printer's original schematic. Air means this batch has no target here. */
    public static BlockState plannedPrinterTarget(BlockPos p){
        var batch=projectionBatch();return batch==null?null:batch.getOrDefault(p,Blocks.AIR.defaultBlockState());
    }
    private boolean hasSelectedBatch(){return visibleBatch!=null && visibleBatch!=WAITING_FOR_BATCH;}
    private boolean onPass(BlockPos p){
        if(visibleBatch==WAITING_FOR_BATCH)return false;
        var work=workRoute;int leg=activeLeg;
        if(visibleBatch==null || work==null || leg<0 || !work.sweeping)return true;
        return p.equals(liveTarget) || work.owner(p)<=leg;
    }
    private boolean placeable(BlockPos p,BlockState wanted) {
        return MC.level.hasChunkAt(p) && !plan.obstructed(p) && !deferredPlacement.contains(p) && GhastProjectionPlan.canWork(MC.level,p,wanted);
    }
    public static boolean checkingNativePlacement(BlockPos p){
        var run=instance;
        return running && run!=null && MC.isSameThread() && run.phase().equals("print") && !run.mapArt()
            && run.current.containsKey(p) && run.nativePlacement.contains(p) && !run.freshIntent(p);
    }
    public static void unavailableInteraction(BlockPos p,BlockState wanted,BlockState actual,String reason){
        var run=instance;
        if(!running || run==null || !MC.isSameThread() || !run.phase().equals("print") || run.mapArt()
                || run.checkingWorkItems || run.current.get(p)!=wanted || run.freshIntent(p) || MC.level.getBlockState(p)!=actual
                || MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(p))>=Math.pow(MC.player.blockInteractionRange()-.35,2))return;
        run.deferUnchanged(p,reason);
    }
    private boolean rememberNative(BlockPos pos,BlockState wanted) {
        if(!mapArt() || nativeEvidence.computeIfAbsent(wanted,k->new HashSet<>()).size()<3){
            var evidence=nativeEvidence.computeIfAbsent(wanted,k->new HashSet<>());evidence.add(pos.immutable());
            if(!mapArt()||evidence.size()>=3)nativePlacementStates.add(wanted);
        }
        return nativePlacement.add(pos.immutable());
    }
    public static void observeWorkItems(BlockPos pos,BlockState actual,Item[] items) {
        var run=instance;if(!permits() || run==null || run.targetAt(pos)==null)return;
        var next=GhastWorkMaterials.observe(actual,items);var previous=run.workMaterials.put(pos.immutable(),next);
        if(!next.equals(previous))record("printer_work_materials",Map.of("position",pos.toShortString(),"actual",actual.toString(),
            "items",next.items().stream().map(i->net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).toString()).toList()));
    }
    /** EMT can swap several hotbar stacks in one tick. Finish the last placement of one material before switching. */
    public static boolean waitingForMaterialSwitch(BlockState actual,Item[] items){
        var run=instance;
        if(!running || run==null || !run.hasSelectedBatch() || run.lastMaterialTarget==null || !actual.canBeReplaced()
                || !run.pendingEvidence.contains(run.lastMaterialTarget) || !run.freshIntent(run.lastMaterialTarget)
                || items==null || items.length==0)return false;
        for(var item:items)if(!(item instanceof BlockItem) || item==run.lastPrintMaterial)return false;
        return true;
    }
    private GhastWorkMaterials.Requirement workAt(BlockPos pos) {
        var actual=MC.level.getBlockState(pos);var work=workMaterials.get(pos);
        if(work!=null && work.current(actual))return work;
        var wanted=current.get(pos);
        if(checkingWorkItems || wanted==null || !actual.is(wanted.getBlock()) || plan.projectedWorld()==null
                || GhastBlockInteraction.difference(wanted,actual)!=GhastBlockInteraction.Kind.USE
                || GhastBuildTools.adjustmentItem(wanted,actual)!=null)return null;
        // Ask the selected EMT guide for its tool or ingredient before assuming that another block is needed.
        checkingWorkItems=true;
        try{
            var ctx=new me.aleksilassila.litematica.printer.printer.SchematicBlockContext(MC,MC.level,plan.projectedWorld(),pos);
            if(ctx.requiredState!=wanted)return null;
            var action=me.aleksilassila.litematica.printer.guide.Guides.INSTANCE.buildAction(ctx);
            if(action.isEmpty())return null;
            var inputs=GhastWorkMaterials.observe(actual,action.get().getRequiredItems(wanted.getBlock()));
            workMaterials.put(pos.immutable(),inputs);return inputs;
        }finally{checkingWorkItems=false;}
    }
    private boolean toolHeld(Item item) {
        for(int slot=0;slot<36;slot++){
            var stack=MC.player.getInventory().getItem(slot);
            if(stack.is(item) && (!stack.isDamageableItem() || stack.getDamageValue()<stack.getMaxDamage()))return true;
        }
        return false;
    }
    private java.util.stream.Stream<Map.Entry<BlockPos,BlockState>> nearby(Vec3 eye,Vec3 destination,double reach){
        if(workRoute==null)return current.entrySet().stream();
        var cells=new LinkedHashSet<>(workRoute.near(eye.x,eye.z,reach));
        if(destination!=null)cells.addAll(workRoute.near(destination.x,destination.z,reach));
        cells.addAll(missed);if(liveTarget!=null)cells.add(liveTarget);
        return cells.stream().filter(current::containsKey).filter(this::onPass).map(p->Map.entry(p,current.get(p)));
    }
    private void deferPlacement(BlockPos p,String reason) {
        var wanted=current.get(p);if(wanted==null)return;
        if(mapArt()){if(p.equals(airProbe)){airProbeRejected=true;airProbe=null;}plan.map.retain(p);current.remove(p);faultEvent(CELL_DEFER,"map_target_retained",Map.of("position",p.toShortString(),"reason",reason));return;}
        deferred.defer(p,wanted.toString(),reason,retryingLayer);current.remove(p);
        if(hasSelectedBatch())printer.refreshProjection(p);
        if(deferredPlacement.add(p.immutable()))faultEvent(CELL_DEFER,"placement_deferred",Map.of("position",p.toShortString(),"layer",layer,"reason",reason,"final",retryingLayer));
    }
    private void deferUnchanged(BlockPos p,String reason){
        pendingEvidence.remove(p);intentTick.remove(p);adjustmentBefore.remove(p);lastNativeFailure.remove(p);
        deferPlacement(p,reason);
    }
    private void advanceLayer(int next) {
        for(var p:deferredPlacement){placeAttempts.remove(p);lastNativeFailure.remove(p);adjustmentBefore.remove(p);}
        deferredPlacement.clear();
        layer=next;layerStarted=true;workHeightKnown=false;enteringLayer=finishingLayer=false;routeRefill=layerMaterialsChecked=false;current=new LinkedHashMap<>();
        var row=targets.get(layer);if(row!=null)row.forEach((p,state)->{if(!deferred.excluded(p))current.put(p,state);});
        newBatch();confirmationWaits=0;resetWorkRoute();
    }
    private void resetWorkRoute(){
        nextBatch.clear();
        resetBatchRoute(false);
        layerSupplyCycles=0;
    }
    private void activate(){
        lastMaterialTarget=null;lastPrintMaterial=null;
        visibleBatch=mapArt()?null:WAITING_FOR_BATCH;
        running=true;
        if(visibleBatch!=null)printer.refreshProjection();
    }
    private void showBatch(Map<BlockPos,BlockState> selected){
        if(visibleBatch!=selected){visibleBatch=selected;printer.refreshProjection();}
    }
    private void closePrinter(){
        try{showBatch(null);}finally{printer.close();}
    }
    private boolean newBatch(){
        flightRecoveryWaits=continuousFailures=0;
        if(stationaryFallback && fallbackProgress){
            stationaryFallback=false;flight.fixedCamera(continuous);
            faultEvent(LOCAL_RECOVER,"cruise_restored",Map.of("layer",layer,"confirmed",confirmed));
            return true;
        }
        return false;
    }
    private void resetBatchRoute(boolean continueSweep){
        heightCalibrationTried=false;
        if(visibleBatch!=null)showBatch(WAITING_FOR_BATCH);
        blockedStarts.clear();missingSince.clear();batchShortages.clear();shortageReviewSince=-1;
        if(continueSweep){
            route=workRoute.route().stops();stop=Math.max(0,stop-1);
        }else{
            workRoute=null;route=List.of();stop=0;baseWorkY=Double.NaN;tallCells.clear();
        }
        routeRound=supplyPlanRetries=0;
        routeRefill=layerMaterialsChecked=resumeCruise=false;cruiseGoal=null;retryTarget=repairTarget=null;repairSearch=null;
        missed.clear();localTried.clear();activeLeg=refillLeg=-1;
        liveTarget=refillTarget=plannedShortage=null;repeatLeg=false;refillStops=List.of();etaSeconds=0;etaTick=-20;
        supplyWindow=currentWindow=Map.of();materialDisplayTick=Long.MIN_VALUE;
    }
    public static void record(String type,Map<String,?> data) {
        var run=instance;if(run==null||run.journal==null)return;
        if(type.equals("place_packet")){
            long now=System.currentTimeMillis();run.lastPlace=now;
            if(run.mapArt()&&now<run.nextMapPacketSample)return;
            run.nextMapPacketSample=now+5000;
        }
        run.journal.event(type,data);
    }
    private void recordLocal(String type,Map<String,?> data){journal.event(type,data);}
    private void faultEvent(BuildFaultLevel level,String type,Map<String,?> data){
        var fields=new LinkedHashMap<String,Object>(data);fields.put("faultLevel",level.name());fields.put("phase",phase());
        journal.event(type,fields);
    }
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
        String place="Y"+layer+(route.isEmpty()?"":" · "+(effectiveContinuous()?"路线点 ":"工位 ")+Math.min(stop,route.size())+"/"+route.size());
        if(retryingLayer){
            String ys=current.keySet().stream().map(BlockPos::getY).distinct().sorted().map(y->"Y"+y).collect(java.util.stream.Collectors.joining("/"));
            place="主施工 Y"+layer+(ys.isEmpty()?" · 补放核对":" · 补放 "+ys);
        }
        String counts=phase().equals("verify")?"正在逐格回查整座建筑":!plan.done()?"材料及剩余数量核算中"
            :place+(retryingLayer?" · 补放剩 ":" · 本层剩 ")+(current.size()+nextBatch.size())
                +(nextBatch.isEmpty()?"":" · 本批剩 "+current.size())+" · 总剩 "+remaining+" 格";
        if(mapArt()&&plan.map.progress!=null){remaining=plan.map.remaining();counts=plan.map.location()+" · 全图剩 "+remaining+" 格 · 遗留 "+plan.map.progress.retained()+" 格";}
        else if(phase().equals("complete"))remaining=Math.max(remaining,deferred.failures());
        else if(phase().equals("verify")&&plan.done())remaining=plan.targets().values().stream().mapToLong(Map::size).sum();
        var lines=new ArrayList<>(List.of("累计运行 · "+BuildProjectHistory.duration(usageClock.activeMillis()),
            BuildFeedback.progress(totalTargets,remaining),"当前 · "+status+" · "+elapsed,counts));
        if(!mapArt()&&workRoute!=null&&!current.isEmpty()&&!phase().equals("complete")&&!phase().equals("verify")){
            if(ticks-etaTick>=20){
                etaTick=ticks;etaSeconds=remainingSeconds();
            }
            lines.add("预计本层 "+etaDuration(etaSeconds)+" · 全工程粗估 "+etaDuration(etaSeconds+laterSeconds)+"（不含临时合成）");
        }
        progress=List.copyOf(lines);
    }
    private static String etaDuration(double seconds){
        long n=Math.max(1,Math.round(seconds));
        if(n<60)return n+" 秒";
        if(n<3600)return n/60+" 分 "+n%60+" 秒";
        return n/3600+" 小时 "+n/60%60+" 分";
    }
    private double remainingSeconds(){
        int first=Math.max(0,Math.min(stop-1,workRoute.batches.size()));
        var pending=new HashSet<>(current.keySet());pending.addAll(nextBatch.keySet());
        double travel=workRoute.remainingSeconds(eyePoint(),first,pending,Math.abs(upperWorkY-baseWorkY));
        if(liveTarget!=null)travel+=.20412*Math.max(0,eyePoint().distance(LayerWorkRoute.point(liveTarget))-workRoute.radius);
        return travel+LayerSweep.receiptSeconds(refillStops.size(),layerSupplyCycles==0);
    }
    private void estimateLater(){
        // Future inventory and the actual seat height will be known on layer entry. Extrapolate
        // the active plan per remaining cell; replace the projection as each real plan is built.
        long future=targets.tailMap(layer,false).values().stream().mapToLong(Map::size).sum();
        int pending=current.size()+nextBatch.size();
        laterSeconds=pending==0?0:remainingSeconds()*future/pending;
    }
    public static void chunkSnapshot(int x,int z){
        var run=instance;if(!running||run==null||MC.level==null||run.plan==null||!MC.level.hasChunkAt(new BlockPos(x<<4,0,z<<4)))return;
        if(run.mapArt()){
            if(run.plan.map.progress!=null)run.plan.map.chunk(MC.level,x,z);
            for(var p:List.copyOf(run.current.keySet()))if((p.getX()>>4)==x&&(p.getZ()>>4)==z)blockEcho(p,MC.level.getBlockState(p));
        }else for(var p:run.plan.chunkTargets(x,z))blockEcho(p,MC.level.getBlockState(p));
    }
    public static void blockEcho(BlockPos p,BlockState state) {
        if(!running || instance==null)return;
        var run=instance;
        if(run.mapArt())run.plan.map.echo(p,state);
        var expected=run.plan.wantedAt(p);
        if(expected==null){
            if(!run.mapArt() && run.pendingEvidence.remove(p))run.echoed.put(p.immutable(),state);
            return;
        }
        var layer=run.plan.targets().get(p.getY());
        boolean matches=run.plan.matchesAt(p,expected,state);
        if(matches)run.materialShortages.remove(p);
        if(p.equals(run.airProbe)){
            run.provenAir=matches;run.airProbeRejected=!matches;run.airProbe=null;
        }
        if(run.mapArt()){
            if(run.current.containsKey(p)){
                run.echoed.put(p.immutable(),state);
                if(!matches && run.continuous && run.placeAttempts.containsKey(p) && GhastPrinter.protocolRejected(expected,state))run.rememberNative(p,expected);
            }
            return;
        }
        if(run.pendingEvidence.remove(p) || matches && run.deferred.excluded(p)){
            if(GhastBlockInteraction.advanced(expected,run.adjustmentBefore.remove(p),state)){
                run.placeAttempts.put(p.immutable(),1);run.lastProgress=run.ticks;
            }
            if(!matches && run.nativePlacement.contains(p) && state.is(expected.getBlock())
                    && GhastBlockInteraction.difference(expected,state)==GhastBlockInteraction.Kind.REBUILD
                    && state==run.lastNativeFailure.put(p.immutable(),state)){
                run.deferUnchanged(p,"两次原生放置得到相同错误状态 · "+GhastBlockInteraction.outstanding(expected,state));return;
            }
            if(matches && run.intentTick.containsKey(p) && run.phase().equals("cruise"))
                run.observePlacement(expected.getBlock().asItem());
            run.intentTick.remove(p);run.deferred.resolved(p);run.deferredPlacement.remove(p);
            if(matches && !run.current.containsKey(p)){var row=run.targets.get(p.getY());if(row!=null&&row.remove(p)!=null)run.confirmProgress(1);run.nextBatch.remove(p);}
            if(!matches && run.layerStarted && p.getY()==run.layer && !run.current.containsKey(p)){
                run.reopenCell(p,expected);
            }
        }
        boolean matchedAtScan=layer==null||!layer.containsKey(p);
        if(matchedAtScan&&!matches){
            run.plan.markNeeded(p,expected);layer=run.plan.targets().get(p.getY());
        }
        if(layer!=null && layer.containsKey(p)) {
            if(matches && !run.current.containsKey(p) && !run.targets.getOrDefault(p.getY(),Map.of()).containsKey(p))return;
            run.echoed.put(p.immutable(),state);
            record("server_block",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString()));
            var wanted=layer.get(p);
            if(!matches && GhastProjectionPlan.requiresRepair(wanted,state))run.replacements.add(p.immutable());
            if(run.continuous && run.placeAttempts.containsKey(p) && GhastPrinter.protocolRejected(wanted,state)
                    && run.rememberNative(p,wanted))
                record("printer_protocol_rejected",Map.of("position",p.toShortString(),"wanted",wanted.toString(),
                    "actual",state.toString(),"attempt",run.placeAttempts.get(p)));
            var remaining=run.targets.get(p.getY());
            if((remaining==null || !remaining.containsKey(p)) && !run.plan.matchesAt(p,layer.get(p),state)) {
                if(remaining==null){remaining=new LinkedHashMap<>();run.targets.put(p.getY(),remaining);}
                remaining.put(p.immutable(),layer.get(p));
                if(run.layerStarted && p.getY()==run.layer && !run.deferred.excluded(p))run.reopenCell(p,wanted);
                if(run.plan.done() && (run.layerStarted || matchedAtScan || run.totalTargets>=0 && !run.phase().equals("scan") && !run.phase().equals("projection"))){
                    run.replacements.add(p.immutable());run.localTried.remove(p);
                    if(run.current.containsKey(p))run.missed.add(p.immutable());
                }
                run.confirmed=Math.max(0,run.confirmed-1);
                var previous=run.reversals.get(p);
                int count=previous!=null && previous.state()==state && run.ticks-previous.tick()<=1200?previous.count()+1:1;
                run.reversals.put(p.immutable(),new Reversal(state,run.ticks,count));
                if(count>=3){
                    String reason="同一位置反复从已确认状态变回 "+state+"，等待现场条件改变";
                    if(run.current.containsKey(p))run.deferUnchanged(p,reason);
                    else {run.nextBatch.remove(p);run.deferred.defer(p,wanted.toString(),reason,run.retryingLayer);}
                }
                record("confirmed_block_changed",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString(),"activeLayer",run.layer));
            }
        }
        if(!matches && state.isAir() && run.hasSelectedBatch() && run.machine.prints(run.continuous,run.supply!=null)
                && run.current.containsKey(p) && run.replacements.contains(p)){
            run.intentTick.remove(p);
            if(!run.repairFunded(p,expected))run.queueShortage(p);
        }
    }
    private boolean repairFunded(BlockPos p,BlockState wanted){
        var have=GhastInventory.counts(false);var use=useAt(p,wanted,have);
        if(use.isEmpty())return true;
        var reserved=remainingDemand(have);
        for(var e:use.entrySet()){
            long n=reserved.getOrDefault(e.getKey(),0L);
            if(!current.containsKey(p))n=e.getKey().getDefaultInstance().isDamageableItem()?Math.max(n,e.getValue()):n+e.getValue();
            if(n>have.getOrDefault(e.getKey(),0L))return false;
        }
        return true;
    }
    private void reopenCell(BlockPos p,BlockState wanted){
        if(hasSelectedBatch() && !current.containsKey(p)){
            // Keep this load's stock reserved. A spontaneous repair may use only a genuine spare
            // and only if the existing flight still covers it.
            if(nextBatch.containsKey(p))return;
            boolean along=workRoute!=null && workRoute.owner(p)>=Math.max(0,stop-1) && workRoute.owner(p)<route.size();
            if(!along || !repairFunded(p,wanted)){nextBatch.put(p.immutable(),wanted);return;}
        }
        current.put(p.immutable(),wanted);missed.add(p.immutable());
        if(hasSelectedBatch())printer.refreshProjection(p);
    }
    private void checkBatchStock(Map<Item,Long> have){
        missingSince.keySet().removeIf(p->!current.containsKey(p) || hasWorkMaterial(Map.entry(p,current.get(p)),have));
        Map<Item,Long> reserved=null;
        for(var it=batchShortages.iterator();it.hasNext();){
            var p=it.next();var state=nextBatch.get(p);
            if(state==null){it.remove();continue;}
            if(inspectWork(Map.entry(p,state),have)!=Work.READY)continue;
            var cost=useAt(p,state,have);
            if(reserved==null)reserved=remainingDemand(have);
            boolean funded=true;
            for(var e:cost.entrySet()){
                long held=reserved.getOrDefault(e.getKey(),0L);
                long need=e.getKey().getDefaultInstance().isDamageableItem()?Math.max(held,e.getValue()):held+e.getValue();
                if(need>have.getOrDefault(e.getKey(),0L)){funded=false;break;}
            }
            if(!funded)continue;
            for(var e:cost.entrySet())reserved.merge(e.getKey(),e.getValue(),e.getKey().getDefaultInstance().isDamageableItem()?Math::max:Long::sum);
            it.remove();nextBatch.remove(p);materialShortages.remove(p);current.put(p,state);
            if(workRoute!=null && workRoute.owner(p)<stop){missed.add(p);localTried.remove(p);}
            printer.refreshProjection(p);
        }
    }
    private void deferMissingStock(BlockPos p){
        if(!replacements.contains(p) && ticks-missingSince.computeIfAbsent(p,k->ticks)<16)return;
        queueShortage(p);
    }
    private void queueShortage(BlockPos p){
        var wanted=current.remove(p);if(wanted==null)return;
        nextBatch.put(p.immutable(),wanted);
        materialShortages.add(p.immutable());missingSince.remove(p);
        if(!replacements.contains(p))batchShortages.add(p.immutable());
        missed.remove(p);intentTick.remove(p);
        printer.refreshProjection(p);
        recordLocal(replacements.contains(p)?"replacement_next_batch":"shortage_next_batch",Map.of("layer",layer,"position",p.toShortString(),"wanted",wanted.toString()));
    }
    public static void checkpoint() {
        var run=instance;if(run==null || run.journal==null)return;
        var state=new LinkedHashMap<String,Object>();
        state.put("machine",run.machine.snapshot());state.put("phase",run.phase());state.put("status",run.status);state.put("projection",run.plan.fingerprint());state.put("mount",run.mountId.toString());
        var project=BuildProjects.running();if(project!=null){state.put("projectId",project.id());state.put("projectName",project.name());}
        if(run.explicitRepair)state.put("repairMode",true);
        if(!run.replacements.isEmpty())state.put("replacementCells",run.replacements.stream().map(BlockPos::asLong).toList());
        if(!run.materialShortages.isEmpty())state.put("materialShortages",run.materialShortages.stream().map(BlockPos::asLong).toList());
        state.put("layer",run.layer);state.put("position",position());
        state.put("activeMillis",run.usageClock.activeMillis());
        state.put("deferredWork",run.journal.ledger(run.deferred));
        int main=run.layerStarted||run.retryingLayer||run.plan.done()?run.layer:run.resumeLayer;
        if(main!=Integer.MIN_VALUE)state.put("mainLayer",main);
        if(run.workHeightKnown)state.put("workingHeight",run.workY);
        else if(main==run.resumeLayer && Double.isFinite(run.resumeHeight))state.put("workingHeight",run.resumeHeight);
        if(run.mapArt() && run.plan.map.progress!=null){
            state.put("remainingBlocks",run.plan.map.remaining());state.put("confirmed",run.plan.map.progress.confirmed());
            state.put("mapCursor",run.plan.map.progress.cursor);run.journal.mapProgress(run.plan.map.progress);
        }else if(run.totalTargets>=0){
            state.put("remainingBlocks",run.targets.values().stream().mapToLong(Map::size).sum());state.put("confirmed",run.confirmed);
        }
        if(run.phase().equals("complete"))state.put("totalTargets",run.mapArt()?run.plan.map.total():run.totalTargets);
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
        catch(IllegalStateException error){faultEvent(FATAL_PAUSE,"state_transition_rejected",Map.of("next",next,"reason",error.getMessage()));throw error;}
    }
    private void transition(String next,String detail) {
        printerPermitted=false;priorityTarget=null;
        moveState(next,detail);recordUsage(next,running);status=detail;age=stable=0;retriedLocal=waitingRouteChunk=false;chunkWait="";
        recordLocal("phase",Map.of("phase",next,"detail",detail,"layer",layer,"position",position()));
        if(ticks-lastCheckpointTick>=20 || next.equals("supply") || next.equals("back")){checkpoint();lastCheckpointTick=ticks;}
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
        if(supplyPosition==null)throw new IllegalStateException("缺少背顶站稳后的补货工位记录");
        var position=mount().position();
        if(layer==supplyLayer && position.distanceToSqr(supplyPosition)<=.04)return;
        faultEvent(LOCAL_RECOVER,"supply_anchor_drifted",Map.of("from",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"to",List.of(position.x,position.y,position.z),
            "fromLayer",supplyLayer,"layer",layer,"pendingOrder",supply!=null && supply.pending()));
        supplyPosition=position;supplyLayer=layer;printAfterSupply=false;
        discardApproach();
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
        if(mountWasHurt || observedMount.hurtTime>0 || health<mountHealth || !observedMount.isAlive() || observedMount.isRemoved()) {
            faultEvent(FATAL_PAUSE,"mount_unsafe",Map.of("previousHealth",mountHealth,"mountState",mountState(),"damageSignal",mountWasHurt));
            throw new IllegalStateException(observedMount.isRemoved()?"绑定乐魂已消失，施工已暂停":"乐魂受伤，已停止施工以免继续受损");
        }
        mountHealth=health;
    }
    private void waitForChunk(String site,String detail){
        printerPermitted=false;printer.pause();flight.coast();status=detail;
        if(chunkWait.isEmpty())chunkWaitSince=age;
        if(!chunkWait.equals(site)){
            chunkWait=site;
            faultEvent(LOCAL_RECOVER,"chunk_hover_wait",Map.of("site",site,"limitTicks",200,"layer",layer,"remaining",current.size()));
        }
        if(age-chunkWaitSince>=200){
            faultEvent(LOCAL_RECOVER,"chunk_hover_timeout",Map.of("site",site,"ticks",age-chunkWaitSince,"remaining",current.size()));
            throw new GhastRecovery.Transient(GhastRecovery.Cause.CHUNK_UNLOADED,detail);
        }
    }
    private void localTimeout(int limit,String reason,boolean remount){
        if(age<limit-20)return;
        if(retriedLocal){if(age>limit+20)throw new IllegalStateException(reason);return;}
        var ghast=mount();checkMountHealth();
        flight.release();if(remount)flight.mount(ghast);
        retriedLocal=true;stable=0;
        faultEvent(LOCAL_RECOVER,"local_recovery_retry",Map.of("reason",reason,"ticks",age,"mount",mountId.toString(),"remount",remount));
    }
    private void checkPersistence(){
        if(!journal.failure().isEmpty())throw new IllegalStateException("施工记录写入失败 "+journal.failure());
        String warning=BuildProjects.warning();if(!warning.isEmpty())throw new IllegalStateException(warning);
    }
    private void tick() {
        try {
            ticks++;age++;
            dev.cloudflight.compat.AutomationCameraGuard.requireBody();
            if(MC.player==null || MC.level==null || MC.getConnection()!=connection)throw new IllegalStateException("客户端连接变化");
            checkPersistence();
            if(supply!=null && supply.pending() && !machine.holdsOriginalOrder())throw new IllegalStateException("原单未结清，禁止在当前阶段继续施工");
            var equipment=GhastEquipment.read(MC.player);
            if(equipment.mount()!=null){
                if(!mountId.equals(equipment.mount()) || !equipment.harness())throw new IllegalStateException("失去绑定乐魂或专用挽具");
            }else if(!phase().equals("back") || MC.player.isPassenger() || !GhastEquipment.harness(mount()))throw new IllegalStateException("失去绑定乐魂或专用挽具");
            if(equipment.driver())seatOffset=MC.player.getEyePosition().subtract(mount().position());
            if(!equipment.chest())throw new IllegalStateException("延展 IV 装备被更换");
            if(MC.player.getHealth()<10)throw new IllegalStateException("角色生命值过低");
            if(MC.player.getFoodData().getFoodLevel()<=6)throw new IllegalStateException("角色需要补充食物");
            GhastPacketTrace.drain();
            checkMountHealth();
            var screen=MinecraftCompat.screen(MC);
            if(screen!=null && !(inventory.active() && screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container
                    && container.getMenu()==MC.player.containerMenu && MC.player.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu))
                throw new IllegalStateException("玩家打开界面，施工交还手动操作");
            if(!plan.boundScene()){repairProjection();return;}
            if(ticks%20==0) {
                recordLocal("sample",Map.of("phase",phase(),"layer",layer,"remaining",current.size(),"confirmed",mapArt()&&plan.map.progress!=null?plan.map.progress.confirmed():confirmed,"position",position(),
                    "mountPosition",mount().position().toString(),"pose",equipment.pose(),"health",MC.player.getHealth(),"inventory",GhastInventory.snapshot(),
                    "flight",Map.of("velocity",mount().getDeltaMovement().toString(),"mountYaw",mount().getYRot(),"playerYaw",MC.player.getYRot(),
                        "playerPitch",MC.player.getXRot(),"target",String.valueOf(flight.goal()),
                        "selectedSlot",MC.player.getInventory().getSelectedSlot(),"heldItem",MC.player.getMainHandItem().toString(),
                        "mountEntityId",mount().getId(),"playerEntityId",MC.player.getId(),"mountState",mountState())));
                checkpoint();checkPersistence();
            }
            if(waitingRouteChunk){
                if(!equipment.driver())throw new IllegalStateException("等待区块时失去绑定乐魂驾驶位");
                waitingRouteChunk=false;nextStop();return;
            }
            switch(phase()) {
                case "projection" -> finishProjectionRepair();
                case "scan" -> scan();
                case "strip" -> strip();
                case "back" -> {
                    var ghast=mount();
                    if(equipment.driver()) {
                        if(ghast.getDeltaMovement().lengthSqr()>1e-8) {
                            flight.coast();status="补货前先停止移动，再下鞍站稳";
                            localTimeout(200,"补货前乐魂未能停稳",false);
                            return;
                        }
                        if(!MC.level.noCollision(MC.player,flight.riderSpace(ghast)))throw new IllegalStateException("乐魂背顶头顶空间不足，无法安全下鞍，请先移至开阔位置");
                        localTimeout(160,"下鞍后未能站在乐魂背顶",false);flight.dismount();return;
                    }
                    flight.release();
                    if(onBack()) { if(++stable>=8) {
                        if(afterBack.equals("supply") && supplyPosition==null) {
                            supplyPosition=ghast.position();supplyLayer=layer;
                            recordLocal("supply_anchor",Map.of("layer",layer,"position",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"continuePrint",printAfterSupply,"stop",stop));
                        }
                        transition(afterBack,"背顶站稳，执行"+afterBack);
                    } }
                    else { stable=0;localTimeout(160,"下鞍后未能站在乐魂背顶",false); }
                }
                case "preflight" -> {
                    if(supply==null)supply=GhastSupply.direct(allDemand(),true);
                    supply.tick();status="核料与合成 · "+supply.status();
                    if(supply.ready()){supply=null;transition("choose","全部用料已核实，规划当前层");}
                }
                case "supply" -> {
                    if(!equipment.onBack() || !mountId.equals(equipment.mount()))throw new IllegalStateException("补货必须站在本任务乐魂背顶");
                    supply();
                }
                case "choose" -> choose();
                case "arm" -> {
                    if(!mapArt() && !hasLayerMaterial(GhastInventory.counts(false))){
                        printer.pause();flight.coast();transition("choose","骑乘前重新核对本批材料和放置回执");return;
                    }
                    if(equipment.driver() && mountId.equals(equipment.mount())) {
                        flight.release();
                        if(!supplyCycle.isEmpty()){
                            var cycle=new LinkedHashMap<String,Object>(supplyCycle);cycle.put("elapsedMs",supplyStarted==0?0:Math.min(1_000_000_000L,Math.max(0,System.currentTimeMillis()-supplyStarted)));
                            recordLocal("supply_cycle_finished_v1",cycle);supplyCycle=Map.of();
                        }
                        if(mapArt()){transition("strip","沿地图画条带施工");return;}
                        if(printAfterSupply)checkSupplyPosition();
                        if(printAfterSupply) {
                            printAfterSupply=false;lastProgress=ticks;
                            printer.layer(layer);
                            if(effectiveContinuous() && resumeCruise && cruiseGoal!=null)resumeCruise("原位补货完成，继续沿路打印");
                            else {transition("print","原位补货完成，继续当前工位");printer.print();}
                            recordLocal("supply_same_stop_resumed",Map.of("layer",layer,"position",List.of(supplyPosition.x,supplyPosition.y,supplyPosition.z),"stop",stop));
                        }else beginRoute();
                        return;
                    }
                    // Mount prediction can report a passenger before the server confirms the driving seat.
                    if(MC.player.getVehicle() instanceof HappyGhast g && g.getUUID().equals(mountId)) {
                        flight.release();
                        localTimeout(160,"重新骑乘未获服务端驾驶位确认",false);
                        if(age%20==0)recordLocal("mount_confirmation_wait",Map.of("ticks",age,"mount",mountId.toString(),"pose",equipment.pose()));
                        return;
                    }
                    if(!onBack())throw new IllegalStateException("请站在绑定乐魂背顶");
                    if(age<140 && age%15==1)flight.mount(mount());
                    localTimeout(160,"重新骑乘未获服务端确认",true);
                }
                case "fly" -> {
                    if(!equipment.driver() || !mountId.equals(equipment.mount()))throw new IllegalStateException("飞行时失去绑定乐魂驾驶位");
                    if(repairTarget!=null && (!chunkWait.isEmpty() || !MC.level.hasChunkAt(repairTarget)) && prepareRepairRoute())return;
                    if(!hasLayerMaterial(GhastInventory.counts(false))){
                        printer.pause();flight.coast();transition("choose","当前工位没有可执行的放置操作，先核对材料与回执");return;
                    }
                    if(prepareRepairRoute())return;
                    if(flight.move(mount())) {
                        flight.release();
                        if(enteringLayer){enteringLayer=false;nextStop();return;}
                        if(raiseForPlacement(equipment))return;
                        lastProgress=ticks;transition("print","在工位范围打印");printer.print();
                    }
                }
                case "cruise" -> cruise(equipment);
                case "settle" -> {
                    printer.pause();flight.coast();
                    if((!equipment.driver() && !onBack()) || !mountId.equals(equipment.mount()))throw new IllegalStateException("停稳时失去绑定乐魂");
                    if(mount().getDeltaMovement().lengthSqr()>1e-8){stable=0;localTimeout(200,"乐魂未能停稳，已暂停",false);return;}
                    if(++stable<3)return;
                    if(afterSettle.equals("supply")){supply=null;back("supply",true);}
                    else if(afterSettle.equals("arm"))transition("arm","交互完成，回到驾驶位");
                    else {lastProgress=ticks;transition("print","停稳后处理放置或状态修正");printer.print();}
                }
                case "recover_flight" -> {
                    flight.release();
                    if(!equipment.driver() || !equipment.harness() || !mountId.equals(equipment.mount()))throw new IllegalStateException("等待停稳时失去绑定乐魂驾驶位");
                    if(age<40 || mount().getDeltaMovement().lengthSqr()>.001225){stable=0;localTimeout(200,"乐魂未能在受控等待内停稳",false);return;}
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
            boolean pending=supply!=null && supply.pending();
            try{
                if(GhastRecovery.level(failure,pending)==LOCAL_RECOVER){
                    checkPersistence();checkMountHealth();
                    if(GhastRecovery.flight(failure,0) && recoverFlight(failure,GhastEquipment.read(MC.player)))return;
                }
            }catch(Throwable recoveryFailure){failure=recoveryFailure;}
            var level=GhastRecovery.level(failure,pending);
            faultEvent(level,"failure",Map.of("exception",failure.getClass().getName(),"reason",FlightClient.message(failure),"trace",Arrays.toString(failure.getStackTrace())));
            pause(FlightClient.message(failure),level==LOCAL_RECOVER);
        }
    }
    private boolean recoverFlight(Throwable failure,GhastEquipment gear){
        if(!gear.driver() || !gear.harness() || !gear.chest() || !mountId.equals(gear.mount()))throw new IllegalStateException("飞行恢复时失去绑定乐魂或装备");
        if(phase().equals("strip")){
            stripTry++;stripStand=null;stripPrinting=false;printer.pause();flight.coast();
            faultEvent(LOCAL_RECOVER,"strip_flight_blocked",Map.of("attempt",stripTry,"reason",failure.getMessage()));return true;
        }
        prune();
        if(liftingDeparture){
            liftingDeparture=false;
            if(current.containsKey(repairTarget))parkBlockedDeparture(repairTarget);
            else{repairTarget=null;repairSearch=null;nextStop();}
            return true;
        }
        if(retryTarget!=null && current.containsKey(retryTarget)){
            if(!retryDeparture(retryTarget,flight.goal()) && !liftDeparture(retryTarget))parkBlockedDeparture(retryTarget);
            return true;
        }
        if(liveTarget!=null){faultEvent(LOCAL_RECOVER,"local_approach_blocked",Map.of("target",liveTarget.toShortString()));
            finishLiveRepair();printer.pause();flight.coast();nextStop();return true;}
        if(!(phase().equals("fly") || phase().equals("cruise")) || !GhastRecovery.flight(failure,routeRound))return false;
        flight.release();printer.pause();
        faultEvent(LOCAL_RECOVER,"flight_recovery_wait",Map.of("attempt",routeRound+1,"reason",failure.getMessage(),"layer",layer,"consecutive",++flightRecoveryWaits));
        if(flightRecoveryWaits>=2)degradeCruise("flight_recovery_wait");
        transition("recover_flight","通道受阻或移动停滞，停稳后重规划当前层");return true;
    }
    private void scan()throws Exception {
        plan.tick();status=plan.progress();
        if(!plan.done())return;
        if(plan.unknown()>0 || plan.unknownCost()>0)throw new IllegalStateException("投影仍有待勘测或用料未知格 "+plan.omissions());
        BuildProjects.recordMaterials(plan);
        if(!reconciling)BuildProjects.requireCapacity(plan);
        var blockers=BuildProjects.blockers(onBack());if(!blockers.isEmpty())throw new IllegalStateException(String.join("；",blockers));
        if(mapArt()){
            if(explicitRepair){plan.map.progress.reopen();explicitRepair=false;}
            plan.map.advance();totalTargets=plan.map.total();current=new LinkedHashMap<>();stripStand=null;stripTry=0;
            if(plan.map.finished()){complete();return;}
            back("preflight",false);return;
        }
        selectScannedWork();
        if(targets.isEmpty() && !reconciling){complete();return;}
        printer.layer(layer);
        if(current.isEmpty())printAfterSupply=false;
        back(reconciling?"supply":"preflight");
    }
    private void selectScannedWork(){
        targets.clear();
        routeRound=0;deferredPlacement.clear();placeAttempts.clear();adjustmentBefore.clear();lastNativeFailure.clear();
        plan.targets().forEach((y,map)->targets.put(y,new LinkedHashMap<>(map)));
        totalTargets=plan.totalTargets();
        if(!targets.isEmpty() && !reconciling && !deferred.retrying() && !explicitRepair){
            int previous=resumeLayer;
            resumeLayer=GhastProjectionPlan.startingLayer(targets,plan.highestPlaced()).orElse(plan.highestPlaced());
            if(resumeLayer!=previous)resumeHeight=Double.NaN;
            recordLocal("starting_layer_selected",Map.of("layer",resumeLayer,"highestPlaced",plan.highestPlaced(),"reason","按投影内已有方块的最高层接续，无已建方块则从最低未建层开始"));
        }
        if(!reconciling && !explicitRepair){
            int first=deferred.resumeRouteLayer(e->{var row=targets.get(e.pos().getY());return row!=null && row.containsKey(e.pos());});
            if(first!=Integer.MAX_VALUE){
                resumeLayer=resumeLayer==Integer.MIN_VALUE?first:Math.min(first,resumeLayer);resumeHeight=Double.NaN;
                recordLocal("route_work_restored",Map.of("layer",resumeLayer,"reason","按现场缺格恢复先前通道受阻的楼层"));
            }
        }
        reconcileDeferred();
        seedNativeRepairs();
        recordLocal("projection_scanned",Map.of("targets",targets.values().stream().mapToLong(Map::size).sum(),"materials",GhastSupply.ids(allDemand())));
        retryingLayer=finishingLayer=routeRefill=layerMaterialsChecked=false;layerStarted=false;workHeightKnown=false;current=new LinkedHashMap<>();
        layer=reconciling && supplyPosition!=null?supplyLayer:resumeLayer!=Integer.MIN_VALUE?resumeLayer:targets.isEmpty()?0:targets.firstKey();
        if(deferred.retrying()){
            retryingLayer=true;for(var pos:deferred.beginRetry()){var row=targets.get(pos.getY());if(row!=null&&row.containsKey(pos))current.put(pos,row.get(pos));}
            layer=deferred.completedThrough();workY=deferred.retryHeight();workHeightKnown=true;
        }
    }
    private void repairProjection()throws Exception {
        printer.pause();flight.release();
        if(!projectionRepair){projectionRepair=true;projectionFrom=phase();projectionAttempts=0;transition("projection","投影被关闭或改变，停止打印并恢复工程投影");}
        if(inventory.active()){inventory.tick();status="先完成当前物品操作，再恢复工程投影";return;}
        if(++projectionAttempts>3)throw new IllegalStateException("工程投影连续恢复仍不稳定，请关闭干扰投影的操作后继续");
        BuildProjects.restoreBoundProjection();rescan();
        faultEvent(LOCAL_RECOVER,"projection_restore_started",Map.of("from",projectionFrom,"attempt",projectionAttempts));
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
        if(mapArt())return layerDemand(plan.map.window(MC.level,128,false,0,0,false));
        var blocks=new LinkedHashMap<BlockPos,BlockState>();
        targets.values().forEach(row->row.forEach((p,state)->{if(!deferred.failed(p))blocks.put(p,state);}));
        return layerDemand(blocks);
    }
    private Vec3 driverOffset(){
        var ghast=mount();
        if(MC.player.getVehicle()==ghast)return seatOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(seatOffset!=null)return seatOffset;
        return ghast.getPassengerRidingPosition(MC.player).subtract(MC.player.getVehicleAttachmentPoint(ghast))
            .add(0,MC.player.getEyeHeight(),0).subtract(ghast.position());
    }
    private double radiusAt(double height){
        return LayerSweep.radius(MC.player.blockInteractionRange()-.25,height+driverOffset().y-layer-.5,effectiveContinuous()?.2:.65);
    }
    private void prepareLayerHeight(){
        if(Double.isFinite(baseWorkY))return;
        var ghast=mount();
        double low=layer+1.3,high=low;
        tallCells.clear();
        if(!retryingLayer){
            var candidates=new LinkedHashSet<>(plan.tallAt(layer));candidates.addAll(current.keySet());
            for(var p:candidates){
                double top=GhastProjectionPlan.blockTop(MC.level,p,MC.level.getBlockState(p));
                var wanted=current.get(p);
                if(wanted!=null)top=Math.max(top,GhastProjectionPlan.blockTop(plan.projectedWorld(),p,wanted));
                if(top>1){tallCells.add(p);high=Math.max(high,layer+top+.3);}
            }
        }
        if(retryingLayer)low=workY;
        else if(!effectiveContinuous())low=high;
        // A saved height is a safe entry level. Resume ordinary low passes once descent is clear.
        if(resumeLayer==layer && Double.isFinite(resumeHeight) && !effectiveContinuous())low=Math.max(low,resumeHeight);
        if(ghast.getY()>low && radiusAt(ghast.getY())>.1 &&
                !flight.clearPath(ghast,ghast.position(),new Vec3(ghast.getX(),low,ghast.getZ())))low=ghast.getY();
        baseWorkY=low;upperWorkY=Math.max(high,low);
        if(upperWorkY<=low)tallCells.clear();
    }
    private LayerWorkRoute routeFor(double radius){
        if(!Double.isFinite(radius)||radius<=0)throw new IllegalStateException("骑乘眼位超出本层有效打印距离");
        if(workRoute==null||!workRoute.covers(current.keySet())||Math.abs(workRoute.radius-radius)>.05){
            prepareLayerHeight();
            var ghast=mount();var offset=driverOffset();
            var from=new LayerRoute.Point(ghast.getX()+offset.x,ghast.getZ()+offset.z);
            var parked=new HashSet<BlockPos>();
            if(effectiveContinuous())current.forEach((p,state)->{if(stationaryPlacement(p,state))parked.add(p);});
            var body=ghast.getBoundingBox();
            double clearance=Math.hypot(body.getXsize()/2+.8,body.getZsize()/2+.8)+offset.horizontalDistance();
            double upper=tallCells.isEmpty()?radius:Math.min(radius,radiusAt(upperWorkY));
            workRoute=new LayerWorkRoute(current.keySet(),from,radius,effectiveContinuous()&&!retryingLayer,parked,tallCells,clearance,upper,upperWorkY-baseWorkY);
            route=workRoute.route().stops();stop=0;activeLeg=refillLeg=-1;
            planRefills(GhastInventory.counts(false));estimateLater();etaTick=ticks-20;
        }
        return workRoute;
    }
    private Map<Item,Long> currentWindow=Map.of();
    private Map<Item,Long> windowDemand(){
        var have=GhastInventory.counts(false);
        if(!mapArt()){
            if(!hasSelectedBatch())return selectBatch(have,false);
            currentWindow=remainingDemand(have);
            return currentWindow;
        }
        int slots=Math.max(1,GhastMaterialWindow.receiptSlots(GhastInventory.workingSlots(plan.buildItems())));
        var demand=layerDemand(plan.map.window(MC.level,128,false,0,0,false));
        var result=new LinkedHashMap<Item,Long>();
        GhastWorkBatch.plan(demand,demand,slots,i->i.getDefaultInstance().getMaxStackSize())
            .forEach((item,n)->result.put(item,n.longValue()));
        currentWindow=result;
        return result;
    }
    private Map<Item,Long> useAt(BlockPos pos,BlockState wanted,Map<Item,Long> have){
        if(freshIntent(pos) || plan.matchesAt(pos,wanted,MC.level.getBlockState(pos)))return Map.of();
        var primary=new LinkedHashMap<Item,Long>();var auxiliary=new LinkedHashMap<Item,Long>();
        accumulate(pos,wanted,have,primary,auxiliary);
        auxiliary.forEach((item,n)->primary.merge(item,n,Math::max));
        return primary;
    }
    private Map<Item,Long> remainingDemand(Map<Item,Long> have){
        var result=new LinkedHashMap<Item,Long>();
        current.forEach((p,state)->useAt(p,state,have).forEach((item,n)->result.merge(item,n,
            item.getDefaultInstance().isDamageableItem()?Math::max:Long::sum)));
        return result;
    }
    /** Cut only between actions. All three consumers use these same physical positions. */
    private Map<Item,Long> selectBatch(Map<Item,Long> have,boolean received){
        prepareLayerHeight();
        var work=routeFor(radiusAt(baseWorkY));
        var cells=new ArrayList<BlockPos>(current.size());
        for(var leg:work.batches)for(var p:leg)if(current.containsKey(p))cells.add(p);
        var priority=new HashSet<BlockPos>();
        if(!received && !hasSelectedBatch()){
            for(var p:materialShortages)if(current.containsKey(p))priority.add(p);
            for(var p:replacements)if(current.containsKey(p) && MC.level.hasChunkAt(p) && MC.level.getBlockState(p).isAir())priority.add(p);
        }
        // Reserve shortages and mined cells on the next load, then fill it with the next ordinary
        // route prefix. Keep the physical order within both groups.
        if(!priority.isEmpty())cells.sort(Comparator.comparing(p->!priority.contains(p)));
        var uses=cells.stream().map(p->useAt(p,current.get(p),have)).toList();
        int slots=received?0:GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
        ToIntFunction<Item> mergeRoom=received?i->0:GhastInventory::mergeRoom;
        ToIntFunction<Item> size=i->i.getDefaultInstance().getMaxStackSize();
        Predicate<Item> reusable=i->i.getDefaultInstance().isDamageableItem();
        int first=0;
        var batch=LayerSupplyRoute.prefix(uses,first,have,slots,mergeRoom,size,reusable);
        // A partial delivery or a full inventory can leave the first action unfunded.
        // Keep it queued and work the first feasible consecutive run to free useful space.
        while(first<cells.size() && batch.end()==first){
            first++;
            batch=LayerSupplyRoute.prefix(uses,first,have,slots,mergeRoom,size,reusable);
        }
        if(first==cells.size() || batch.end()==first){
            var missing=uses.isEmpty()?Map.of():GhastSupply.ids(uses.get(0));
            throw new NoSupplySpace("背包无法完成路线首个位置 "+(cells.isEmpty()?"":cells.get(0).toShortString())+"，所需 "+missing+"，收货空格 "+slots);
        }
        var selected=new ConcurrentHashMap<BlockPos,BlockState>();
        for(int i=0;i<cells.size();i++){
            var p=cells.get(i);
            if(i>=first && i<batch.end())selected.put(p,current.get(p));else nextBatch.put(p,current.get(p));
        }
        if(!hasSelectedBatch() || selected.size()!=current.size()){
            printer.layer(layer);
            current=selected;showBatch(selected);
        }
        if((first>0 || !priority.isEmpty()) && selected.size()<cells.size()){
            // A hole or a reserved repair can put this set outside the ordinary prefix.
            workRoute=null;routeFor(radiusAt(baseWorkY));
        }
        currentWindow=batch.demand();
        recordLocal("direct_supply_route_planned",Map.of("layer",layer,"fromStop",stop,"blocks",current.size(),
            "nextBatch",nextBatch.size(),"pickupSlots",slots,"afterReceipt",received,"demand",GhastSupply.ids(currentWindow)));
        return currentWindow;
    }
    private void seedNativeRepairs(){
        targets.values().forEach(row->row.forEach((p,state)->{
            var actual=MC.level.getBlockState(p);
            if(GhastProjectionPlan.requiresRepair(state,actual))replacements.add(p.immutable());
            if(GhastPrinter.protocolRejected(state,actual))rememberNative(p,state);
        }));
    }
    private ItemStack requiredItem(BlockPos pos,BlockState wanted){
        var adjust=GhastBuildTools.adjustmentItem(wanted,MC.level.getBlockState(pos));
        if(adjust!=null)return new ItemStack(adjust==Items.FIRE_CHARGE && MC.player.getMainHandItem().is(Items.FLINT_AND_STEEL)?Items.FLINT_AND_STEEL:adjust);
        var work=workAt(pos);if(work!=null)return new ItemStack(work.preferred(MC.player.getMainHandItem().getItem()));
        if(GhastBuildTools.toggleOnly(wanted,MC.level.getBlockState(pos)))return ItemStack.EMPTY;
        return GhastBuildTools.ignitionRequired(wanted,MC.level.getBlockState(pos))?new ItemStack(Items.FIRE_CHARGE)
            :MaterialCache.getInstance().getRequiredBuildItemForState(wanted);
    }
    private Map<Item,Long> targetSupply(BlockPos pos,BlockState wanted){
        var result=new LinkedHashMap<>(windowDemand());
        useAt(pos,wanted,GhastInventory.counts(false)).forEach((item,n)->result.merge(item,n,Math::max));
        currentWindow=result;return result;
    }
    private void supply()throws Exception {
        checkSupplyPosition();
        if(inventory.active())throw new IllegalStateException("补货前盒子操作尚未对账，请保留现场");
        if(reconciling && supply==null)throw new IllegalStateException("缺少待核对的原单，禁止重新取货");
        try{supplyAtAnchor();}
        catch(NoSupplySpace failure){if(reconciling || supply!=null && supply.pending() || !reviewSupplyTargets(GhastInventory.counts(false)))throw failure;}
    }
    private static final class NoSupplySpace extends IllegalStateException {
        NoSupplySpace(String message){super(message);}
    }
    private boolean reviewSupplyTargets(Map<Item,Long> have){
        prune();
        for(var entry:List.copyOf(current.entrySet()))if(!freshIntent(entry.getKey()) && inspectWork(entry,have)==Work.BLOCKED)
            deferPlacement(entry.getKey(),"补料前现场复核：当前不满足放置条件");
        boolean funded=hasLayerMaterial(have);
        if(!funded && hasPlaceableTarget() && !awaitingConfirmation())return false;
        String next=awaitingConfirmation()?"confirm":funded?"arm":"choose";
        refillTarget=null;supplyWindow=Map.of();printAfterSupply=false;
        faultEvent(LOCAL_RECOVER,"supply_targets_reviewed",Map.of("layer",layer,"remaining",current.size(),"next",next));
        transition(next,"核对现场和回执后，不再重复空补货");return true;
    }
    private void supplyAtAnchor()throws Exception {
        if(supply==null){
            if(!reconciling && !mapArt()){
                prune();
                if(current.isEmpty() || awaitingConfirmation()){
                    refillTarget=null;supplyWindow=Map.of();printAfterSupply=false;
                    transition(current.isEmpty()?"choose":"confirm","补料前已完成当前层放置，先核对服务端确认");return;
                }
                if(!hasPlaceableTarget()){
                    refillTarget=null;supplyWindow=Map.of();printAfterSupply=false;
                    transition("choose","剩余位置当前不可施工，先核对放置条件而非重复补货");return;
                }
                if(hasSelectedBatch()){
                    var have=GhastInventory.counts(false);
                    supplyWindow=selectBatch(have,false);
                    if(supplyWindow.entrySet().stream().allMatch(e->have.getOrDefault(e.getKey(),0L)>=e.getValue())){
                        refillTarget=null;supplyWindow=Map.of();
                        transition("arm","现场和背包复核后本段用料已齐，继续施工");return;
                    }
                }
            }
            if(!reconciling && refillTarget!=null){
                var wanted=current.get(refillTarget);
                if(wanted==null || inspectWork(Map.entry(refillTarget,wanted),GhastInventory.counts(false))!=Work.NEEDS_MATERIAL){
                    refillTarget=null;
                    if(!hasSelectedBatch()){supplyWindow=currentWindow=Map.of();transition("arm","当前方块已完成或背包已有材料，回到原工位");return;}
                }else if(!hasSelectedBatch())supplyWindow=targetSupply(refillTarget,wanted);
            }
            if(supplyWindow.isEmpty())supplyWindow=windowDemand();
            if(supplyWindow.isEmpty()){
                if(++supplyPlanRetries<=2){
                    workRoute=null;stop=0;routeRefill=layerMaterialsChecked=false;
                    faultEvent(LOCAL_RECOVER,"supply_plan_retry",Map.of("attempt",supplyPlanRetries,"layer",layer,"remaining",current.size()));
                    transition("choose","备料计划为空，重新核对当前目标与施工路线（"+supplyPlanRetries+"/2）");return;
                }
                var have=GhastInventory.counts(false);if(reviewSupplyTargets(have))return;
                var target=current.entrySet().stream().filter(entry->inspectWork(entry,have)==Work.NEEDS_MATERIAL).findFirst();
                String example=target.map(e->" · 首个待建方块 "+net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock())+" "+e.getKey().toShortString()).orElse("");
                throw new IllegalStateException("路线备料重算 2 次仍为空，当前有 "+current.size()+" 个待核对目标"+example);
            }
            supply=GhastSupply.direct(supplyWindow,false);supply.essential(currentWindow);
        }
        supply.tick();status=(reconciling?"背顶核对原单":"背顶云仓批量补货")+" · "+supply.status();
        if(!supply.ready())return;
        if(supply.pending())throw new IllegalStateException("原单仍未结清，禁止离开补货或重新取货");

        var requestedTarget=refillTarget;int withdrawals=supply.submissions();supply=null;refillTarget=null;
        if(withdrawals>0)layerSupplyCycles++;
        supplyBatches++;
        var have=GhastInventory.counts(false);
        boolean targetMissing=requestedTarget!=null && current.containsKey(requestedTarget) && inspectWork(Map.entry(requestedTarget,current.get(requestedTarget)),have)==Work.NEEDS_MATERIAL;
        if(!reconciling && withdrawals==0 && (targetMissing || !hasLayerMaterial(have))){
            if(reviewSupplyTargets(have))return;
            if(targetMissing)throw new IllegalStateException("工位补货结束后仍缺少 "+requestedTarget.toShortString()+" 所需材料，请核对散装库存和背包余位");
            throw new IllegalStateException("核料结果与当前可施工目标不一致，已停止空补货循环；请重新核对材料与背包空位");
        }
        long missing=supplyWindow.entrySet().stream().mapToLong(e->Math.max(0,e.getValue()-have.getOrDefault(e.getKey(),0L))).sum();
        if(!reconciling && !mapArt() && hasSelectedBatch() && !current.isEmpty()){
            int before=current.size();
            selectBatch(have,true);
            if(current.size()<before){
                if(activeLeg>=0){stop=activeLeg;activeLeg=-1;}
                printAfterSupply=false;
            }
        }
        var cycle=Map.<String,Object>of("retry",supplyBatches,"elapsedMs",supplyStarted==0?0:Math.max(0,System.currentTimeMillis()-supplyStarted),
            "count",1,"withdrawals",withdrawals,"remaining",missing,"itemTypes",supplyWindow.size(),"outcome",reconciling?"original_reconciled":missing==0?"window_ready":"capacity_reached");
        recordLocal("supply_materials_ready_v1",cycle);
        supplyWindow=Map.of();
        // Recovered orders retain their delivery anchor, but not the old route or work height.
        if(reconciling){reconciling=false;printAfterSupply=false;supplyPosition=null;rescan();transition("scan","原单已结清，重新核对全局材料与施工路线");}
        else{reconciling=false;supplyCycle=cycle;if(!mapArt()){planRefills(have);etaTick=ticks-20;}transition("arm","本批散装用料已核对，回到驾驶位施工");}
    }
    private void accumulate(BlockPos p,BlockState state,Map<Item,Long> loose,Map<Item,Long> result,Map<Item,Long> auxiliary){
        if(GhastPlacement.secondary(state))return;
        var actual=MC.level.getBlockState(p);
        var costs=GhastWorkMaterials.remaining(MaterialCache.getInstance().getItems(state),actual.isAir()?List.of():MaterialCache.getInstance().getItems(actual));
        GhastBuildTools.consumables(state,actual,(item,n)->{
            if(item!=Items.FIRE_CHARGE || !toolHeld(Items.FLINT_AND_STEEL))costs.merge(item,n,Math::max);
        });
        costs.forEach((item,n)->result.merge(item,n,Long::sum));
        if(GhastBuildTools.adjustmentItem(state,actual)!=null)return;
        var work=workAt(p);
        if(work!=null && !work.items().isEmpty()){
            var item=work.items().stream().filter(i->loose.getOrDefault(i,0L)>0 || i.getDefaultInstance().isDamageableItem() && toolHeld(i))
                .findFirst().orElse(work.items().getFirst());
            if(item.getDefaultInstance().isDamageableItem() && toolHeld(item))return;
            auxiliary.merge(item,1L,item.getDefaultInstance().isDamageableItem()?Math::max:Long::sum);
        }
    }
    private Map<Item,Long> layerDemand(Map<BlockPos,BlockState> blocks){
        var result=new LinkedHashMap<Item,Long>();var aux=new LinkedHashMap<Item,Long>();
        var loose=GhastInventory.counts(false);
        blocks.forEach((p,state)->accumulate(p,state,loose,result,aux));
        aux.forEach((item,n)->result.merge(item,n,Math::max));return result;
    }
    /** Project depletion in execution order, then look for an existing stop just before that disk. */
    private void planRefills(Map<Item,Long> have){
        plannedShortage=null;refillLeg=-1;refillStops=List.of();
        if(workRoute==null||workRoute.batches.isEmpty())return;
        int first=Math.max(0,stop-1),slots=Math.max(1,GhastMaterialWindow.receiptSlots(GhastInventory.workingSlots(plan.buildItems())));
        var cells=new ArrayList<BlockPos>();var uses=new ArrayList<Map<Item,Long>>();var palette=new HashSet<>(plan.buildItems());
        for(int i=first;i<workRoute.batches.size();i++)for(var p:workRoute.batches.get(i)){
            var state=current.getOrDefault(p,nextBatch.get(p));
            if(state==null)continue;
            var use=useAt(p,state,have);
            if(!use.isEmpty()){cells.add(p);uses.add(use);palette.addAll(use.keySet());}
        }
        var carried=new HashMap<>(have);carried.keySet().retainAll(palette);
        var handoffs=LayerSupplyRoute.stops(uses,carried,slots,i->i.getDefaultInstance().getMaxStackSize(),i->i.getDefaultInstance().isDamageableItem());
        var stops=new ArrayList<Map<String,Object>>();
        var points=workRoute.route().stops();
        for(int index:handoffs){
            var p=cells.get(index);int leg=workRoute.owner(p);
            int anchor=refillAnchor(leg,first,p);
            var from=leg==0?workRoute.start:points.get(leg-1);var end=points.get(leg);
            var window=LayerSweep.window(from,end,LayerWorkRoute.point(p),workRoute.radiusAt(leg));
            var pos=anchor>=0?points.get(anchor):window==null?end:LayerSweep.at(from,end,window.enter());
            stops.add(Map.of("leg",leg,"position",List.of(pos.x(),pos.z()),"target",p.toShortString(),"atTurnOrStand",anchor>=0));
            if(plannedShortage==null){plannedShortage=p;refillLeg=anchor;}
        }
        refillStops=List.copyOf(stops);
    }
    private int refillAnchor(int leg,int first,BlockPos target){
        var points=workRoute.route().stops();
        if(leg<=first||leg>=points.size())return -1;
        var a=leg<2?workRoute.start:points.get(leg-2);var b=points.get(leg-1);
        boolean natural=LayerSweep.turn(a,b,points.get(leg))>1 || workRoute.batches.get(leg-1).stream()
            .anyMatch(q->current.containsKey(q)&&stationaryPlacement(q,current.get(q)));
        return natural && b.distance(LayerWorkRoute.point(target))<=workRoute.radiusAt(leg)+3 ? leg-1 : -1;
    }
    private boolean refillAtStop(Map<Item,Long> loose){
        if(hasSelectedBatch()||activeLeg!=refillLeg||refillLeg<0||plannedShortage==null||liveTarget!=null)return false;
        refillLeg=-1;
        if(!current.containsKey(plannedShortage))return false;
        windowDemand();
        if(currentWindow.entrySet().stream().noneMatch(e->e.getValue()>loose.getOrDefault(e.getKey(),0L)
                && (GhastInventory.emptySlots()>0 || GhastInventory.mergeRoom(e.getKey())>0)))return false;
        settle("supply","在已规划的转弯或原生放置工位补货");return true;
    }
    private boolean dueRefill(Vec3 eye,double reach,Map<Item,Long> loose){
        checkBatchStock(loose);
        var candidates=new LinkedHashSet<BlockPos>();
        if(workRoute==null)candidates.addAll(replacements);
        else{
            for(var p:workRoute.near(eye.x,eye.z,reach))
                if(replacements.contains(p) || activeLeg>=0 && workRoute.owner(p)==activeLeg)candidates.add(p);
            for(var p:missed)if(replacements.contains(p))candidates.add(p);
        }
        if(plannedShortage!=null)candidates.add(plannedShortage);
        if(liveTarget!=null)candidates.add(liveTarget);
        for(var p:candidates){
            var state=current.get(p);
            if(state==null || freshIntent(p) || eye.distanceToSqr(Vec3.atCenterOf(p))>=reach*reach ||
                    inspectWork(Map.entry(p,state),loose)!=Work.NEEDS_MATERIAL)continue;
            boolean due=workRoute==null || workRoute.owner(p)<stop || p.equals(liveTarget) || p.equals(retryTarget);
            if(hasSelectedBatch() && (due || replacements.contains(p))){
                deferMissingStock(p);
                if(current.isEmpty()){printer.pause();flight.coast();transition("choose","缺料位置已并入下一批，核对同层路线");return true;}
                continue;
            }
            if(!due)continue;
            if(!GhastPlacement.rangeOnly(continuous,nativePlacement(p,state),MC.level.getBlockState(p))
                    && !canClickFrom(p,state,eye))continue;
            refillTarget=p;
            recordLocal("in_range_refill",Map.of("position",p.toShortString(),"layer",layer,"replacement",replacements.contains(p)));
            if(phase().equals("cruise"))settle("supply","轮到当前方块，背包缺料，原位补货");
            else back("supply",true);
            return true;
        }
        return false;
    }
    private boolean canClickFrom(BlockPos p,BlockState wanted,Vec3 eye){
        var actual=MC.level.getBlockState(p);double reach=MC.player.blockInteractionRange()-.15;
        if(!actual.canBeReplaced())return GhastPlacement.visibleHit(MC.level,MC.player,eye,p,null,reach)!=null;
        var side=GhastPlacement.supportAt(MC.level,p,wanted);
        if(side==null)return realFace(p,eye)!=null;
        return GhastPlacement.visibleHit(MC.level,MC.player,eye,p.relative(side),side.getOpposite(),reach)!=null
            || GhastPlacement.lanternSideHit(MC.player,eye,p,wanted,reach)!=null;
    }
    private void prune() {
        var completed=new ArrayList<BlockPos>();
        for(var ack:echoed.entrySet()){
            var p=ack.getKey();var wanted=current.get(p);
            if(wanted!=null && MC.level.hasChunkAt(p) && plan.matchesAt(p,wanted,ack.getValue()) && plan.matchesAt(p,wanted,MC.level.getBlockState(p)))completed.add(p);
        }
        var placedItems=new LinkedHashMap<String,Long>();
        for(var p:completed)if(placeAttempts.containsKey(p))placedItems.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(targetAt(p).getBlock()).toString(),1L,Long::sum);
        long placed=placedItems.values().stream().mapToLong(Long::longValue).sum();
        for(var p:completed){replacements.remove(p);materialShortages.remove(p);intentTick.remove(p);missed.remove(p);localTried.remove(p);targets.get(p.getY()).remove(p);current.remove(p);deferred.resolved(p);echoed.remove(p);placeAttempts.remove(p);nativePlacement.remove(p);workMaterials.remove(p);deferredPlacement.remove(p);adjustmentBefore.remove(p);lastNativeFailure.remove(p);}
        var rows=targets.headMap(layer,true).entrySet().iterator();
        while(rows.hasNext()) {
            var row=rows.next();
            if(row.getValue().isEmpty()) {
                recordLocal("layer_completed",Map.of("layer",row.getKey(),"confirmed",confirmed+completed.size()));
                rows.remove();
            }
        }
        if(!completed.isEmpty()) {
            if(hasSelectedBatch()){
                var chunks=new HashSet<Long>();
                for(var p:completed)if(chunks.add(GhastProjectionPlan.chunkKey(p.getX()>>4,p.getZ()>>4)))printer.refreshProjection(p);
            }
            supplyPlanRetries=0;
            confirmProgress(completed.size());lastProgress=ticks;routeRound=confirmationWaits=0;
            recordLocal("blocks_confirmed",Map.of("layer",layer,"positions",completed.stream().map(BlockPos::toShortString).toList(),"remaining",current.size(),"total",confirmed,"placed",placed,"items",placedItems));
        }
    }
    private void confirmProgress(int count){confirmed+=count;flightRecoveryWaits=continuousFailures=0;if(stationaryFallback)fallbackProgress=true;}
    private void choose() {
        if(mapArt()){transition("arm","准备地图画条带工位");return;}
        if(continuous)flight.coast();prune();
        if(!mapArt())for(var e:List.copyOf(current.entrySet())){
            var p=e.getKey();if(!MC.level.hasChunkAt(p))continue;
            var actual=MC.level.getBlockState(p);
            if(plan.matchesAt(p,e.getValue(),actual))continue;
            if(plan.generatedOnly(e.getValue())){
                deferUnchanged(p,"等待主方块或现场条件生成该位置");continue;
            }
            if(GhastBlockInteraction.difference(e.getValue(),actual)==GhastBlockInteraction.Kind.CONTEXT)
                deferUnchanged(p,"需方块实体数据、邻接条件或人工设置 · "+GhastBlockInteraction.outstanding(e.getValue(),actual));
        }
        if(hasSelectedBatch() && layerMaterialsChecked){
            var have=GhastInventory.counts(false);
            checkBatchStock(have);
            for(var e:List.copyOf(current.entrySet()))if(!freshIntent(e.getKey()) && inspectWork(e,have)==Work.NEEDS_MATERIAL)deferMissingStock(e.getKey());
            routeRefill=false;
            if(!current.isEmpty())shortageReviewSince=-1;
            else if(!batchShortages.isEmpty()){
                if(shortageReviewSince<0)shortageReviewSince=ticks;
                if(ticks-shortageReviewSince<12){status="换批前核对本批剩余材料";return;}
            }
            if(!missingSince.isEmpty() && !hasLayerMaterial(have)){status="核对本批背包与切换中的快捷栏";return;}
        }
        for(var e:deferred.entries())if(deferred.excluded(e.pos()) && MC.level.hasChunkAt(e.pos())){
            var row=targets.get(e.pos().getY());
            if(!pendingEvidence.contains(e.pos()) && row!=null && row.containsKey(e.pos())
                && (!deferred.failed(e.pos()) || echoed.containsKey(e.pos()) && plan.matchesAt(e.pos(),row.get(e.pos()),echoed.get(e.pos())))
                && plan.matchesAt(e.pos(),row.get(e.pos()),MC.level.getBlockState(e.pos()))){row.remove(e.pos());current.remove(e.pos());nextBatch.remove(e.pos());deferred.resolved(e.pos());}
        }
        revisitBlockedDepartures();
        if(current.isEmpty() && hasSelectedBatch() && pauseAtBatchEnd())return;
        if(current.isEmpty() && !nextBatch.isEmpty()){
            int leg=Math.max(0,stop-1);
            boolean follow=workRoute!=null && !retryingLayer && !finishingLayer
                && nextBatch.keySet().stream().allMatch(p->workRoute.owner(p)>=leg);
            current=new LinkedHashMap<>(nextBatch);nextBatch.clear();
            boolean restored=newBatch();resetBatchRoute(follow && !restored);finishingLayer=false;printAfterSupply=false;
            // External placements in the queued portion can already have a server echo.
            prune();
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
                retryingLayer=true;current=new LinkedHashMap<>();newBatch();resetWorkRoute();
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
            if(!MC.level.hasChunkAt(e.getKey()))continue;
            if(retryingLayer && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))
                    && !placeable(e.getKey(),e.getValue()))deferPlacement(e.getKey(),"上层完成后仍不满足支撑或放置条件");
        }
        if(current.isEmpty()){transition("choose","本批无法放置位置已记录，继续向上");return;}
        if(awaitingConfirmation()){printer.pause();flight.coast();transition("confirm","本层已放置，等待服务端确认");return;}
        if(!hasPlaceableTarget()){
            if(current.keySet().stream().anyMatch(p->!MC.level.hasChunkAt(p))){
                waitForChunk("work","等待当前工位区块加载");return;
            }
            for(var e:List.copyOf(current.entrySet()))if(!plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                deferPlacement(e.getKey(),plan.obstructed(e.getKey())?"外部方块遮挡草方块，请清理上方遮挡后修补":"本层施工后仍不满足支撑或放置条件");
            transition("choose","本层仅剩暂不可放置位置，已记录后继续");return;
        }
        var loose=GhastInventory.counts(false);
        if(!layerMaterialsChecked){
            var window=windowDemand();layerMaterialsChecked=true;
            if(currentWindow.entrySet().stream().anyMatch(e->loose.getOrDefault(e.getKey(),0L)<e.getValue())){
                routeRefill=false;supply=null;back("supply");supplyWindow=window;return;
            }
        }
        if(routeRefill || !hasLayerMaterial(loose)) {
            var window=supplyWindow;routeRefill=false;supply=null;back("supply",refillTarget!=null);supplyWindow=window;return;
        }
        transition("arm",retryingLayer?"保持当前高度，准备补试缓存位置":"准备前往施工工位");
    }
    private void confirm(){
        printer.pause();flight.coast();prune();
        if((retryingLayer||finishingLayer)&&retryTarget!=null&&!current.containsKey(retryTarget)){
            retryTarget=null;transition("choose","当前目标已获确认，继续处理本层剩余");return;
        }
        if(current.isEmpty())transition("choose","本层服务端确认完成");
        else if(age>=12 && !awaitingConfirmation() && (retryTarget==null || !current.containsKey(retryTarget)
                || !plan.matchesAt(retryTarget,current.get(retryTarget),MC.level.getBlockState(retryTarget)))){
            transition("choose","回执等待窗口已过，重新规划仍然缺失的方块");
        }
        else if(age>80){
            faultEvent(LOCAL_RECOVER,"continuous_confirmation_timeout",Map.of("layer",layer,"remaining",current.size(),"attempt",++confirmationWaits));
            if(confirmationWaits>=3){
                for(var p:List.copyOf(current.keySet()))if(plan.matchesAt(p,current.get(p),MC.level.getBlockState(p))){
                    pendingEvidence.add(p);deferPlacement(p,"等待服务端方块或区块确认");
                }
            }
            transition("choose","确认超时，重新核对未确认部分");
        }
    }
    private enum Work { UNLOADED, AWAITING_ECHO, BLOCKED, NEEDS_MATERIAL, READY }
    private Work inspectWork(Map.Entry<BlockPos,BlockState> e,Map<Item,Long> inventory){
        var pos=e.getKey();var state=e.getValue();
        if(!MC.level.hasChunkAt(pos))return Work.UNLOADED;
        if(plan.matchesAt(pos,state,MC.level.getBlockState(pos)))return Work.AWAITING_ECHO;
        if(!placeable(pos,state))return Work.BLOCKED;
        if(inventory!=null&&!hasWorkMaterial(e,inventory))return Work.NEEDS_MATERIAL;
        return Work.READY;
    }
    private boolean hasLayerMaterial(Map<Item,Long> loose){
        var cached=stockedTarget==null?null:current.get(stockedTarget);
        if(cached!=null && inspectWork(Map.entry(stockedTarget,cached),loose)==Work.READY)return true;
        for(var entry:current.entrySet())if(inspectWork(entry,loose)==Work.READY){stockedTarget=entry.getKey();return true;}
        stockedTarget=null;return false;
    }
    private boolean hasPlaceableTarget(){
        return current.entrySet().stream().anyMatch(e->inspectWork(e,null)==Work.READY);
    }
    private boolean awaitingConfirmation(){
        return !current.isEmpty() && current.entrySet().stream().allMatch(e->freshIntent(e.getKey()) || inspectWork(e,null)==Work.AWAITING_ECHO);
    }
    private boolean hasWorkMaterial(Map.Entry<BlockPos,BlockState> target,Map<Item,Long> loose){
        var adjust=GhastBuildTools.adjustmentItem(target.getValue(),MC.level.getBlockState(target.getKey()));
        if(adjust==Items.AIR)return true;
        if(adjust!=null){
            if(adjust==Items.FIRE_CHARGE && toolHeld(Items.FLINT_AND_STEEL))return true;
            return loose.getOrDefault(adjust,0L)>0;
        }
        var work=workAt(target.getKey());
        if(replacements.contains(target.getKey()) && GhastProjectionPlan.requiresRepair(target.getValue(),MC.level.getBlockState(target.getKey()))
                && (work==null || work.items().stream().noneMatch(i->i.getDefaultInstance().isDamageableItem())))return true;
        if(work!=null)return work.ready(loose,this::toolHeld);
        if(GhastBuildTools.toggleOnly(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        if(GhastProjectionPlan.requiresRepair(target.getValue(),MC.level.getBlockState(target.getKey())))return true;
        var item=requiredItem(target.getKey(),target.getValue());
        if(!item.isEmpty())return loose.getOrDefault(item.getItem(),0L)>0;
        return MaterialCache.getInstance().getItems(target.getValue()).stream().anyMatch(part->!part.isEmpty() && loose.getOrDefault(part.getItem(),0L)>0);
    }
    private void strip(){
        var gear=GhastEquipment.read(MC.player);var ghast=mount();var map=plan.map;
        if(!gear.driver()||!mountId.equals(gear.mount())){
            stripPrinting=false;printer.pause();flight.coast();
            if(onBack()){transition("arm","回到地图画驾驶位");return;}
            throw new IllegalStateException("地图画施工时失去绑定乐魂驾驶位");
        }
        double reach=MC.player.blockInteractionRange()-.3;
        var eyeOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(current.isEmpty()){
            stripPrinting=false;map.advance();
            if(map.finished()){complete();return;}
            var segment=map.window(MC.level,64,true,reach,eyeOffset.y,true);
            if(segment.isEmpty()){printer.pause();flight.coast();map.advance();return;}
            current=new LinkedHashMap<>(segment);plan.window(segment);stripTry=0;stripSince=ticks;
            layer=current.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();printer.layer(layer);
            stripStand=null;echoed.clear();placeAttempts.clear();deferredPlacement.clear();adjustmentBefore.clear();lastNativeFailure.clear();nativePlacement.clear();workMaterials.clear();
        }
        if(ticks%4==0){
            int count=0;var matched=new TreeMap<Integer,List<Integer>>();var placed=new LinkedHashMap<String,Long>();
            var it=current.entrySet().iterator();while(it.hasNext()){
                var e=it.next();var p=e.getKey();
                if(echoed.containsKey(p)&&plan.matchesAt(p,e.getValue(),echoed.get(p))&&MC.level.hasChunkAt(p)&&plan.matchesAt(p,e.getValue(),MC.level.getBlockState(p))){
                    map.echo(p,echoed.remove(p));stripSince=ticks;count++;
                    matched.computeIfAbsent(p.getY(),k->new ArrayList<>()).add(map.bit(p));
                    if(placeAttempts.containsKey(p))placed.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock()).toString(),1L,Long::sum);
                    it.remove();
                }
            }
            if(!matched.isEmpty())recordLocal("blocks_confirmed",Map.of("layer",layer,"mapPositions",matched,"count",count,"remaining",current.size(),"total",map.progress.confirmed(),"placed",placed.values().stream().mapToLong(Long::longValue).sum(),"items",placed));
            if(current.isEmpty()){stripPrinting=false;printer.pause();flight.coast();map.advance();pauseAtBatchEnd();return;}
        }
        var first=current.keySet().iterator().next();
        if(stripStand==null){
            var center=MapArtWork.center(current.keySet());
            // A local lateral or lower stand can expose the underside of the glass on a descending edge.
            double below=-eyeOffset.y-1.55;
            double[][] offsets={{0,0,0},{1.8,0,0},{-1.8,0,0},{0,0,1.8},{0,0,-1.8},{2.1,below,0},{-2.1,below,0},{0,below,2.1},{0,below,-2.1}};
            while(stripTry<offsets.length){
                var off=offsets[stripTry];var dest=center.add(off[0],off[1],off[2]);
                if(!MC.level.hasChunkAt(first) || !MC.level.hasChunkAt(BlockPos.containing(dest))){stripStand=dest;break;}
                if(flight.clearPath(ghast,dest,dest) && (stripTry==0 || current.keySet().stream().anyMatch(p->Vec3.atCenterOf(p).distanceTo(dest.add(eyeOffset))<reach))){stripStand=dest;break;}
                stripTry++;
            }
            if(stripStand==null){
                flight.coast();printer.pause();stripPrinting=false;
                if(!flight.pathLoaded()){status="等待地图画工位区块加载";return;}
                if(current.keySet().stream().allMatch(this::noNeighbor) && (!continuous || !provenAir)){
                    throw new IllegalStateException("地图画本段缺少可借用的支撑面，请在 "+first.toShortString()+" 相邻处提供起笔支撑后继续");
                }
                for(var p:List.copyOf(current.keySet()))deferPlacement(p,"本段候选工位均受阻");map.advance();return;
            }
            if(continuous)flight.continueTo(stripStand);else flight.target(stripStand);stripSince=ticks;
        }
        var loose=GhastInventory.counts(false);
        if(current.entrySet().stream().anyMatch(e->!plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey()))&&!hasWorkMaterial(e,loose))){
            if(GhastInventory.emptySlots()>0 || !hasLayerMaterial(loose)){
                stripPrinting=false;printer.pause();flight.coast();
                var window=windowDemand();if(!window.isEmpty()){stripStand=null;back("supply",false);supplyWindow=window;return;}
            }
        }
        if(!MC.level.hasChunkAt(first)){
            stripPrinting=false;printer.pause();status="接近待勘测条带 · "+map.location();
            flight.move(ghast);return;
        }
        boolean inRange=MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(first))<reach*reach;
        stripPrinting=inRange && (continuous||ghast.position().distanceTo(stripStand)<.3);
        if(stripPrinting)printer.print();else printer.pause();
        status=map.location()+" · 当前段剩 "+current.size()+" 格";
        boolean at=flight.glide(ghast,inRange?.22:.34,true);
        if(!at){stripSince=ticks;return;}
        if(ticks-stripSince<65)return;
        // Predicted matches stay pending; they never turn into evidence on a change of stand.
        if(awaitingConfirmation()){
            stripPrinting=false;printer.pause();status="等待地图画服务端回包 · "+map.location();
            if(ticks-stripSince>240)for(var p:List.copyOf(current.keySet()))deferPlacement(p,"等待服务端区块或单格确认");
            return;
        }
        if(airProbe!=null && current.containsKey(airProbe)){airProbe=null;airProbeRejected=true;}
        if((!continuous||airProbeRejected) && current.keySet().stream().allMatch(this::noNeighbor)){
            throw new IllegalStateException("地图画本段没有可借用的支撑面，请在 "+first.toShortString()+" 相邻处提供起笔支撑后继续");
        }
        stripTry++;stripStand=null;stripPrinting=false;printer.pause();
    }
    private boolean noNeighbor(BlockPos p){
        for(var side:Direction.values())if(!MC.level.hasChunkAt(p.relative(side))||!MC.level.getBlockState(p.relative(side)).canBeReplaced())return false;
        return true;
    }
    private boolean needsMapFace(BlockPos p,BlockState wanted){
        if(!continuous||airProbeRejected||nativePlacement(p,wanted))return true;
        return !provenAir && (!noNeighbor(p) || airProbe!=null&&!airProbe.equals(p));
    }
    public static Direction mapSupport(BlockPos p){
        var run=instance;
        if(!running||run==null||!run.mapArt()||!run.needsMapFace(p,run.current.getOrDefault(p,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState())))return null;
        return run.realFace(p);
    }
    private Direction realFace(BlockPos p){
        return realFace(p,MC.player.getEyePosition());
    }
    private Direction realFace(BlockPos p,Vec3 eye){
        double reach=MC.player.blockInteractionRange()-.15;
        for(var side:Direction.values()){
            var support=p.relative(side);if(!MC.level.hasChunkAt(support)||MC.level.getBlockState(support).canBeReplaced())continue;
            var hit=Vec3.atCenterOf(p).add(side.getStepX()*.501,side.getStepY()*.501,side.getStepZ()*.501);
            if(eye.distanceTo(hit)>reach)continue;
            var ray=MC.level.clip(new net.minecraft.world.level.ClipContext(eye,hit,net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,MC.player));
            if(ray.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&ray.getBlockPos().equals(support)&&ray.getDirection()==side.getOpposite())return side;
        }
        return null;
    }
    private void beginRoute() {
        repairTarget=null;repairSearch=null;enteringLayer=false;liftingDeparture=false;
        printer.layer(layer);
        var ghast=mount();
        if(retryingLayer||finishingLayer){
            if(retryingLayer){workY=deferred.retryHeight();workHeightKnown=true;}
            route=List.of();stop=0;nextStop();return;
        }
        prepareLayerHeight();workY=baseWorkY;workHeightKnown=true;resumeHeight=Double.NaN;
        double radius=radiusAt(workY);
        var loose=GhastInventory.counts(false);
        if(!hasLayerMaterial(loose)){transition("choose","本批可用材料已用完，重新核对补料");return;}
        if(workRoute!=null && stop>=route.size()){workRoute=null;stop=0;}
        var work=routeFor(radius);
        var planned=nextBatch.isEmpty()?work.route():work.prefixRoute(current.keySet());
        route=planned.stops();routeRound++;planRefills(loose);estimateLater();etaTick=ticks-20;
        lastProgress=ticks;localVisibleSince=0;resumeCruise=false;cruiseGoal=null;
        var heightTarget=GhastFlight.heightTarget(ghast.position(),workY);
        if(routeRound>3) {
            if(heightTarget==null){finishingLayer=true;route=List.of();stop=0;nextStop();return;}
            if(heightCalibrationTried || !flight.clearEntry(ghast,heightTarget))
                throw new IllegalStateException("尚未到达本层工作高度，垂直校准未能安全完成，保留本层，不能跳层");
            heightCalibrationTried=true;
            faultEvent(LOCAL_RECOVER,"layer_height_calibration",Map.of("layer",layer,"fromY",ghast.getY(),"workY",workY));
        }
        recordLocal("route_planned",Map.of("layer",layer,"remaining",current.size(),"stops",route,"distance",planned.distance(),"radius",radius,"mountY",workY,
            "secondsWithoutCraft",remainingSeconds(),"plannedRefills",refillStops));
        if(heightTarget!=null){
            enteringLayer=true;printer.pause();flight.target(heightTarget);
            recordLocal("layer_entry_started",Map.of("layer",layer,"fromY",ghast.getY(),"workY",workY));
            transition("fly","先到达 Y"+layer+" 的工作高度，再沿本层铺放");return;
        }
        nextStop();
    }
    private LayerRoute.Point eyePoint(){
        var eye=MC.player.getEyePosition();return new LayerRoute.Point(eye.x,eye.z);
    }
    private boolean freshIntent(BlockPos p){
        var tick=intentTick.get(p);return tick!=null && ticks-tick<12;
    }
    private void finishPass(){
        if(activeLeg<0||workRoute==null)return;
        for(var p:workRoute.batches.get(activeLeg))if(current.containsKey(p))missed.add(p);
        activeLeg=-1;
    }
    private void finishLiveRepair(){
        localTried.add(liveTarget);missed.remove(liveTarget);
        liveTarget=repairTarget=retryTarget=null;repairSearch=null;
        if(repeatLeg && stop>0)stop--;
        repeatLeg=false;activeLeg=-1;resumeCruise=false;cruiseGoal=null;
    }
    private boolean continueLocalRepair(){
        var eye=MC.player.getEyePosition();double reach=MC.player.blockInteractionRange()-.35;
        var have=GhastInventory.counts(false);
        var neighbor=nearby(eye,null,reach).filter(e->missed.contains(e.getKey()) && !localTried.contains(e.getKey())
            && !freshIntent(e.getKey()) && inspectWork(e,have)==Work.READY
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
            && placementClears(e.getKey(),e.getValue(),mount().position())
            && (GhastPlacement.rangeOnly(continuous,nativePlacement(e.getKey(),e.getValue()),MC.level.getBlockState(e.getKey()))||canClickFrom(e.getKey(),e.getValue(),eye)))
            .min(Comparator.comparingDouble(e->eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))));
        if(neighbor.isEmpty())return false;
        liveTarget=retryTarget=neighbor.get().getKey();priorityTarget=null;lastProgress=ticks;return true;
    }
    private boolean planMissed(boolean duringLeg){
        if(retryingLayer||finishingLayer||liveTarget!=null||workRoute==null||missed.isEmpty())return false;
        var from=eyePoint();var offset=driverOffset();
        var next=duringLeg && flight.goal()!=null
            ?new LayerRoute.Point(flight.goal().x+offset.x,flight.goal().z+offset.z)
            :stop<route.size()?route.get(stop):null;
        double radius=radiusAt(mount().getY());
        if(radius<=0)return false;
        var candidates=new ArrayList<BlockPos>();
        var have=GhastInventory.counts(false);
        for(var p:missed){
            var wanted=current.get(p);
            if(wanted==null || localTried.contains(p) || freshIntent(p) || inspectWork(Map.entry(p,wanted),have)!=Work.READY)continue;
            // A newly mined block with a future pass keeps its original turn.
            if(workRoute.owner(p)>=stop)continue;
            var center=LayerWorkRoute.point(p);
            if(next!=null){
                var window=LayerSweep.window(from,next,center,radius);
                if(window!=null && (from.distance(center)>radius || duringLeg && !stationaryPlacement(p,wanted)
                        && window.leave()*from.distance(next)>mount().getDeltaMovement().horizontalDistance()*10+.5))continue;
            }
            candidates.add(p);
        }
        if(candidates.isEmpty())return false;
        // Only the closest candidates can improve a local diversion; include reachable ones first.
        candidates.sort(Comparator.comparingDouble(p->from.distance(LayerWorkRoute.point(p))));
        var nearest=candidates.subList(0,Math.min(24,candidates.size()));
        BlockPos best=nearest.getFirst();double cost=0,bestScore=Double.POSITIVE_INFINITY;
        for(var p:nearest){
            var stand=LayerSweep.detour(from,next,LayerWorkRoute.point(p),radius);
            double distance=Math.max(0,from.distance(stand)+(next==null?0:stand.distance(next)-from.distance(next)));
            long covered=nearest.stream().filter(q->stand.distance(LayerWorkRoute.point(q))<=radius+1e-6).count();
            double score=(distance+.25)/Math.max(1,covered);
            if(score<bestScore){bestScore=score;cost=distance;best=p;}
        }
        liveTarget=repairTarget=best;retryTarget=null;repairSearch=null;repeatLeg=duringLeg;
        workY=mount().getY();resumeCruise=false;cruiseGoal=null;printer.pause();flight.coast();
        recordLocal("live_repair_planned",Map.of("position",best.toShortString(),"stop",stop,"extraDistance",Math.max(0,cost)));
        var eye=MC.player.getEyePosition();var ghast=mount();var wanted=current.get(best);
        var stopEye=eye.add(ghast.getDeltaMovement().scale(10));double reach=MC.player.blockInteractionRange()-.4;
        if(phase().equals("cruise") && eye.distanceTo(Vec3.atCenterOf(best))<reach && stopEye.distanceTo(Vec3.atCenterOf(best))<reach
                && GhastPlacement.rangeOnly(continuous,nativePlacement(best,wanted),MC.level.getBlockState(best))
                && placementClears(best,wanted,ghast.position())){
            repairTarget=null;retryTarget=best;lastProgress=ticks;
            transition("print","滑停时补齐交互范围内的普通方块");printer.print();
        }else transition("fly","沿可交互边缘补放周围缺口，再接回本层路线");
        return true;
    }

    private void nextStop(){nextStop(null);}
    private void nextStop(Vec3 turnPoint) {
        if(!effectiveContinuous())printer.pause();prune();
        revisitBlockedDepartures();
        if(liveTarget!=null){
            if(retryTarget!=null && current.containsKey(liveTarget) && !phase().equals("print")){
                var wanted=current.get(liveTarget);
                if(inspectWork(Map.entry(liveTarget,wanted),null)==Work.READY){
                    lastProgress=ticks;transition("print","在补放交互范围内处理当前方块");printer.print();return;
                }
            }
            finishLiveRepair();
        }else finishPass();
        if(current.isEmpty()){printer.pause();flight.coast();transition("choose","本层核对完成");return;}
        if(awaitingConfirmation()){printer.pause();flight.coast();transition("confirm","本批已放置，等待服务端确认");return;}
        if(effectiveContinuous() && planMissed(false))return;
        if(retryingLayer||finishingLayer){
            if(retryTarget!=null && current.containsKey(retryTarget)){
                var wanted=current.get(retryTarget);
                if(System.currentTimeMillis()-lastPlace<300){printer.pause();flight.coast();status="等待当前目标放置回执";return;}
                if(plan.matchesAt(retryTarget,wanted,MC.level.getBlockState(retryTarget))){
                    printer.pause();flight.coast();transition("confirm","当前目标已放置，等待服务端确认");return;
                }
                if(!hasWorkMaterial(Map.entry(retryTarget,wanted),GhastInventory.counts(false))){
                    if(hasSelectedBatch()){
                        deferMissingStock(retryTarget);retryTarget=null;printer.pause();flight.coast();
                        transition("choose","待补位置并入下一批，继续核对当前工位");return;
                    }
                    if(!hasLayerMaterial(GhastInventory.counts(false)) || !replacements.contains(retryTarget) || MC.player.getEyePosition().distanceTo(Vec3.atCenterOf(retryTarget))<MC.player.blockInteractionRange()-.25){
                        refillTarget=retryTarget;retryTarget=null;routeRefill=true;printer.pause();flight.coast();transition("choose","当前目标需要补料，保留后核对材料");return;
                    }
                    repairTarget=retryTarget;retryTarget=null;repairSearch=null;transition("fly","重新进入待补方块的交互范围");return;
                }
                if(!retryPrinted && MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(retryTarget))<Math.pow(MC.player.blockInteractionRange()-.25,2)){
                    retryPrinted=true;lastProgress=ticks;transition("print","缓存工位已可交互，进行本轮补放确认");printer.print();return;
                }
                deferPlacement(retryTarget,retryingLayer?"上一层补放路线完成后仍未确认":"同层换位施工后仍未获确认，延后一层补试");
            }
            retryTarget=null;
            var loose=GhastInventory.counts(false);
            if(!hasLayerMaterial(loose)){
                printer.pause();flight.coast();transition("choose","缓存补放可用材料已用完，先核对补料");return;
            }
            var origin=mount().position();
            var next=current.entrySet().stream().filter(e->!sameBlockedStart(e.getKey(),origin)&&placeable(e.getKey(),e.getValue())
                    && hasWorkMaterial(e,loose)
                    && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())))
                .min(Comparator.comparingDouble(e->Vec3.atCenterOf(e.getKey()).distanceToSqr(origin)));
            if(next.isEmpty()){
                for(var pos:List.copyOf(blockedStarts.keySet())){
                    var wanted=current.get(pos);
                    if(wanted!=null&&sameBlockedStart(pos,origin)&&MC.level.hasChunkAt(pos)&&!plan.matchesAt(pos,wanted,MC.level.getBlockState(pos))){
                        deferred.unverified(pos,wanted.toString(),"本轮未到达其他可复查的起点，目标可达性待核实");
                        current.remove(pos);blockedStarts.remove(pos);
                    }
                }
                transition("choose","本轮缓存补放已结束");return;
            }
            repairTarget=next.get().getKey();repairSearch=null;printer.pause();flight.coast();
            transition("fly",retryingLayer?"检查上层完成后的缓存补放位置":"检查本层剩余位置，继续正常铺放");return;
        }
        var loose=GhastInventory.counts(false);
        if(!hasLayerMaterial(loose)){
            printer.pause();flight.coast();transition("choose","本批可用材料已用完，核对同层补料后继续");return;
        }
        int nextLeg=stop;
        while(stop<route.size()) {
            int leg=stop++;var point=route.get(leg);
            boolean sweep=workRoute!=null&&workRoute.sweeping;
            if(!sweep && current.entrySet().stream().noneMatch(e->placeable(e.getKey(),e.getValue())
                && hasWorkMaterial(e,loose)
                && LayerWorkRoute.point(e.getKey()).distance(point)<=MC.player.blockInteractionRange()-1))continue;
            var ghast=mount();var offset=driverOffset();
            double level=legHeight(leg);
            if(sweep && Math.abs(ghast.getY()-level)>.2){
                var vertical=new Vec3(ghast.getX(),level,ghast.getZ());
                if(flight.clearPath(ghast,ghast.position(),vertical)){
                    workY=level;stop--;enteringLayer=true;printer.pause();flight.target(vertical);
                    transition("fly","调整本段工作高度，按新的交互半径铺放");return;
                }
                level=ghast.getY();
            }
            workY=level;
            Vec3 dest=new Vec3(point.x()-offset.x,workY,point.z()-offset.z);
            clearanceRaises=0;
            activeLeg=leg;
            boolean standClear=flight.clearPath(ghast,dest,dest);
            boolean direct=standClear && flight.clearPath(ghast,ghast.position(),dest);
            if(standClear && !direct && flight.pathLoaded()){
                var bend=flight.corner(ghast,dest);
                if(bend!=null){flight.route(List.of(bend,dest));transition(effectiveContinuous()?"cruise":"fly","绕过当前工位前的障碍");if(effectiveContinuous())printer.print();return;}
            }
            if(!direct) {
                if(workRoute!=null && !flight.pathLoaded()){stop--;activeLeg=-1;waitingRouteChunk=true;waitForChunk("route","等待路线区块加载");return;}
                finishPass();
                faultEvent(LOCAL_RECOVER,"route_point_blocked",Map.of("layer",layer,"stop",stop,"goal",dest.toString(),"reason","保留目标，继续尝试其他本层工位"));
                continue;
            }
            if(effectiveContinuous()){flight.followPass(turnPoint!=null && leg==nextLeg?turnPoint:ghast.position(),dest);transition("cruise","沿本层路线连续打印 · "+stop+"/"+route.size());printer.print();}
            else {flight.target(dest);transition("fly","前往 Y"+layer+" 工位 "+stop+"/"+route.size());}
            return;
        }
        printer.pause();flight.release();
        boolean predicted=effectiveContinuous() && current.entrySet().stream().allMatch(e->plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())));
        if(!predicted && current.entrySet().stream().anyMatch(e->placeable(e.getKey(),e.getValue())
                && !replacements.contains(e.getKey()) && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && !hasWorkMaterial(e,loose))){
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
    private boolean sameBlockedStart(BlockPos pos,Vec3 from){
        var previous=blockedStarts.get(pos);
        return previous!=null&&previous.distanceToSqr(from)<.75*.75;
    }
    private boolean rejectedExit(Vec3 from,Vec3 to){
        if(blockedDeparture==null || from.distanceToSqr(blockedDeparture)>=.75*.75)return false;
        var direction=to.subtract(from).normalize();
        return rejectedHeadings.stream().anyMatch(v->direction.dot(v)>.97);
    }
    private String blockedDepartureReason(){
        return "当前乐魂起点没有可执行的出口，已保留 Y"+layer+" 本批 "+current.size()+" 格。请移至旁边开阔处后继续";
    }
    private void parkBlockedDeparture(BlockPos target){
        var origin=mount().position();var previous=blockedStarts.put(target,origin);
        if(retryingLayer)faultEvent(CELL_DEFER,"retry_start_blocked",Map.of("target",target.toShortString(),"origin",origin.toString(),"secondOrigin",previous!=null));
        var wanted=current.remove(target);
        deferred.unverified(target,wanted.toString(),"当前起点无安全出口，目标可达性待核实");
        if(hasSelectedBatch())printer.refreshProjection(target);
        faultEvent(CELL_DEFER,"repair_departure_deferred",Map.of("target",target.toShortString(),"layer",layer,"remaining",current.size()));
        repairTarget=retryTarget=null;repairSearch=null;liftingDeparture=false;
        nextStop();
    }
    private void revisitBlockedDepartures(){
        if(blockedStarts.isEmpty())return;
        var origin=mount().position();var held=new LinkedHashMap<BlockPos,BlockState>();
        for(var pos:List.copyOf(blockedStarts.keySet())){
            if(current.containsKey(pos) || !deferred.failed(pos))continue;
            var row=targets.get(pos.getY());var wanted=row==null?null:row.get(pos);
            if(wanted==null){blockedStarts.remove(pos);continue;}
            if(sameBlockedStart(pos,origin) && MC.level.hasChunkAt(pos) && !plan.matchesAt(pos,wanted,MC.level.getBlockState(pos)))held.put(pos,wanted);
            else{
                current.put(pos,wanted);deferred.keepOnLayer(pos,wanted.toString());blockedStarts.remove(pos);
                faultEvent(LOCAL_RECOVER,"repair_departure_recheck",Map.of("position",pos.toShortString(),"origin",origin.toString()));
            }
        }
        if(current.isEmpty() && !held.isEmpty()){
            held.forEach((pos,wanted)->{current.put(pos,wanted);deferred.keepOnLayer(pos,wanted.toString());});
            throw new IllegalStateException(blockedDepartureReason());
        }
    }
    private boolean retryDeparture(BlockPos target,Vec3 goal){
        var from=mount().position();
        // Keep the block scheduled when its approach fails.
        deferred.keepOnLayer(target,current.get(target).toString());
        if(blockedDeparture==null || from.distanceToSqr(blockedDeparture)>=.75*.75){
            blockedDeparture=from;rejectedHeadings.clear();
        }
        if(goal==null || rejectedHeadings.size()>=3 || rejectedExit(from,goal))return false;
        rejectedHeadings.add(goal.subtract(from).normalize());
        faultEvent(LOCAL_RECOVER,"repair_exit_blocked",Map.of("position",target.toShortString(),"origin",from.toString(),"goal",goal.toString(),"attempt",rejectedHeadings.size()));
        repairTarget=target;retryTarget=null;repairSearch=null;printer.pause();flight.coast();
        transition("fly","当前出口受阻，从其他方向前往同一个待放位置");return true;
    }
    private boolean liftDeparture(BlockPos target){
        if(retryingLayer || target.equals(liftedDepartureTarget))return false;
        var ghast=mount();var lift=ghast.position().add(0,.75,0);
        if(Math.abs(lift.y+driverOffset().y-target.getY()-.5)>=MC.player.blockInteractionRange()-.4 || !flight.clearEntry(ghast,lift))return false;
        liftedDepartureTarget=repairTarget=target;liftingDeparture=true;repairSearch=null;retryTarget=null;
        faultEvent(LOCAL_RECOVER,"repair_exit_lift",Map.of("target",target.toShortString(),"fromY",ghast.getY(),"toY",lift.y));
        printer.pause();flight.target(lift);transition("fly","从原地安全抬高后，继续补放同一个位置");return true;
    }
    private double legHeight(int leg){
        double height=workRoute!=null && workRoute.raised.get(leg)?upperWorkY:baseWorkY;
        return Double.isFinite(height)?height:workY;
    }
    private boolean placementClears(BlockPos pos,BlockState wanted,Vec3 stand){
        var ghast=mount();var shift=stand.subtract(ghast.position());
        var body=ghast.getBoundingBox().move(shift);var rider=flight.riderSpace(ghast).move(shift);
        var shape=wanted.getCollisionShape(plan.projectedWorld(),pos).move(pos.getX(),pos.getY(),pos.getZ());
        if(shape.toAabbs().stream().anyMatch(b->body.intersects(b)||rider.intersects(b)))return false;
        if(wanted.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                && wanted.getValue(net.minecraft.world.level.block.DoorBlock.HALF)==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER){
            var upper=new net.minecraft.world.phys.AABB(pos.above());return !body.intersects(upper)&&!rider.intersects(upper);
        }
        return true;
    }
    private boolean prepareRepairRoute(){
        if(repairTarget==null)return false;
        printer.pause();var ghast=mount();
        if(liftingDeparture){
            if(flight.move(ghast)){liftingDeparture=false;workY=ghast.getY();blockedDeparture=null;rejectedHeadings.clear();}
            return true;
        }
        flight.coast();
        if(!MC.level.hasChunkAt(repairTarget)){waitForChunk("repair_cell","等待补放位置区块加载");return true;}
        var target=Vec3.atCenterOf(repairTarget);var eyeOffset=MC.player.getEyePosition().subtract(ghast.position());
        if(repairSearch==null && Math.abs(ghast.getY()-workY)<=.2)workY=ghast.getY();
        double reach=MC.player.blockInteractionRange()-.4,vertical=workY+eyeOffset.y-target.y;
        if(Math.abs(vertical)>=reach){
            var outOfReach=repairTarget;repairTarget=null;repairSearch=null;
            if(liveTarget!=null){nextStop();return true;}
            deferPlacement(outOfReach,"当前固定高度无法覆盖交互距离");nextStop();return true;
        }
        if(repairSearch==null){
            repairUnloaded=false;
            repairSearch=new GhastHorizontalRoute.Search(new Vec3(ghast.getX(),workY,ghast.getZ()),target.subtract(eyeOffset),
                plan.approachBox(MC.player.blockInteractionRange()),Math.sqrt(reach*reach-vertical*vertical));
            var next=repeatLeg && stop>0?route.get(stop-1):stop<route.size()?route.get(stop):null;
            double safe=Math.max(0,Math.sqrt(reach*reach-vertical*vertical)-.22);
            var point=LayerSweep.detour(eyePoint(),liveTarget!=null?next:null,LayerWorkRoute.point(repairTarget),safe);
            repairSearch.prefer(new Vec3(point.x()-eyeOffset.x,workY,point.z()-eyeOffset.z));
        }
        var actual=MC.level.getBlockState(repairTarget);var wanted=current.get(repairTarget);
        if(wanted==null){repairTarget=null;repairSearch=null;nextStop();return true;}
        boolean rangeOnly=GhastPlacement.rangeOnly(continuous,nativePlacement(repairTarget,wanted),actual);
        repairSearch.tick((from,to)->{
            if(rejectedExit(from,to))return false;
            boolean clear=flight.clearPath(ghast,from,to);if(!flight.pathLoaded())repairUnloaded=true;return clear;
        },stand->{
            if(!MC.level.hasChunkAt(BlockPos.containing(stand))){repairUnloaded=true;return false;}
            var eye=stand.add(eyeOffset);if(eye.distanceTo(target)>reach)return false;
            return placementClears(repairTarget,wanted,stand) && (rangeOnly || canClickFrom(repairTarget,wanted,eye));
        },(from,to)->{
            if(rejectedExit(from,to))return false;
            boolean clear=flight.clearEntry(ghast,to);if(!flight.pathLoaded())repairUnloaded=true;return clear;
        });
        status=(repairSearch.routing()?(retryingLayer?"规划补放路线":"规划同层余项路线"):"检查目标附近可交互位置")+" · 剩余 "+current.size()+" 处";
        if(!repairSearch.done())return true;
        recordLocal("horizontal_retry_checked",Map.of("position",repairTarget.toShortString(),"height",workY,
            "outcome",repairSearch.outcome().name(),"ticks",repairSearch.ticks(),"visited",repairSearch.visited(),
            "candidates",repairSearch.candidates(),"interactionMode",rangeOnly?"range_printer":"native_click","stands",repairSearch.stands(),"unloaded",repairUnloaded,"afterLayerRetry",retryingLayer));
        if(repairSearch.result().isEmpty()&&repairUnloaded){
            repairSearch=null;waitForChunk("repair_area","等待补放区域区块加载");return true;
        }
        if(repairSearch.outcome()==GhastHorizontalRoute.Outcome.SCENE_CHANGED){
            repairSearch=null;status="目标附近发生变化，重新核对可放位置";
            if(age>200){var repaired=repairTarget;repairTarget=null;deferPlacement(repaired,"目标附近持续变化，延后复查");nextStop();}
            else faultEvent(LOCAL_RECOVER,"repair_scene_retry",Map.of("position",repairTarget.toShortString(),"ticks",age));
            return true;
        }
        String reason=switch(repairSearch.outcome()){
            case NO_VIEW->rangeOnly?"当前高度与距离内没有快速打印交互落点":"当前高度与距离内没有可见交互落点";
            case NO_CLEAR_STAND->"可见交互位置未通过乐魂与骑乘者净空检查";
            case START_BLOCKED->"当前位置无法连接到水平通道";
            case NODE_LIMIT,TIME_LIMIT->"补放搜索预算耗尽，未证实目标不可达";
            default->"可见交互落点与当前位置之间没有已核实的水平通道";
        };
        boolean noPath=repairSearch.outcome()==GhastHorizontalRoute.Outcome.NO_PATH;
        boolean budget=repairSearch.outcome()==GhastHorizontalRoute.Outcome.NODE_LIMIT||repairSearch.outcome()==GhastHorizontalRoute.Outcome.TIME_LIMIT;
        boolean blocked=repairSearch.outcome()==GhastHorizontalRoute.Outcome.START_BLOCKED;
        var points=repairSearch.result();var repaired=repairTarget;repairTarget=null;repairSearch=null;
        if(points.isEmpty()){
            if(blocked || (budget || noPath)
                    && blockedDeparture!=null && ghast.position().distanceToSqr(blockedDeparture)<.75*.75){
                if(liftDeparture(repaired))return true;
                parkBlockedDeparture(repaired);return true;
            }
            if(liveTarget!=null){nextStop();return true;}
            if(budget&&retryingLayer){deferred.unverified(repaired,current.get(repaired).toString(),reason);current.remove(repaired);
                faultEvent(CELL_DEFER,"repair_unverified",Map.of("target",repaired.toShortString(),"reason",reason));nextStop();return true;}
            deferPlacement(repaired,reason);nextStop();return true;
        }
        var first=points.getFirst();
        if(!flight.clearPath(ghast,ghast.position(),first) && !flight.clearEntry(ghast,first)){
            if(!flight.pathLoaded()){repairTarget=repaired;waitForChunk("repair_start","等待补放路线起点区块加载");return true;}
            if(!retryDeparture(repaired,first) && !liftDeparture(repaired))parkBlockedDeparture(repaired);
            return true;
        }
        flight.route(points);retryTarget=repaired;retryPrinted=false;lastProgress=ticks;
        recordLocal("horizontal_retry_route",Map.of("position",repaired.toShortString(),"height",workY,"points",points.stream().map(Vec3::toString).toList(),"afterLayerRetry",retryingLayer));
        transition(effectiveContinuous()?"cruise":"fly",retryingLayer?"固定高度补放上一层缓存":"沿本层水平路线处理剩余正常铺放");if(effectiveContinuous())printer.print();return true;
    }
    private void settle(String next,String reason) {
        cruiseGoal=flight.goal();cruiseRemainder=flight.remainingWaypoints();resumeCruise=true;afterSettle=next;
        printer.pause();flight.release();recordLocal("continuous_special_stop",Map.of("reason",reason,"next",next,"layer",layer,"stop",stop));
        transition("settle",reason+" · 先停稳");
    }
    private void resumeCruise(String reason) {
        var goal=cruiseGoal;resumeCruise=false;cruiseGoal=null;
        if(goal==null){nextStop();return;}
        var tail=cruiseRemainder;cruiseRemainder=List.of();
        var ghast=mount();
        if(!flight.clearPath(ghast,ghast.position(),goal)){
            if(activeLeg>=0){stop=activeLeg;activeLeg=-1;}
            nextStop();return;
        }
        if(tail.isEmpty())flight.followPass(ghast.position(),goal);
        else {var points=new ArrayList<Vec3>();points.add(goal);points.addAll(tail);flight.route(points);}
        lastProgress=ticks;localVisibleSince=0;transition("cruise",reason);printer.print();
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
        double radius=LayerSweep.radius(reach,vertical,.2);
        return Math.min(.34,Math.max(.06,radius*4/pending));
    }
    private double recoverCruiseSpeed(double wanted){
        if(cruiseLimitTick<0)cruiseLimit=wanted;
        else cruiseLimit=Math.min(wanted,cruiseLimit+.025*Math.max(0,ticks-cruiseLimitTick));
        cruiseLimitTick=ticks;
        return cruiseLimit;
    }
    private void observePlacement(Item material){
        int dt=ticks-lastConfirmedTick;
        if(lastConfirmedTick>=0 && lastLocalWorkTick>=ticks-1 && dt>=0 && dt<=12){
            if(material==lastConfirmedMaterial)sameMaterialTicks=Math.clamp(.9*sameMaterialTicks+.1*dt,.3,4);
            else switchMaterialTicks=Math.clamp(.85*switchMaterialTicks+.15*dt,1,8);
        }
        lastConfirmedMaterial=material;lastConfirmedTick=ticks;
    }
    private double cornerWorkRoom(LayerRoute.Point from,LayerRoute.Point bend,LayerRoute.Point onward,double radius){
        double room=LayerSweep.TURN_ZONE,length=bend.distance(onward);
        for(var p:workRoute.near(bend.x(),bend.z(),radius+LayerSweep.TURN_ZONE)){
            var state=current.get(p);int owner=workRoute.owner(p);
            if(state==null || owner>stop || freshIntent(p))continue;
            var target=LayerWorkRoute.point(p);
            if(target.distance(bend)>radius+LayerSweep.TURN_ZONE)continue;
            var exit=LayerSweep.window(bend,onward,target,radius);
            boolean incoming=owner<=activeLeg && LayerSweep.window(from,bend,target,radius)!=null;
            if(!incoming && exit==null)continue;
            if(!MC.level.hasChunkAt(p))return 0;
            if(plan.matchesAt(p,state,MC.level.getBlockState(p)))continue;
            if(incoming && (exit==null || stationaryPlacement(p,state)))return 0;
            // Work that stays in reach after the turn has a later placement window on the straight.
            if(exit!=null && exit.leave()*length<=LayerSweep.TURN_ZONE)
                room=Math.min(room,Math.max(0,radius-LayerSweep.segmentGap(target,bend,onward)));
        }
        return room;
    }
    private void cruise(GhastEquipment equipment) {
        if(!equipment.driver()) {
            if(onBack()){settle("arm","交互触发下鞍");return;}
            throw new IllegalStateException("连续施工时失去绑定乐魂驾驶位");
        }
        if(!mountId.equals(equipment.mount()))throw new IllegalStateException("连续施工坐骑发生变化");
        if(ticks%5==0)prune();
        if(liveTarget!=null && !current.containsKey(liveTarget) && !continueLocalRepair()){nextStop();return;}
        if((retryingLayer||finishingLayer) && retryTarget!=null && !current.containsKey(retryTarget)){
            retryTarget=null;var eye=MC.player.getEyePosition();double reach=MC.player.blockInteractionRange()-.35;var loose=GhastInventory.counts(false);
            boolean local=nearby(eye,null,reach).anyMatch(e->eye.distanceTo(Vec3.atCenterOf(e.getKey()))<reach && placeable(e.getKey(),e.getValue())
                && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && hasWorkMaterial(e,loose)
                && (GhastPlacement.rangeOnly(continuous,nativePlacement(e.getKey(),e.getValue()),MC.level.getBlockState(e.getKey()))||realFace(e.getKey())!=null));
            if(local && !flight.movingBetweenStops()){lastProgress=ticks;transition("print","在已核实工位继续处理附近余项");printer.print();return;}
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
        double reach=MC.player.blockInteractionRange()-.25;var eye=MC.player.getEyePosition();
        var loose=GhastInventory.counts(false);
        if(dueRefill(eye,reach,loose))return;
        if(!hasLayerMaterial(loose)){
            if(hasSelectedBatch()){printer.pause();flight.coast();transition("choose","本批材料暂不可用，停在原处核对");return;}
            settle("supply","本批用料已用完，从云仓批量补充后续材料");return;
        }
        if(!GhastFlight.printHeight(mount().getY(),workY)) {
            if(flight.glide(mount(),.25))nextStop();
            return;
        }
        var previousGoal=flight.goal();
        var tail=flight.remainingWaypoints();
        if(raiseForPlacement(equipment)){
            if(clearanceRaises>0 && repairTarget==null && previousGoal!=null){cruiseGoal=new Vec3(previousGoal.x,workY,previousGoal.z);cruiseRemainder=tail;resumeCruise=true;}
            return;
        }
        var goal=flight.goal();var eyeOffset=eye.subtract(mount().position());
        var eyeAtGoal=goal==null?eye:goal.add(eyeOffset);
        if(liveTarget==null && activeLeg>=0 && workRoute!=null){
            var from=eyePoint();var end=new LayerRoute.Point(eyeAtGoal.x,eyeAtGoal.z);
            double r=radiusAt(mount().getY());
            // Detect a lost window even if acceleration, a bend or a clearance raise changed the actual pass.
            // A full check also catches a delayed echo, a clearance raise or a mount position correction.
            var cells=ticks%5==0?workRoute.batches.get(activeLeg):workRoute.near(from.x(),from.z(),reach+2);
            for(var p:cells){
                if(workRoute.owner(p)!=activeLeg || !current.containsKey(p))continue;
                var target=LayerWorkRoute.point(p);
                boolean passed=(target.x()-from.x())*(end.x()-from.x())+(target.z()-from.z())*(end.z()-from.z())<0;
                if(passed && r>0 && LayerSweep.window(from,end,target,r)==null)missed.add(p);
            }
            if(planMissed(true))return;
        }
        var ready=nearby(eye,eyeAtGoal,reach).filter(e->eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
                || eyeAtGoal.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach)
            .filter(e->placeable(e.getKey(),e.getValue())
                && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && hasWorkMaterial(e,loose)).toList();
        var moving=ready.stream().filter(e->!freshIntent(e.getKey()) && !stationaryPlacement(e)
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach).toList();
        boolean refillStop=!hasSelectedBatch() && refillLeg>=0 && activeLeg==refillLeg && plannedShortage!=null && current.containsKey(plannedShortage);
        boolean stopAtGoal=!flight.movingBetweenStops() && (liveTarget!=null || refillStop || GhastFlight.workAtGoal(goal,eyeOffset,
            ready.stream().filter(this::stationaryPlacement).filter(e->toggleVisible(e,eyeAtGoal))
                .map(e->Vec3.atCenterOf(e.getKey())).toList(),reach));
        if(moving.isEmpty())localVisibleSince=0;else if(localVisibleSince==0)localVisibleSince=ticks;
        if(!moving.isEmpty() && ticks-Math.max(lastProgress,localVisibleSince)>40) {
            if(++continuousFailures>=3) {
                degradeCruise("continuous_failures");printer.pause();flight.coast();
                transition("choose","连续放置未获确认，改用定点工位");return;
            }
            faultEvent(LOCAL_RECOVER,"cruise_print_retry",Map.of("layer",layer,"attempt",continuousFailures));
            settle("print","放置未获确认，停稳重试");return;
        }
        var from=new LayerRoute.Point(eye.x,eye.z);var end=new LayerRoute.Point(eyeAtGoal.x,eyeAtGoal.z);
        LayerRoute.Point onward=null;
        if(!stopAtGoal && !tail.isEmpty()){
            var q=tail.getFirst().add(eyeOffset);
            if(Math.abs(q.y-eyeAtGoal.y)<.2)onward=new LayerRoute.Point(q.x,q.z);
        }else if(!stopAtGoal && liveTarget==null && activeLeg>=0 && stop<route.size()
                && workRoute.raised.get(activeLeg).equals(workRoute.raised.get(stop)))onward=route.get(stop);
        // Use the actual remaining interaction window, including a turn or a reduced flight-height radius.
        record Deadline(BlockPos pos,Item item,double distance,double behind){}
        double length=from.distance(end);
        var deadlines=new ArrayList<Deadline>();
        for(var e:moving){
            var p=e.getKey();
            double radius=LayerSweep.radius(reach,eye.y-p.getY()-.5,0);
            double distance=LayerSweep.untilExit(from,end,onward,LayerWorkRoute.point(p),radius);
            if(Double.isFinite(distance)){
                var cell=LayerWorkRoute.point(p);
                double behind=length<.001 || radius<=0?0:Math.clamp(((from.x()-cell.x())*(end.x()-from.x())
                    +(from.z()-cell.z())*(end.z()-from.z()))/(length*radius),0,1);
                deadlines.add(new Deadline(p,e.getValue().getBlock().asItem(),distance,behind));
            }
        }
        deadlines.sort(Comparator.comparingDouble(Deadline::distance));
        double velocity=mount().getDeltaMovement().horizontalDistance();
        boolean edgeBacklog=!deadlines.isEmpty() && deadlines.getFirst().distance()<=2*velocity;
        double vertical=moving.stream().mapToDouble(e->Math.abs(eye.y-e.getKey().getY()-.5)).max().orElse(0);
        double speed=cruiseSpeed(reach,vertical,moving.size(),edgeBacklog);
        priorityTarget=null;
        if(moving.isEmpty()){
            if(lastLocalWorkTick<ticks-1)lastConfirmedTick=-1;
        }else lastLocalWorkTick=ticks;
        var materials=new HashSet<Item>();materials.add(MC.player.getMainHandItem().getItem());
        double service=0,rearLoad=0;
        for(var deadline:deadlines){
            service+=sameMaterialTicks;
            if(materials.add(deadline.item()))service+=Math.max(0,switchMaterialTicks-sameMaterialTicks);
            rearLoad+=deadline.behind();
            double waiting=moving.size()>1?Math.clamp(ticks-Math.max(localVisibleSince,Math.max(lastProgress,lastConfirmedTick))-3,0,3):0;
            double budget=2+service+.35*rearLoad+waiting;
            // Released input still coasts. Reserve the distance lost while the printer services this prefix.
            double drift=velocity*(1-Math.pow(.91,Math.min(10,budget)))/.09;
            double allowed=Math.max(0,deadline.distance()-drift)/budget;
            if(allowed<speed || edgeBacklog){priorityTarget=deadlines.getFirst().pos();speed=Math.min(speed,allowed);}
        }
        if(goal!=null && onward!=null && !stopAtGoal && liveTarget==null && activeLeg>=0 && !flight.movingBetweenStops()){
            var start=activeLeg==0?workRoute.start:route.get(activeLeg-1);
            double angle=LayerSweep.turn(start,route.get(activeLeg),onward),distance=mount().position().distanceTo(goal);
            if(angle>1e-6 && distance<=LayerSweep.TURN_ZONE){
                double r=radiusAt(mount().getY());
                double room=r<=0?0:cornerWorkRoom(from,end,onward,r);
                var exit=new Vec3(onward.x()-eyeOffset.x,goal.y,onward.z()-eyeOffset.z);
                room=flight.turnRoom(mount(),goal,exit,room);
                speed=Math.min(speed,LayerSweep.turnSpeed(angle,distance,velocity,room));
                if(priorityTarget==null && speed>0 && distance>0 && distance<=LayerSweep.turnLead(angle,velocity,room,end.distance(onward))
                        && flight.clearPath(mount(),mount().position(),exit)){
                    nextStop(goal);return;
                }
            }
        }
        // Pending clicks need no further service, but a predicted change alone must not release the rear deadline.
        if(speed>cruiseLimit && cruiseLimitTick==ticks-1 && length>0){
            for(var p:intentTick.keySet())if(freshIntent(p) && current.containsKey(p) && eye.distanceToSqr(Vec3.atCenterOf(p))<reach*reach
                    && (p.getX()+.5-eye.x)*(end.x()-from.x())+(p.getZ()+.5-eye.z)*(end.z()-from.z())<0){
                speed=cruiseLimit;break;
            }
        }
        speed=recoverCruiseSpeed(speed);
        if(flight.glide(mount(),speed,stopAtGoal)) {
            if(stopAtGoal){
                if(refillAtStop(loose))return;
                recordLocal("planned_native_stop",Map.of("layer",layer,"stop",stop,
                    "targets",ready.stream().filter(this::stationaryPlacement).map(e->e.getKey().toShortString()).toList()));
                // glide(stopAtGoal=true) already verified five stable ticks and the coasting endpoint.
                resumeCruise=false;cruiseGoal=null;lastProgress=ticks;
                transition("print","已停稳，集中放置需要原生交互或修正状态的方块");printer.print();
            }
            else if(!refillAtStop(loose))nextStop();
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
        var eye=MC.player.getEyePosition();
        var local=nearby(eye,null,reach).filter(e->placeable(e.getKey(),e.getValue())
            && eye.distanceToSqr(Vec3.atCenterOf(e.getKey()))<reach*reach
            && !plan.matchesAt(e.getKey(),e.getValue(),MC.level.getBlockState(e.getKey())) && toggleVisible(e,eye)).toList();
        var loose=GhastInventory.counts(false);
        if(dueRefill(MC.player.getEyePosition(),reach,loose))return;
        if(liveTarget!=null && (!current.containsKey(liveTarget)||local.stream().noneMatch(e->e.getKey().equals(liveTarget))) && !continueLocalRepair()){
            moveAfterPrint(equipment);return;
        }
        if(!local.isEmpty() && local.stream().noneMatch(e->hasWorkMaterial(e,loose))){
            if(hasLayerMaterial(loose)){moveAfterPrint(equipment);return;}
            if(hasSelectedBatch()){printer.pause();transition("choose","本批缺料位置合并到下次取货");return;}
            supply=null;back("supply");return;
        }
        if(!mapArt() && permits() && mount().getDeltaMovement().lengthSqr()<=.0004){
            for(var e:local){
                var p=e.getKey();var wanted=e.getValue();var actual=MC.level.getBlockState(p);
                if(freshIntent(p))continue;
                var kind=GhastBlockInteraction.difference(wanted,actual);
                if(kind==GhastBlockInteraction.Kind.USE && ticks-lastProgress>=4 && GhastBuildTools.adjustmentItem(wanted,actual)==Items.AIR){
                    var hit=GhastPlacement.visibleHit(MC.level,MC.player,MC.player.getEyePosition(),p,null,reach);
                    if(hit!=null && useEmptyHand(MC,hit))return;
                }
                if(kind!=GhastBlockInteraction.Kind.FLUID)continue;
                var item=GhastBuildTools.adjustmentItem(wanted,actual);
                if(loose.getOrDefault(item,0L)==0)continue;
                if(placeAttempts.getOrDefault(p,0)>=8){deferUnchanged(p,"水桶交互未获确认");return;}
                var result=GhastWaterlogging.use(MC,p,actual,item);
                if(result==GhastWaterlogging.Result.BLOCKED){deferUnchanged(p,"水桶交互需要可见表面和可容纳水源的现场");return;}
                if(result==GhastWaterlogging.Result.SWITCHING && ticks-lastProgress>80){deferUnchanged(p,"水桶切换未完成");return;}
                if(result==GhastWaterlogging.Result.SENT){
                    pendingEvidence.add(p);intentTick.put(p,ticks);adjustmentBefore.put(p,actual);placeAttempts.merge(p,1,Integer::sum);
                    recordLocal("fluid_interaction",Map.of("position",p.toShortString(),"wanted",wanted.toString(),"actual",actual.toString()));
                }
                return;
            }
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
    private boolean toggleVisible(Map.Entry<BlockPos,BlockState> e,Vec3 eye){
        var actual=MC.level.getBlockState(e.getKey());
        return !actual.is(e.getValue().getBlock()) || GhastBuildTools.adjustmentItem(e.getValue(),actual)!=Items.AIR
            || canClickFrom(e.getKey(),e.getValue(),eye);
    }
    private static int emptyHandSlot(net.minecraft.client.player.LocalPlayer player){
        var inventory=player.getInventory();
        if(inventory.getItem(inventory.getSelectedSlot()).isEmpty())return inventory.getSelectedSlot();
        for(int hotbar=0;hotbar<9;hotbar++)if(inventory.getItem(hotbar).isEmpty())return hotbar;
        return -1;
    }
    private static boolean useEmptyHand(Minecraft mc,net.minecraft.world.phys.BlockHitResult hit){
        var player=mc.player;int hotbar=emptyHandSlot(player);if(hotbar<0)return false;
        player.getInventory().setSelectedSlot(hotbar);
        if(!player.getMainHandItem().isEmpty())return false;
        // The normal UseBlockCallback records the attempt and waits for its server echo.
        return mc.gameMode.useItemOn(player,net.minecraft.world.InteractionHand.MAIN_HAND,hit).consumesAction();
    }
    private boolean raiseForPlacement(GhastEquipment equipment) {
        if(retryingLayer)return false;
        var ghast=mount();var body=ghast.getBoundingBox().inflate(.05);var rider=flight.riderSpace(ghast).inflate(.03);
        var blocked=new ArrayList<BlockPos>();
        var min=BlockPos.containing(Math.min(body.minX,rider.minX),layer,Math.min(body.minZ,rider.minZ));
        var max=BlockPos.containing(Math.max(body.maxX,rider.maxX),layer,Math.max(body.maxZ,rider.maxZ));
        for(var p:BlockPos.betweenClosed(min,max)) {
            var wanted=current.get(p);if(wanted==null || !onPass(p) || !placeable(p,wanted) || plan.matchesAt(p,wanted,MC.level.getBlockState(p)))continue;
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
        if(++clearanceRaises>2){
            for(var pos:blocked)deferPlacement(pos,"坐骑与骑手空间持续遮挡该位置");
            clearanceRaises=0;
            faultEvent(CELL_DEFER,"placement_clearance_deferred",Map.of("layer",layer,"positions",blocked.stream().map(BlockPos::toShortString).toList()));
            nextStop();return true;
        }
        double raised=Math.max(workY,ghast.getY()+.65);
        if(radiusAt(raised)<=.1 && effectiveContinuous() && liveTarget==null){
            liveTarget=repairTarget=blocked.getFirst();retryTarget=null;repairSearch=null;repeatLeg=activeLeg>=0;
            workY=ghast.getY();transition("fly","改从侧面放置，保留可交互高度");return true;
        }
        if(!flight.clearPath(ghast,ghast.position(),new Vec3(ghast.getX(),raised,ghast.getZ())))
            throw new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"局部抬高时骑手或坐骑的上方净空不足");
        workY=raised;
        faultEvent(LOCAL_RECOVER,"placement_clearance_raise",Map.of("layer",layer,"stop",stop,"attempt",clearanceRaises,"mountY",ghast.getY(),
            "targetY",workY,"blocked",blocked.stream().map(BlockPos::toShortString).toList()));
        flight.target(new Vec3(ghast.getX(),workY,ghast.getZ()));transition("fly","先抬高乐魂，让开待放方块");return true;
    }
    private void moveAfterPrint(GhastEquipment equipment) {
        printer.pause();
        if(equipment.driver() && effectiveContinuous() && resumeCruise && cruiseGoal!=null)resumeCruise("特殊放置完成，继续沿路打印");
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
            if(!deferred.recorded(pos))deferred.defer(pos,state.toString(),"重新核对发现已越过楼层的缺块，保留遗留记录",true);
        }));
    }
    private void verify() {
        printer.pause();flight.coast();
        if(age==1)rescan();plan.tick();status="核对施工结果与遗留清单 · "+plan.progress();
        if(!plan.done())return;
        if(plan.unknown()>0)throw new IllegalStateException("最终核对仍有未加载区域，保留现场等待核对");
        targets.clear();plan.targets().forEach((y,row)->targets.put(y,new LinkedHashMap<>(row)));reconcileDeferred();
        targets.values().forEach(row->row.forEach((pos,state)->{if(!deferred.excluded(pos))deferred.defer(pos,state.toString(),"最终核对仍未确认，保留记录不自动返工",true);}));
        deferred.finishTop();totalTargets=plan.totalTargets();
        recordLocal("final_audit",Map.of("remaining",targets.values().stream().mapToLong(Map::size).sum(),"retained",deferred.failures()));complete();
    }
    private void complete() {
        if(mapArt())journal.flushMapProgress(plan.map.progress);
        recordUsage(phase(),false);
        long failures=mapArt()?plan.map.progress.retained():deferred.failures();
        flight.release();closePrinter();running=false;moveState("complete",failures==0?"整座投影核对完成":"施工结束并保留遗留清单");status=failures==0?"整座投影核对完成":"施工流程结束 · 遗留 "+failures+" 格，可在工程日志查看";
        try{BuildAutoResume.finished();}catch(Exception error){recordLocal("auto_resume_save_failed",Map.of("reason",FlightClient.message(error)));report("自动续建停止状态保存失败 · "+FlightClient.message(error));}
        publishProgress();
        FlightClient.instance().warehouse().buildingStopped();
        recordLocal("completed",Map.of("confirmed",mapArt()?plan.map.progress.confirmed():confirmed,"ticks",ticks,"position",position()));checkpoint();journal.close();
        report(status+" · 可在自动建造页查看工程；打印已停止，操作已交还。");
        var project=BuildProjects.running();if(project!=null)BuildProjects.requestHistory(project.id(),true);
    }
}
