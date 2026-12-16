package dev.cloudflight.building;

import dev.cloudflight.compat.MinecraftCompat;
import static dev.cloudflight.building.BuildFaultLevel.*;

import dev.cloudflight.FlightClient;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

/** Client tick coordinator for one selected projection and one Happy Ghast. */
public final class GhastBuilder {
    final BuildMotionCoordinator motion=new BuildMotionCoordinator(this);
    final BuildSupplyCoordinator stock=new BuildSupplyCoordinator(this,motion);
    final BuildReconciler reconciler=new BuildReconciler(this);
    final BuildPlacementExecutor executor=new BuildPlacementExecutor(this);
    volatile BuildZoneGrid.ZoneId activeZone;
    Set<BuildZoneGrid.ZoneId> completedZones,seamZones;
    final Set<BuildZoneGrid.ZoneId> deferredRetryZonesDone=new HashSet<>();
    List<BuildZoneGrid.ZoneId> layerZones=List.of();
    GhastProjectionPlan.ZonePass zonePass;
    boolean zoneScanned;
    BuildProjectData.ZonePolicy zonePolicy=BuildProjectData.ZonePolicy.DEFAULT;
    int zoneRunQuota,sessionCompletedZones,sessionCompletedLayers,zoneCompletedAt;
    boolean layerHadWork;
    long verifiedBlocks;
    long retainedEntities;
    Integer startLayer;
    BuildZoneCheckpoint savedZoning;
    BuildZoneCheckpoint zoning(){
        if(savedZoning!=null)return savedZoning;
        return zonePass==null?null:new BuildZoneCheckpoint(layer,zonePass,activeZone,completedZones,seamZones,layerZones,
            deferredRetryZonesDone,verifiedBlocks,plan.unverifiedZones(),startLayer,false);
    }
    private static int zoneIndex(BuildZoneCheckpoint state){return state.active()==null?0:state.order().indexOf(state.active())+1;}
    static String zoneLocation(BuildZoneCheckpoint state){
        var zone=state.active();
        return "层 Y"+state.layer()+switch(state.pass()){
            case RETRY -> " · 补放 Y"+(state.layer()-1);
            case SEAM -> " · 接缝补放";
            default -> "";
        }+(zone==null?" · 正在准备下一施工区":" · 本轮第 "+zoneIndex(state)+"/"+state.order().size()+" 区 ("+zone.key()+")");
    }
    public static String currentZone(String id){
        var run=instance;var project=BuildProjects.running();
        if(run==null || project==null || !project.id().equals(id))return "";
        var zoning=run.zoning();return zoning==null?"":zoneLocation(zoning);
    }
    private String retainedText(){
        var parts=new ArrayList<String>();
        cells.deferred.retainedSummary().forEach((label,count)->{if(count>0)parts.add(label+" "+count+" 格");});
        if(retainedEntities>0)parts.add("不支持自动放置实体 "+retainedEntities+" 个（不计入方块）");
        return "遗留 "+cells.deferred.failures()+" 格"+(parts.isEmpty()?"":" · "+String.join(" · ",parts));
    }
    void finalAudit(long remaining){
        recordLocal("final_audit",Map.of("confirmed",confirmed,"remaining",remaining,"retained",cells.deferred.failures(),
            "retainedSummary",cells.deferred.retainedSummary(),"retainedEntities",retainedEntities,"totalTargets",totalTargets));
    }
    void tick(){reconciler.tick();}

    private static GhastBuilder instance;
    private static boolean installed;
    private static volatile boolean running;
    static final Minecraft MC=Minecraft.getInstance();
    private GhastBuildJournal journal;
    BuildDebugTrace debug;
    GhastProjectionPlan plan;
    GhastPrinter printer;
    boolean emtBackend(){return printer!=null && printer.usesEmt();}
    public static boolean usesEmt(){var run=instance;return run!=null && run.emtBackend();}
    boolean mining(){return emtBackend()?printer.mining():executor.mining();}
    private record EmtClick(BlockPos pos,BlockState wanted,BlockState before,boolean protocol,Item held,BlockHitResult hit,int slot,int tick){}
    private EmtClick pendingEmtClick;
    private final Set<ServerboundUseItemOnPacket> emtReceipts=Collections.newSetFromMap(new IdentityHashMap<>());
    void beginClickTick(){pendingEmtClick=null;if(!emtReceipts.isEmpty())emtReceipts.clear();}
    final BuildCellLedger cells=new BuildCellLedger();
    final MapArtSession mapSession=new MapArtSession(this);
    boolean explicitRepair;
    private boolean sharedSceneChanged;
    public static void sharedSceneChanged(String id){var p=BuildProjects.running();if(!running&&instance!=null&&p!=null&&p.id().equals(id))instance.sharedSceneChanged=true;}
    private int lastCheckpointTick=-100;
    boolean mapArt(){return mapSession.active();}
    void rescan(){
        stock.resetClosing();
        savedZoning=zoning();zoneScanned=false;
        var previous=mapSession.beforeScan(journal);
        var project=BuildProjects.running();if(project==null)project=BuildProjects.selected();
        var policy=project==null?BuildProjectData.ZonePolicy.DEFAULT:BuildProjects.zonePolicy(project.id());
        var next=new GhastProjectionPlan(project,previous,savedZoning!=null||policy.buildByLayers()||policy.materialByLayers(),
            savedZoning==null?startLayer:savedZoning.startLayer());
        if(savedZoning!=null){
            if(plan!=null && !plan.fingerprint().equals(next.fingerprint()))throw BuildZoneCheckpoint.invalid("投影位置或变换已改变");
            savedZoning.checkBounds(next);
            if(plan!=null && plan.materialEdit!=null)plan.materialEdit.begin(next);
        }else if(startLayer!=null && (!next.zoned()||startLayer<next.minY()||startLayer>next.maxY()))
            throw new IllegalArgumentException("起始层必须在投影的 Y"+next.minY()+"–"+next.maxY()+" 内");
        cells.pendingEvidence.forEach(next::requireEcho);
        if(!next.zoned())for(var entry:cells.deferred.entries())if(cells.deferred.failed(entry.pos())){
            var pos=entry.pos();var wanted=cells.targets.getOrDefault(pos.getY(),Map.of()).get(pos);
            if(wanted==null || !hasMatchingEcho(pos,wanted))next.requireEcho(pos);
        }
        cells.echoed.clear();motion.resetWorkRoute();plan=next;
        sharedSceneChanged=false;
        GhastPacketTrace.generation();
    }
    final GhastFlight flight=new GhastFlight();
    UUID mountId;
    private HappyGhast observedMount;
    private int mountEntityId;
    private float mountHealth;
    private boolean mountWasHurt;
    Object connection;
    final GhastBuildMachine machine=new GhastBuildMachine();
    String phase(){return machine.state().key();}
    private String beforePause="";
    String status="未开始";
    int ticks,age,stable,layer,lastProgress,routeRound;
    Map<Item,Long> supplyWindow=Map.of();
    volatile long lastPlace;
    private volatile boolean printerPermitted;
    private volatile List<String> progress=List.of();
    private String progressStep="";
    private long progressStarted;
    boolean retryingLayer,layerStarted,workHeightKnown,enteringLayer,finishingLayer;
    boolean heightCalibrationTried;
    int resumeLayer=Integer.MIN_VALUE;
    double resumeHeight=Double.NaN;
    // null hands the projection back to Litematica. An empty managed projection hides every target between batches.
    static final Map<BlockPos,BlockState> WAITING_FOR_BATCH=Map.of();
    volatile Map<BlockPos,BlockState> visibleBatch;
    long confirmed,totalTargets=-1;
    private final BuildUsageClock usageClock=new BuildUsageClock();
    boolean reconciling,pauseAfterBatch;
    int flightRecoveryWaits,chunkWaitSince;
    String chunkWait="";
    BlockPos liveTarget,refillTarget,plannedShortage;
    List<Map<String,Object>> refillStops=List.of();
    int etaTick=-20,layerSupplyCycles;
    double etaSeconds,laterSeconds;
    volatile BlockPos priorityTarget;
    BlockPos lastMaterialTarget,stockedTarget;
    Item lastPrintMaterial,lastConfirmedMaterial;
    int lastConfirmedTick=-1,lastLocalWorkTick=-2;
    double sameMaterialTicks=.5,switchMaterialTicks=1.6;
    int continuousFailures,localVisibleSince,confirmationWaits;
    private long warningAt;
    boolean projectionRepair;
    String projectionFrom="";
    int projectionAttempts;
    public static void install() {
        if(installed)return;installed=true;
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if(running && instance!=null) {
                var run=instance;run.recordUsage(run.phase(),true);run.reconciler.tick();run.printerPermitted=permits();run.publishProgress();
            }else if(instance!=null && instance.stock.supply!=null && instance.stock.supply.pending() && client.player!=null
                    && client.level!=null && client.getConnection()==instance.connection && client.player.tickCount%5==0
                    && instance.phase().equals("paused")){
                instance.stock.supply.observePausedPickup();
            }
        });
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((message,overlay)->{
            if(!overlay && instance!=null && instance.stock.supply!=null && MC.getConnection()==instance.connection)
                instance.stock.supply.message(message.getString());
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> pause("客户端退出"));
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register(GhastBuilder::beforeUse);
    }
    static InteractionResult beforeUse(net.minecraft.world.entity.player.Player player,net.minecraft.world.level.Level world,
            InteractionHand hand,BlockHitResult hit){
        if(player!=MC.player || !permits())return InteractionResult.PASS;
        var run=instance;
        if(run.executor.dispatching)return InteractionResult.PASS;
        if(!run.emtBackend())return InteractionResult.FAIL;
        run.pendingEmtClick=null;
        if(hand!=InteractionHand.MAIN_HAND || world!=MC.level)return InteractionResult.FAIL;
        var click=run.emtClick(hit);
        if(click==null)return InteractionResult.FAIL;
        var pos=click.pos();
        if(!run.motion.allowsPlacementMotion(pos,click.before()))return InteractionResult.FAIL;
        if(run.executor.ownsAdjustment(click.wanted(),click.before()))return InteractionResult.FAIL;
        if(GhastBlockInteraction.difference(click.wanted(),click.before())==GhastBlockInteraction.Kind.USE && run.freshIntent(pos)
                || run.cells.awaitingProtocol(pos,run.ticks))return InteractionResult.FAIL;
        if(run.cells.placeAttempts.getOrDefault(pos,0)>=8){
            if(!run.mapSession.rejectProbe(pos))run.deferUnchanged(pos,"连续8次交互未取得进展");
            return InteractionResult.FAIL;
        }
        run.pendingEmtClick=click;return InteractionResult.PASS;
    }
    private EmtClick emtClick(BlockHitResult hit){
        var player=MC.player;var world=MC.level;var held=player.getMainHandItem().getItem();
        var pos=hit.getBlockPos();var wanted=targetAt(pos);var before=world.getBlockState(pos);
        var neighbor=pos.relative(hit.getDirection());var neighborTarget=targetAt(neighbor);
        var required=wanted==null?ItemStack.EMPTY:stock.requiredItem(pos,wanted);
        if(wanted==null || plan.matchesAt(pos,wanted,before) || !required.isEmpty() && !required.is(held)
                && neighborTarget!=null && !plan.matchesAt(neighbor,neighborTarget,world.getBlockState(neighbor))){
            pos=neighbor;wanted=neighborTarget;before=world.getBlockState(pos);
        }
        if(wanted==null || plan.matchesAt(pos,wanted,before) || !onPass(pos) || !placeable(pos,wanted)
                || player.isPassenger() && !pos.equals(hit.getBlockPos()) && GhastPlacement.interactiveSupport(player,hit.getBlockPos())
                || mapArt() && !mapSession.canAttempt(pos,wanted,before))return null;
        boolean protocol=usesAirProtocol(pos,wanted) && BuildProtocol.isEncoded(hit,pos,wanted);
        return new EmtClick(pos.immutable(),wanted,before,protocol,held,hit,player.getInventory().getSelectedSlot(),ticks);
    }
    public static boolean active(){return running;}
    public static boolean warehouseBusy() throws Exception {
        return running || BuildProjects.supported() && (BuildProjects.materialBusy() ||
            BuildAutoResume.waiting() || BuildProjects.hasPendingWarehouseOrder());
    }
    public static void sentUse(net.minecraft.network.protocol.Packet<?> packet){
        if(!running || instance==null || !MC.isSameThread())return;
        var run=instance;
        if(packet instanceof ServerboundUseItemOnPacket use && MinecraftCompat.hand(use)==InteractionHand.MAIN_HAND){
            var hit=MinecraftCompat.hit(use);
            if(run.executor.dispatching || !run.emtBackend()){run.executor.sentUse(hit);return;}
            if(!permits() || !run.emtReceipts.add(use))return;
            var click=run.pendingEmtClick;
            if(click!=null && click.tick()==run.ticks && sameHit(click.hit(),hit))run.pendingEmtClick=null;
            else click=run.emtClick(hit);
            if(click==null || run.targetAt(click.pos())!=click.wanted())return;
            var pos=click.pos();var before=click.before();
            var adjustment=GhastBlockInteraction.difference(click.wanted(),before)==GhastBlockInteraction.Kind.USE?before:null;
            run.recordClick(pos,adjustment,click.protocol(),click.held(),hit,click.slot());
            if(run.mapArt())run.mapSession.attempted(pos);
            if(click.held() instanceof BlockItem && before.canBeReplaced()){run.lastMaterialTarget=pos;run.lastPrintMaterial=click.held();}
        }else if(packet instanceof net.minecraft.network.protocol.game.ServerboundUseItemPacket)run.executor.sentUse(null);
    }
    private static boolean sameHit(BlockHitResult first,BlockHitResult second){
        return first==second || first.getBlockPos().equals(second.getBlockPos()) && first.getDirection()==second.getDirection()
            && first.isInside()==second.isInside() && first.getLocation().equals(second.getLocation());
    }
    private int lastOpenTrapdoorTick=-1;
    private long lastOpenTrapdoorTime;
    // Catch-up ticks can be dispatched back to back. Only a sent placement starts the gap.
    boolean trapdoorCooling(BlockState wanted,BlockState actual){
        if(lastOpenTrapdoorTick<0 || wanted==null || !(wanted.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock)
                || !actual.canBeReplaced())return false;
        long elapsed=BuildTime.now()-lastOpenTrapdoorTime;
        return ticks==lastOpenTrapdoorTick || elapsed>=0 && elapsed<50;
    }
    void recordClick(BlockPos pos,BlockState adjustment,boolean protocol,Item item,BlockHitResult hit,int slot){
        if(adjustment==null && GhastBuildTools.openTrapdoor(targetAt(pos))){
            lastOpenTrapdoorTick=ticks;lastOpenTrapdoorTime=BuildTime.now();
        }
        if(stock.returns!=null)stock.returns.used(item,BuildTime.now());
        int attempt=cells.recordIntent(pos,ticks,adjustment,protocol);
        if(mapSession.sampleIntent(attempt)){
            var point=hit.getLocation();
            recordLocal("place_intent",Map.of("target",pos.toShortString(),"clicked",hit.getBlockPos().toShortString(),"face",hit.getDirection().name(),
                "hit",List.of(point.x,point.y,point.z),"inside",hit.isInside(),"nativePlacement",!protocol,"slot",slot,
                "item",net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString(),"attempt",attempt,"tick",ticks));
        }
    }
    static boolean mergingInventory(){var run=instance;return running && run!=null && run.stock.inventory.merging();}
    public static boolean pendingOrder(){return instance!=null && instance.stock.supply!=null && instance.stock.supply.pending();}
    public static JsonObject pendingSupply(){return pendingOrder()?instance.stock.supply.checkpoint():null;}
    long materialDisplayTick=Long.MIN_VALUE;
    private Map<String,Long> materialDisplay=Map.of();
    public static Map<String,Long> materialDemand(String projectId){
        var run=instance;var project=BuildProjects.running();
        if(!running||run==null||project==null||!project.id().equals(projectId)||MC.player==null||MC.level==null
                ||MC.getConnection()!=run.connection||!run.plan.done()||run.plan.zoned())return null;
        long tick=MC.player.tickCount/20;
        if(run.materialDisplayTick!=tick){
            var blocks=new LinkedHashMap<BlockPos,BlockState>();
            if(run.mapArt())blocks.putAll(run.mapSession.window());
            else {
                for(var row:run.cells.targets.tailMap(run.layer,true).values())blocks.putAll(row);
                for(var e:run.cells.deferred.entries())if(e.pos().getY()<run.layer&&!run.cells.deferred.failed(e.pos())){
                    var row=run.cells.targets.get(e.pos().getY());if(row!=null&&row.containsKey(e.pos()))blocks.put(e.pos(),row.get(e.pos()));
                }
                var it=blocks.entrySet().iterator();
                while(it.hasNext()){
                    var e=it.next();var pos=e.getKey();
                    if(run.cells.deferred.failed(pos)){it.remove();continue;}
                }
            }
            var cached=run.mapArt()?null:run.plan.cachedDemand(blocks.keySet());
            run.materialDisplay=Map.copyOf(GhastSupply.ids(cached==null?run.stock.layerDemand(blocks):cached));run.materialDisplayTick=tick;
        }
        return run.materialDisplay;
    }
    public static void confirmLegacyPartial(String requestId){
        if(!running||!pendingOrder())throw new IllegalStateException("原取货单已经变化，请重新核对");
        instance.stock.supply.confirmLegacyPartial(requestId);checkpoint();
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
        if(instance!=null && instance.phase().equals("paused")){
            if(instance.stock.inventory.merging())throw new IllegalStateException(instance.stock.inventory.mergeNotice());
            instance.mapSession.flush(instance.journal);
        }
        if(instance!=null && instance.phase().equals("paused") && !BuildProjects.ownsJournal(instance.journal.directory())) {
            if(instance.stock.supply!=null && instance.stock.supply.pending())throw new IllegalStateException("原建筑有未结清订单，请先回原建筑核对");
            instance.journal.close();instance=null;
        }
        if(instance!=null && instance.phase().equals("paused")) {
            if(!instance.sharedSceneChanged && MC.getConnection()==instance.connection && instance.plan.current() && instance.mountId.equals(initialGear.mount())){instance.resume();return;}
            if(instance.stock.supply!=null && instance.stock.supply.pending() && !instance.mountId.equals(initialGear.mount()))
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
        var base=FabricLoader.getInstance().getConfigDir().resolve("flight-console/build-runs")
            .resolve(app.serverScope()).resolve(MC.player.getUUID().toString());
        Path old=BuildProjects.previousJournal(base);
        boolean repair=project!=null && project.phase().equals("complete") && BuildProjects.workflow().action()==BuildWorkflow.Action.REPAIR;
        run.startLayer=project==null?null:BuildProjects.data().startLayer(project.id());
        var legacy=new GhastDeferredWork[1];
        var saved=old!=null && Files.isRegularFile(old.resolve("checkpoint.json"))?GhastBuildJournal.readCheckpoint(old,legacy):null;
        run.restoreCheckpoint(saved,old,legacy[0],repair);
        String previousMount=saved==null?"":dev.cloudflight.HubCloudApi.text(saved,"mount","");
        long priorMillis=project==null?0:BuildProjects.metric(BuildProjects.data().metrics(project.id()),"activeMillis");
        if(saved!=null && project!=null && project.id().equals(dev.cloudflight.HubCloudApi.text(saved,"projectId","")))
            priorMillis=Math.max(priorMillis,dev.cloudflight.HubCloudApi.number(saved,"activeMillis",0));
        run.usageClock.restore(priorMillis);
        run.journal=new GhastBuildJournal(BuildProjects.journalBase(base));
        try {
            int restored=run.plan.zoned()?run.resumeLayer:run.cells.deferred.recoverFrontier(run.resumeLayer,run.resumeHeight);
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
            run.configureDriving();
            GhastPacketTrace.install();
            run.activate();
            run.beginCheckpointWork();
            BuildAutoResume.started();
            run.recordLocal("started",Map.of("projection",run.plan.fingerprint(),"mount",run.mountId.toString(),"position",position(),
                "equipment",equipment,"reach",MC.player.blockInteractionRange(),"inventory",GhastInventory.snapshot(),"clientVersion",
                FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString(),"mountState",run.mountState()));
            run.recordLocal("printer_mode",Map.of("continuous",run.motion.continuous,"protocol",run.motion.continuous?"V3":"native"));
            MinecraftCompat.setScreen(MC,null);
            checkpoint();
        }catch(Exception | LinkageError failure){
            running=true;
            pause("启动失败 · "+FlightClient.message(failure));
            throw failure;
        }
    }
    void restoreCheckpoint(JsonObject saved,Path directory,GhastDeferredWork inline,boolean repair)throws Exception {
        boolean pending=saved!=null && dev.cloudflight.HubCloudApi.flag(saved,"unresolvedOrder");
        var current=BuildProjects.running();if(current==null)current=BuildProjects.selected();
        boolean edited=saved!=null && current!=null && !current.sameMaterials(saved);
        if(edited){
            if(pending || current.unresolvedOrder())throw new IllegalStateException("原单材料规则发生变化，请先恢复原规则核对取货");
            if(repair || !saved.has("zoning") || current.type()!=BuildProjectData.Type.BUILDING)saved=null;
        }
        if(saved!=null && (!repair || pending))savedZoning=BuildZoneCheckpoint.read(saved);
        rescan();
        if(current!=null && current.type()==BuildProjectData.Type.BUILDING && BuildProjects.data()!=null){
            var cloud=FlightClient.instance().warehouse();
            stock.returns=BuildReturns.restore(current.scope(),cloud.owner(),saved==null?null:saved.getAsJsonObject("buildReturns"),GhastInventory.counts(false));
        }
        if(saved==null)return;
        String projection=dev.cloudflight.HubCloudApi.text(saved,"projection","");
        if(savedZoning!=null && !plan.fingerprint().equals(projection))throw BuildZoneCheckpoint.invalid("投影来源、位置或变换已改变");
        explicitRepair=repair||dev.cloudflight.HubCloudApi.flag(saved,"repairMode");
        boolean atWork=saved.has("layer")&&!Set.of("scan","preflight").contains(dev.cloudflight.HubCloudApi.text(saved,"phase",""));
        if(!plan.zoned() && (!repair || pending)){
            if(saved.has("mainLayer"))resumeLayer=saved.get("mainLayer").getAsInt();else if(atWork)resumeLayer=saved.get("layer").getAsInt();
            if(saved.has("workingHeight")){resumeHeight=saved.get("workingHeight").getAsDouble();if(!Double.isFinite(resumeHeight))throw new IllegalStateException("施工高度记录无效");}
            if(!saved.has("deferredWork") && atWork)cells.deferred.completed(saved.get("layer").getAsInt()-1);
        }
        if((!plan.zoned() && (!repair || pending) || savedZoning!=null) && saved.has("deferredWork"))
            cells.deferred=inline!=null?inline:GhastBuildJournal.readLedger(directory,saved.getAsJsonObject("deferredWork"));
        if(edited && savedZoning!=null && !savedZoning.indexPending())
            new BuildMaterialResume(current,saved,savedZoning,cells.deferred).begin(plan);
        if(saved.has("replacementCells"))for(var value:saved.getAsJsonArray("replacementCells"))cells.replacements.add(BlockPos.of(value.getAsLong()));
        if(saved.has("materialShortages"))for(var value:saved.getAsJsonArray("materialShortages"))cells.materialShortages.add(BlockPos.of(value.getAsLong()));
        if(savedZoning!=null){layer=savedZoning.layer();confirmed=verifiedBlocks=savedZoning.verified();}
        if(!pending)return;
        if(!plan.fingerprint().equals(projection)||!mountId.toString().equals(dev.cloudflight.HubCloudApi.text(saved,"mount","")))
            throw new IllegalStateException("上一工程有未决订单，需要先回原投影和乐魂核对");
        stock.supply=GhastSupply.recover(saved.getAsJsonObject("supply"));reconciling=true;
        stock.supply.returns=stock.returns;
        if(saved.has("supplyAnchor")){
            var anchor=saved.getAsJsonObject("supplyAnchor");var pos=anchor.getAsJsonArray("position");
            double x=pos.get(0).getAsDouble(),y=pos.get(1).getAsDouble(),z=pos.get(2).getAsDouble();
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))throw new IllegalStateException("补货工位记录无效");
            stock.supplyPosition=new Vec3(x,y,z);stock.supplyLayer=anchor.get("layer").getAsInt();
        }
    }
    void beginCheckpointWork(){
        if(reconciling){
            layer=stock.supplyPosition!=null?stock.supplyLayer:resumeLayer==Integer.MIN_VALUE?layer:resumeLayer;
            resumeOriginalSupply();
        }else transition("scan","核算投影与现场");
    }
    private void resume() throws Exception {
        if(MC.player==null || MC.getConnection()!=connection || !plan.current())throw new IllegalStateException("世界或投影变化，需结束旧任务后重新核算");
        var equipment=GhastEquipment.read(MC.player);
        if(!equipment.harness() || !equipment.chest() || !mountId.equals(equipment.mount()))throw new IllegalStateException("请回到绑定乐魂并核对装备");
        observeMount();
        resumeLayer=layer;if(workHeightKnown)resumeHeight=motion.workY;
        motion.repairTarget=null;motion.repairSearch=null;motion.blockedDeparture=null;motion.rejectedHeadings.clear();motion.liftingDeparture=false;motion.liftedDepartureTarget=null;
        printer=new GhastPrinter();configureDriving();continuousFailures=0;cells.clearBatchExecution();
        printerPermitted=false;GhastPacketTrace.generation();GhastPacketTrace.install();activate();
        String next=stock.supply!=null && stock.supply.pending()?"supply":"scan";
        if(next.equals("supply"))resumeOriginalSupply();
        else {stock.supply=null;stock.supplyPosition=null;rescan();transition("scan","恢复前重新核算全局材料与现场");}
        MinecraftCompat.setScreen(MC,null);recordLocal("resumed",Map.of("next",next));BuildAutoResume.started();
    }
    private void resumeOriginalSupply(){
        reconciling=true;stock.supply.resumeOriginal();
        var project=BuildProjects.selected();
        if(project!=null)stock.supply.restorePickup(project,BuildProjects.projectRoot(project));
        stock.back("supply");
    }
    public static boolean pauseAfterBatch(){return running && instance!=null && instance.pauseAfterBatch;}
    public static void togglePauseAfterBatch(){
        if(!running || instance==null)return;
        instance.pauseAfterBatch=!instance.pauseAfterBatch;
        record("batch_pause_requested",Map.of("enabled",instance.pauseAfterBatch,"layer",instance.layer));
    }
    boolean pauseAtBatchEnd(){
        if(!pauseAfterBatch)return false;
        pause("本批施工已结束，按预约暂停");return true;
    }
    public static void pause(String reason){pause(reason,false);}
    static void pause(String reason,boolean recoverable) {
        if(instance==null || !running){if(reason.equals("玩家按下停止"))BuildAutoResume.cancelWaiting();return;}
        var run=instance;run.pauseAfterBatch=false;run.beforePause=run.phase();
        boolean cancellingMerge=run.stock.inventory.merging();
        if(cancellingMerge)recoverable=false;
        run.recordUsage(run.phase(),false);
        String step=run.status;
        if(run.retryingLayer&&!run.cells.current.isEmpty()){
            String layers=run.cells.current.keySet().stream().map(BlockPos::getY).distinct().sorted().map(y->"Y"+y).collect(java.util.stream.Collectors.joining("/"));
            step="补放 "+layers+"，剩 "+run.cells.current.size()+" 格 · "+step;
        }
        var stop=BuildFeedback.stopped(run.phase(),step,reason,run.layer,run.stock.supply!=null && run.stock.supply.pending());
        var cleanup=new ArrayList<String>();run.printerPermitted=false;
        if(cancellingMerge)run.cancelInventory(cleanup);
        running=false;run.moveState("paused",reason);run.status=reason;
        try{if(recoverable)BuildAutoResume.transientPause(reason,run.mapSession.confirmed(run.confirmed));else BuildAutoResume.paused(reason);}catch(Throwable e){cleanup.add("保存自动续建状态："+FlightClient.message(e));}
        try{run.flight.release();}catch(Throwable e){cleanup.add("释放移动输入："+FlightClient.message(e));}
        if(!cancellingMerge)run.cancelInventory(cleanup);
        String mergeNotice=run.stock.inventory.mergeNotice();
        if(!mergeNotice.isEmpty()){run.status+=" · "+mergeNotice;cleanup.add(mergeNotice);}
        try{if(run.printer!=null)run.closePrinter();}catch(Throwable e){cleanup.add("恢复打印设置："+FlightClient.message(e));}
        try{FlightClient.instance().warehouse().buildingStopped();}catch(Throwable e){cleanup.add("停止云仓本地等待："+FlightClient.message(e));}
        stop=stop.withCleanup(cleanup);
        if(!cleanup.isEmpty())run.status+=" · 停止操作仍需核对，详见诊断";
        BuildProjects.interrupted(stop);
        run.publishProgress();
        var details=Map.of("reason",reason,"from",run.beforePause,"layer",run.layer,"interruption",stop,"cleanupFailures",cleanup);
        if(stop.advice().manual()&&BuildFeedback.zoneQuotaPause(reason))run.recordLocal("paused",details);
        else run.faultEvent(recoverable?LOCAL_RECOVER:FATAL_PAUSE,"paused",details);
        report(stop.advice().title()+" · "+BuildFeedback.phaseName(stop.phase())+" · "+reason+"\n"+stop.advice().next());
        if(!cleanup.isEmpty())report("停止时有操作尚未确认 · "+String.join("；",cleanup)+"。请保留现场并复制诊断。");
        checkpoint();run.journal.flush();
        if(!BuildProjects.warning().isEmpty())report(BuildProjects.warning()+"。工程索引尚未保存，请保留原文件并检查磁盘空间与权限。");
        if(!run.journal.failure().isEmpty())report("施工记录保存失败 · "+run.journal.failure()+"。请保留原文件并检查磁盘空间。");
        var project=BuildProjects.running();if(project!=null)BuildProjects.requestHistory(project.id(),true);
    }
    private void cancelInventory(List<String> cleanup){
        try{stock.inventory.cancel();}catch(Throwable failure){cleanup.add("停止背包操作："+FlightClient.message(failure));}
    }
    /** Local history plus the short HUD notice. No server chat message is sent. */
    public static void report(String message){
        FlightClient.instance().notifyUser(message.replace('\n',' '));
        if(MC.player!=null)MinecraftCompat.chat(MC).addClientSystemMessage(net.minecraft.network.chat.Component.literal("[自动建造] "+message));
    }
    public static void warning(String message){
        var run=instance;long now=BuildTime.now();
        if(!running || run==null || now-run.warningAt<30000)return;
        run.warningAt=now;run.faultEvent(LOCAL_RECOVER,"retry_notice",Map.of("message",message));
        report(message+"。正在按既有间隔重试，可按 Esc 暂停。");
    }
    public static void finishPaused() {
        if(running)pause("已结束本次任务");
        if(instance!=null && instance.stock.supply!=null && instance.stock.supply.pending())throw new IllegalStateException("有未结清订单，请先在原乐魂背上核对");
        if(instance!=null)instance.journal.close();instance=null;
    }
    HappyGhast mount() {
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
        if(!running || GhastPacketTrace.overflowed())return false;
        var run=instance;if(run==null)return false;
        // EMT also asks from Netty to reset its packet clock. World/entity reads belong to the client thread.
        if(!MC.isSameThread())return run.printerPermitted;
        if(!run.chunkWait.isEmpty())return false;
        if(!(run.machine.prints(run.motion.effectiveContinuous(),run.stock.supply!=null&&run.stock.supply.pending()) || run.phase().equals("strip")&&run.mapSession.printing()&&(run.stock.supply==null||!run.stock.supply.pending())) || MC.player==null || MC.level==null || MC.getConnection()!=run.connection)return false;
        if(run.motion.continuous && run.phase().equals("cruise") && !GhastFlight.printHeight(run.mount().getY(),run.motion.workY))return false;
        var equipment=GhastEquipment.read(MC.player);
        return MinecraftCompat.screen(MC)==null
            && !run.stock.inventory.active() && !run.stock.inventory.merging() && run.plan.current() && run.mountId.equals(equipment.mount())
            && (equipment.driver() || equipment.onBack());
    }
    public static String remoteState(){var run=instance;return run==null?"":System.identityHashCode(run)+"|"+running+"|"+BuildAutoResume.waiting();}
    /** Read on the client thread. Only confirmed world outcomes contribute to block progress. */
    public static com.google.gson.JsonObject remoteStatus(){
        var result=new com.google.gson.JsonObject();var run=instance;if(run==null)return result;
        var project=BuildProjects.running();if(project==null)return result;
        long remaining=run.remainingBlocks();
        long total=run.totalTargets,retained=run.cells.deferred.failures();
        var map=run.mapSession.progress();if(map!=null){total=map.total();remaining=map.remaining();retained=map.retained();}
        if(!run.plan.done()||total==0){total=Math.max(total,project.confirmed()+project.remaining());remaining=project.remaining();}
        boolean recovering=BuildAutoResume.waiting();
        result.addProperty("projectId",project.id());result.addProperty("phase",run.phase());result.addProperty("active",running||recovering);
        result.addProperty("status",recovering?BuildAutoResume.status():run.status);result.addProperty("runId",run.journal.directory().getFileName().toString());
        result.addProperty("total",total);result.addProperty("remaining",Math.min(total,Math.max(remaining,retained)));result.addProperty("retained",retained);
        var zoning=run.zoning();
        result.addProperty("layer",zoning==null?run.layer:zoning.layer());
        if(zoning!=null){
            result.addProperty("activeZone",zoning.active()==null?"":zoning.active().key());
            result.addProperty("zoneIndex",zoneIndex(zoning));result.addProperty("zoneTotal",zoning.order().size());
            result.addProperty("unverifiedZones",zoning.unverified());result.addProperty("zonePass",zoning.pass().name());
        }
        String activity="build",work="";
        if(recovering)activity="recover";
        else if(run.stock.supply!=null&&(run.phase().equals("supply")||run.phase().equals("preflight"))){activity=run.stock.supply.activity();work=run.stock.supply.activityProgress();}
        else if(Set.of("scan","projection","verify").contains(run.phase())){activity="scan";work=run.plan.activityProgress();}
        else if(Set.of("fly","cruise","strip","back","arm","settle","recover_flight","zone_transit").contains(run.phase())){
            activity="travel";
            // Whole blocks ignore normal hovering jitter. Route position advances during long transfers.
            var mount=run.observedMount;
            work=run.layer+"|"+run.motion.stop+"|"+(mount==null?"":net.minecraft.core.BlockPos.containing(mount.position()));
        }
        else if(run.stock.inventory.active()){activity="inventory";work=run.stock.inventory.step();}
        result.addProperty("activity",activity);
        try{result.addProperty("activityProgress",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(work.getBytes(java.nio.charset.StandardCharsets.UTF_8))));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        var stop=BuildProjects.data().interruption(project.id());
        boolean failure=!running&&!recovering&&!BuildAutoResume.noticeSuppressed(project.id())&&run.phase().equals("paused")&&stop!=null&&!stop.advice().manual();
        result.addProperty("majorFailure",failure);
        if(failure)stop.addFailureDetails(result,zoning==null?"":zoneLocation(zoning));
        return result;
    }
    public static boolean stripActive(){return running&&instance!=null&&instance.mapArt();}
    public static boolean continuousPrinting(){return running && instance!=null && instance.motion.continuous;}
    public static boolean stationaryPrinting(){return running && instance!=null && instance.phase().equals("print");}
    private static final int GUIDANCE_POINTS=10;
    private static void addGuidancePoint(List<Vec3> points,Vec3 p){
        if(p!=null && points.size()<GUIDANCE_POINTS && (points.isEmpty() || p.distanceToSqr(points.getLast())>1e-8))points.add(p);
    }
    private List<Vec3> guidanceWaypoints(String phase){
        boolean moving=phase.equals("cruise") || phase.equals("fly") || phase.equals("strip") && mapSession.travelling();
        boolean parked=phase.equals("print") || phase.equals("settle");
        if(!(moving||parked) || cells.current.isEmpty() || motion.repairTarget!=null)return List.of();
        var points=new ArrayList<Vec3>(GUIDANCE_POINTS);
        if(moving){
            addGuidancePoint(points,flight.activeWaypoint());
            addGuidancePoint(points,flight.goal());
            for(var p:flight.queuedWaypoints()){addGuidancePoint(points,p);if(points.size()==GUIDANCE_POINTS)break;}
        }
        if(motion.workRoute==null || retryingLayer || finishingLayer || mapArt() || points.size()==GUIDANCE_POINTS)return points;
        var position=observedMount.position();var offset=MC.player.getEyePosition().subtract(position);
        var last=points.isEmpty()?position:points.getLast();
        for(int i=Math.max(0,motion.stop);i<motion.route.size() && points.size()<GUIDANCE_POINTS;i++){
            double level=motion.legHeight(i);
            if(motion.workRoute.sweeping && Math.abs(last.y-level)>.2)addGuidancePoint(points,new Vec3(last.x,level,last.z));
            var p=motion.route.get(i);last=new Vec3(p.x()-offset.x,level,p.z()-offset.z);addGuidancePoint(points,last);
        }
        return points;
    }
    static void drawGuidance(Minecraft mc){
        var run=instance;
        if(!running||run==null||mc.level==null||mc.player==null||mc.getConnection()!=run.connection||run.stock.inventory.active())return;
        String phase=run.phase();
        var waypoints=run.observedMount!=null&&mc.player.getVehicle()==run.observedMount?run.guidanceWaypoints(phase):List.<Vec3>of();
        var block=run.motion.repairTarget!=null?run.motion.repairTarget:run.motion.retryTarget;
        if(block!=null && (!run.cells.current.containsKey(block) || !(phase.equals("cruise") || phase.equals("fly") || phase.equals("print")
                || phase.equals("settle") || phase.equals("strip") && run.mapSession.travelling())))block=null;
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
        if(!running || run==null || run.observedMount==null || run.stock.inventory.active() || MC.player==null
                || MC.player.getVehicle()!=run.observedMount || MC.getConnection()!=run.connection)return null;
        return run.phase().equals("cruise") || run.phase().equals("fly") || run.phase().equals("settle") || run.phase().equals("zone_transit")
            ?run.flight.cameraMotion(run.observedMount.getDeltaMovement()):null;
    }
    public static boolean nativePlacement(BlockPos pos,BlockState state) {
        return GhastPlacement.nativeItem(state) || GhastPlacement.support(state)!=null && MC!=null && (!MC.isSameThread()
                || MC.level!=null && GhastPlacement.supportAt(MC.level,pos,state)!=null)
            || GhastPrinter.requiresLook(state) || instance!=null
            && (instance.cells.nativePlacement.contains(pos) || instance.cells.nativePlacementStates.contains(state));
    }
    public static boolean contains(BlockPos p) {
        var run=instance;
        if(!running || run==null || !run.onPass(p))return false;
        if(run.plan.zoned()){
            var zone=run.activeZone;
            if(zone==null || !zone.contains(p) || MC.isSameThread() && !MC.level.hasChunkAt(p))return false;
        }
        if(run.phase().equals("cruise") && run.priorityTarget!=null && !p.equals(run.priorityTarget) && (!MC.isSameThread() || !run.freshIntent(run.priorityTarget)))return false;
        var wanted=run.targetAt(p);
        if(wanted!=null && MC.isSameThread()){
            var actual=MC.level.getBlockState(p);
            if(run.plan.matchesAt(p,wanted,actual) || !run.motion.allowsPlacementMotion(p,actual))return false;
            var kind=GhastBlockInteraction.difference(wanted,actual);
            if(!run.mapArt() && (kind==GhastBlockInteraction.Kind.CONTEXT || kind==GhastBlockInteraction.Kind.FLUID))return false;
            if(kind==GhastBlockInteraction.Kind.USE && run.executor.ownsAdjustment(wanted,actual))return false;
        }
        if(wanted!=null && MC.isSameThread() && !run.mapSession.allowed(p,wanted,run.phase().equals("strip")))return false;
        return wanted!=null && (!MC.isSameThread() || run.placeable(p,wanted));
    }
    BlockState targetAt(BlockPos p) {
        return cells.current.get(p);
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
    boolean hasSelectedBatch(){return visibleBatch!=null && visibleBatch!=WAITING_FOR_BATCH;}
    boolean onPass(BlockPos p){
        if(visibleBatch==WAITING_FOR_BATCH)return false;
        var work=motion.workRoute;int leg=motion.activeLeg;
        if(visibleBatch==null || work==null || leg<0 || !work.sweeping)return true;
        return p.equals(liveTarget) || work.owner(p)<=leg;
    }
    boolean placeable(BlockPos p,BlockState wanted) {
        return MC.level.hasChunkAt(p) && !plan.obstructed(p) && !cells.deferredPlacement.contains(p)
            && plan.manualPlacementReason(p,wanted,MC.level.getBlockState(p))==null && GhastProjectionPlan.canWork(MC.level,p,wanted);
    }
    public static boolean checkingNativePlacement(BlockPos p){
        var run=instance;
        return running && run!=null && MC.isSameThread() && run.phase().equals("print") && !run.mapArt()
            && run.cells.current.containsKey(p) && run.cells.nativePlacement.contains(p) && !run.freshIntent(p);
    }
    public static void unavailableInteraction(BlockPos p,BlockState wanted,BlockState actual,String reason){
        var run=instance;
        if(!running || run==null || !MC.isSameThread() || !run.phase().equals("print") || run.mapArt()
                || run.cells.current.get(p)!=wanted || run.freshIntent(p) || MC.level.getBlockState(p)!=actual
                || MC.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(p))>=Math.pow(MC.player.blockInteractionRange()-.35,2))return;
        run.deferUnchanged(p,reason);
    }
    public static void observeWorkItems(BlockPos pos,BlockState actual,Item[] items) {
        var run=instance;if(!permits() || run==null || run.targetAt(pos)==null)return;
        var next=GhastWorkMaterials.observe(actual,items);var previous=run.cells.workMaterials.put(pos.immutable(),next);
        if(!next.equals(previous))record("printer_work_materials",Map.of("position",pos.toShortString(),"actual",actual.toString(),
            "items",next.items().stream().map(i->net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).toString()).toList()));
    }
    /** EMT can swap several hotbar stacks in one tick. Finish the last placement of one material before switching. */
    public static boolean waitingForMaterialSwitch(BlockState actual,Item[] items){
        if(mergingInventory())return true;
        var run=instance;
        if(!running || run==null || !run.hasSelectedBatch() || run.lastMaterialTarget==null || !actual.canBeReplaced()
                || !run.cells.pendingEvidence.contains(run.lastMaterialTarget) || !run.freshIntent(run.lastMaterialTarget)
                || items==null || items.length==0)return false;
        for(var item:items)if(!(item instanceof BlockItem) || item==run.lastPrintMaterial)return false;
        return true;
    }
    java.util.stream.Stream<Map.Entry<BlockPos,BlockState>> nearby(Vec3 eye,Vec3 destination,double reach){
        if(motion.workRoute==null)return cells.current.entrySet().stream();
        var nearbyCells=new LinkedHashSet<>(motion.workRoute.near(eye.x,eye.z,reach));
        if(destination!=null)nearbyCells.addAll(motion.workRoute.near(destination.x,destination.z,reach));
        nearbyCells.addAll(cells.missed);if(liveTarget!=null)nearbyCells.add(liveTarget);
        return nearbyCells.stream().filter(cells.current::containsKey).filter(this::onPass).map(p->Map.entry(p,cells.current.get(p)));
    }
    void deferPlacement(BlockPos p,String reason) {
        deferCell(p,reason,false);
    }
    void deferUnchanged(BlockPos p,String reason){deferCell(p,reason,true);}
    private void deferCell(BlockPos p,String reason,boolean unchanged){
        var wanted=cells.current.get(p);if(wanted==null || mapSession.retain(p,reason))return;
        boolean first=unchanged?cells.deferUnchanged(p,wanted,reason,retryingLayer):cells.deferCell(p,wanted,reason,retryingLayer);
        if(hasSelectedBatch())printer.refreshProjection(p);
        if(first)faultEvent(CELL_DEFER,"placement_deferred",Map.of("position",p.toShortString(),"layer",layer,"reason",reason,"final",retryingLayer));
    }
    void advanceLayer(int next) {
        cells.advanceLayer(next);layer=next;layerStarted=true;workHeightKnown=false;enteringLayer=finishingLayer=false;stock.routeRefill=stock.layerMaterialsChecked=false;
        newBatch();confirmationWaits=0;motion.resetWorkRoute();
    }
    long remainingBlocks(){
        return plan.zoned()?Math.max(0,totalTargets-confirmed):cells.targets.values().stream().mapToLong(Map::size).sum();
    }
    private void activate(){
        var project=BuildProjects.selected();
        debug=project!=null && BuildProjects.data().buildDebug(project.scope())?new BuildDebugTrace(journal):null;
        lastMaterialTarget=null;lastPrintMaterial=null;
        resetZonePolicy();
        visibleBatch=mapArt()?null:WAITING_FOR_BATCH;
        running=true;
        if(visibleBatch!=null)printer.refreshProjection();
    }
    void resetZonePolicy(){
        var project=BuildProjects.running();
        zonePolicy=project==null?BuildProjectData.ZonePolicy.DEFAULT:BuildProjects.zonePolicy(project.id());
        zoneRunQuota=zonePolicy.runQuota();sessionCompletedZones=sessionCompletedLayers=0;layerHadWork=false;
    }
    int completedUnits(){return zonePolicy.buildByLayers()?sessionCompletedLayers:sessionCompletedZones;}
    void flushProgress(){journal.flush();checkPersistence();}
    void zoneCompletionSaved(){
        flushProgress();
        sessionCompletedZones++;zoneCompletedAt=ticks;stable=0;
    }
    void showBatch(Map<BlockPos,BlockState> selected){
        if(visibleBatch!=selected){visibleBatch=selected;printer.refreshProjection();}
    }
    private void closePrinter(){
        try{executor.stopMining();showBatch(null);}finally{printer.close();}
    }
    boolean newBatch(){
        flightRecoveryWaits=continuousFailures=0;
        if(motion.continuous && motion.stationaryFallback && motion.fallbackProgress){
            motion.stationaryFallback=false;
            faultEvent(LOCAL_RECOVER,"cruise_restored",Map.of("layer",layer,"confirmed",confirmed));
            return true;
        }
        return false;
    }
    public static void record(String type,Map<String,?> data) {
        var run=instance;if(run==null||run.journal==null)return;
        if(type.equals("place_packet")){
            long now=BuildTime.now();run.lastPlace=now;
            if(!run.mapSession.samplePacket(now))return;
        }
        run.journal.event(type,data);
    }
    void recordLocal(String type,Map<String,?> data){journal.event(type,data);}
    void faultEvent(BuildFaultLevel level,String type,Map<String,?> data){
        var fields=new LinkedHashMap<String,Object>(data);fields.put("faultLevel",level.name());fields.put("phase",phase());
        journal.event(type,fields);
    }
    private void recordUsage(String next,boolean active){
        for(var interval:usageClock.update(next,active,java.time.Instant.now(),System.nanoTime()))recordLocal("usage_interval",interval);
    }
    private void publishProgress() {
        String part=stock.supply!=null && (phase().equals("supply") || phase().equals("preflight"))?stock.supply.step()
            :stock.inventory.active()?stock.inventory.step():"";
        String step=phase()+"|"+part+"|"+layer+"|"+motion.stop;
        if(retryingLayer)step+="|"+String.valueOf(motion.repairTarget!=null?motion.repairTarget:motion.retryTarget);
        long now=BuildTime.now();
        if(!step.equals(progressStep)) {
            progressStep=step;progressStarted=now;
            recordLocal("step_started",Map.of("phase",phase(),"step",part,"layer",layer,"stop",motion.stop,"detail",status));
        }
        long seconds=Math.max(0,(now-progressStarted)/1000);
        String elapsed=seconds<60?seconds+" 秒":seconds/60+" 分 "+seconds%60+" 秒";
        long remaining=remainingBlocks();
        String place="Y"+layer+(motion.route.isEmpty()?"":" · "+(motion.effectiveContinuous()?"路线点 ":"工位 ")+Math.min(motion.stop,motion.route.size())+"/"+motion.route.size());
        if(retryingLayer){
            String ys=cells.current.keySet().stream().map(BlockPos::getY).distinct().sorted().map(y->"Y"+y).collect(java.util.stream.Collectors.joining("/"));
            place="主施工 Y"+layer+(ys.isEmpty()?" · 补放核对":" · 补放 "+ys);
        }
        String counts=phase().equals("verify")?(plan.zoned()?"正在核对分区实收与遗留账本":"正在逐格回查整座建筑"):!plan.done()?"材料及剩余数量核算中"
            :place+(retryingLayer?" · 补放剩 ":" · 本层剩 ")+(cells.current.size()+cells.nextBatch.size())
                +(cells.nextBatch.isEmpty()?"":" · 本批剩 "+cells.current.size())+" · 总剩 "+remaining+" 格";
        var map=mapSession.progress();if(map!=null){remaining=map.remaining();counts=map.location()+" · 全图剩 "+remaining+" 格 · 遗留 "+map.retained()+" 格";}
        else if(zoning()!=null){
            var zoning=zoning();long far=zoning.unverified()-(zoning.active()!=null&&zoning.pass()!=GhastProjectionPlan.ZonePass.RETRY?1:0);
            long counted=savedZoning!=null?savedZoning.verified():confirmed;
            counts=zoneLocation(zoning)+" · 已确认 "+counted+" 格 · "+(zoneScanned?"本区待施工 "+(cells.current.size()+cells.nextBatch.size())+" 格":"本区待施工：待到场核对")
                +" · 远区待核对 "+far+" 层区"+(zoning.startLayer()==null?"":" · 范围 Y"+zoning.startLayer()+" 及以上");
        }
        else if(phase().equals("complete"))remaining=Math.max(remaining,cells.deferred.failures());
        else if(phase().equals("verify")&&plan.done())remaining=plan.targets().values().stream().mapToLong(Map::size).sum();
        var lines=new ArrayList<>(List.of("累计运行 · "+BuildProjectHistory.duration(usageClock.activeMillis()),
            BuildFeedback.progress(totalTargets,remaining),"当前 · "+status+" · "+elapsed,counts));
        if(plan.zoned()&&zoneRunQuota>0)lines.add("本轮 "+completedUnits()+"/"+zoneRunQuota+(zonePolicy.buildByLayers()?" 层":" 区"));
        if(map==null && (plan.zoned()||cells.deferred.failures()>0||retainedEntities>0))lines.add(retainedText());
        if(!mapArt()&&motion.workRoute!=null&&!cells.current.isEmpty()&&!phase().equals("complete")&&!phase().equals("verify")){
            if(ticks-etaTick>=20){
                etaTick=ticks;etaSeconds=motion.remainingSeconds();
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
    private boolean previouslyChecked(BlockPos pos,BuildZoneGrid.ZoneId zone){
        return zonePass!=null && savedZoning==null && pos.getY()>=plan.scopeStart()
            && (pos.getY()<layer || pos.getY()==layer&&completedZones.contains(zone));
    }
    void reviewChecked(BlockPos pos,BuildZoneGrid.ZoneId zone,BlockState wanted){
        if(previouslyChecked(pos,zone)&&plan.loaded(pos))
            checkedEcho(pos,wanted,MC.level.getBlockState(pos));
    }
    private void checkedEcho(BlockPos pos,BlockState wanted,BlockState actual){
        if(wanted.isAir()||cells.deferred.recorded(pos)&&!cells.deferred.changedAfterCheck(pos))return;
        if(plan.matchesAt(pos,wanted,actual)){
            if(cells.deferred.changedAfterCheck(pos)){cells.deferred.resolved(pos);verifiedBlocks++;confirmed++;}
        }else if(!cells.deferred.recorded(pos)){
            cells.deferred.unverified(pos,wanted.toString(),"已核对区域收到不同方块状态，保留待复核");
            verifiedBlocks--;confirmed--;
        }
    }
    public static void chunkSnapshot(int x,int z){
        var run=instance;if(!running||run==null||MC.level==null||run.plan==null||!MC.level.getChunkSource().hasChunk(x,z))return;
        run.motion.sceneChanged(x,z);
        if(run.mapSession.chunk(x,z))return;
        if(run.plan.zoned()&&run.plan.done()&&run.zonePass!=null&&run.savedZoning==null)
            run.plan.reviewChunk(x,z,run.completedZones.contains(BuildZoneGrid.ZoneId.of(x<<4,z<<4))?run.layer:run.layer-1,run::reviewChecked);
        for(var pos:run.plan.chunkTargets(x,z))blockEcho(pos,MC.level.getBlockState(pos));
        if(!run.plan.done())for(var pos:run.plan.requiredEchoes(x,z))blockEcho(pos,MC.level.getBlockState(pos));
    }
    public static void inventoryReceipt(Object packet){
        if(!running || instance==null)return;
        if(packet instanceof net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket content)GhastInventory.acknowledge(content.containerId(),content.stateId());
        else if(packet instanceof net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket slot)GhastInventory.acknowledge(slot.getContainerId(),slot.getStateId());
        instance.stock.inventory.mergeReceipt(packet);
    }
    public static void blockEcho(BlockPos p,BlockState state) {
        if(!running || instance==null)return;
        var run=instance;
        run.motion.sceneChanged(p.getX()>>4,p.getZ()>>4);
        if(run.mapSession.echo(p,state))return;
        if(run.plan.zoned() && (!run.zoneScanned || !run.plan.zoneObserved(p))){
            if(run.plan.done() && run.previouslyChecked(p,BuildZoneGrid.ZoneId.of(p)) && run.plan.contains(p))
                run.checkedEcho(p,run.plan.indexedState(p),state);
            return;
        }
        if(!run.plan.done()){
            if(run.plan.contains(p))run.cells.echoed.put(p.immutable(),state);
            return;
        }
        var expected=run.plan.wantedAt(p);
        if(expected==null){
            if(run.cells.pendingEvidence.remove(p))run.cells.echoed.put(p.immutable(),state);
            return;
        }
        var layer=run.plan.targets().get(p.getY());
        boolean matches=run.plan.matchesAt(p,expected,state);
        if(run.plan.materialStateChanged(p,state)&&MC.level.hasChunkAt(p)&&MC.level.getBlockState(p)==state){
            run.plan.materialObserved(p,state,matches?Map.of():run.stock.layerDemand(Map.of(p,expected)));run.materialDisplayTick=Long.MIN_VALUE;
        }
        var receipt=run.cells.receive(p,expected,state,matches);
        if(run.cells.observeProtocolReceipt(p,expected,state,matches,2))
            record("printer_protocol_rejected",Map.of("position",p.toShortString(),"wanted",expected.toString(),
                "actual",state.toString(),"attempt",run.cells.placeAttempts.get(p)));
        if(receipt.expected()){
            // A matching server update can precede the release of the local trapdoor prediction.
            // Keep duplicate clicks suppressed until prune sees both states agree or the receipt window expires.
            if(matches && receipt.timed() && expected.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock
                    && run.cells.current.containsKey(p) && GhastBuildTools.toggleOnly(expected,MC.level.getBlockState(p)))
                run.cells.intentTick.put(p.immutable(),run.ticks);
            if(receipt.advanced())run.lastProgress=run.ticks;
            if(receipt.repeatedFailure()){
                run.deferUnchanged(p,"两次原生放置得到相同错误状态 · "+GhastBlockInteraction.outstanding(expected,state));return;
            }
            if(matches && receipt.timed() && run.phase().equals("cruise"))run.motion.observePlacement(expected.getBlock().asItem());
            if(matches && !run.cells.current.containsKey(p) && run.cells.confirmCell(p))run.confirmProgress(1);
            if(!matches && run.layerStarted && (p.getY()==run.layer || run.plan.zoned()&&run.retryingLayer) && !run.cells.current.containsKey(p)){
                run.reopenCell(p,expected);
            }
        }
        boolean matchedAtScan=layer==null||!layer.containsKey(p);
        if(matchedAtScan&&!matches){
            run.plan.markNeeded(p,expected);layer=run.plan.targets().get(p.getY());
        }
        if(layer!=null && layer.containsKey(p)) {
            if(matches && !run.cells.current.containsKey(p) && !run.cells.targets.getOrDefault(p.getY(),Map.of()).containsKey(p))return;
            run.cells.echoed.put(p.immutable(),state);
            record("server_block",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString()));
            var wanted=layer.get(p);
            if(!matches && GhastProjectionPlan.requiresRepair(wanted,state))run.cells.replacements.add(p.immutable());
            if(!matches && run.cells.restoreMissing(p,wanted)){
                if(run.layerStarted && (p.getY()==run.layer || run.plan.zoned()&&run.retryingLayer&&run.cells.deferred.retryScheduled(p))
                        && (!run.cells.deferred.excluded(p) || run.plan.zoned()&&run.cells.deferred.retryScheduled(p)))run.reopenCell(p,wanted);
                if(run.plan.done() && (run.layerStarted || matchedAtScan || run.totalTargets>=0 && !run.phase().equals("scan") && !run.phase().equals("projection"))){
                    run.cells.markReplacement(p);
                }
                run.confirmed=Math.max(run.verifiedBlocks,run.confirmed-1);
                int count=run.cells.reversal(p,state,run.ticks);
                if(count>=3){
                    String reason="同一位置反复从已确认状态变回 "+state+"，等待现场条件改变";
                    if(run.cells.current.containsKey(p))run.deferUnchanged(p,reason);
                    else run.cells.deferUnchanged(p,wanted,reason,run.retryingLayer);
                }
                record("confirmed_block_changed",Map.of("position",p.toShortString(),"state",state.toString(),"wanted",layer.get(p).toString(),"activeLayer",run.layer));
            }
        }
        if(!matches && state.isAir() && run.hasSelectedBatch() && run.machine.prints(run.motion.continuous,run.stock.supply!=null)
                && run.cells.current.containsKey(p) && run.cells.replacements.contains(p)){
            run.cells.intentTick.remove(p);
            if(!run.stock.repairFunded(p,expected))run.stock.queueShortage(p);
        }
    }
    private void reopenCell(BlockPos p,BlockState wanted){
        if(hasSelectedBatch() && !cells.current.containsKey(p)){
            // Keep this load's stock reserved. A spontaneous repair may use only a genuine spare
            // and only if the existing flight still covers it.
            if(cells.nextBatch.containsKey(p))return;
            boolean along=motion.workRoute!=null && motion.workRoute.owner(p)>=Math.max(0,motion.stop-1) && motion.workRoute.owner(p)<motion.route.size();
            if(!along || !stock.repairFunded(p,wanted)){cells.reopenCell(p,wanted,false);return;}
        }
        cells.reopenCell(p,wanted,true);
        if(hasSelectedBatch())printer.refreshProjection(p);
    }
    public static void checkpoint() {
        var run=instance;if(run==null || run.journal==null)return;
        var state=new LinkedHashMap<String,Object>();
        // A pause during indexing must keep the old frontier and its original rules together.
        var savedRules=run.plan.materialEdit==null?run.plan.rules:run.plan.materialEdit.previous;
        if(!savedRules.empty())state.put("materialRules",savedRules.snapshot());
        if(run.stock.returns!=null)state.put("buildReturns",run.stock.returns.save());
        state.put("machine",run.machine.snapshot());state.put("phase",run.phase());state.put("status",run.status);state.put("projection",run.plan.fingerprint());state.put("mount",run.mountId.toString());
        var project=BuildProjects.running();if(project!=null){state.put("projectId",project.id());state.put("projectName",project.name());}
        if(run.explicitRepair)state.put("repairMode",true);
        if(!run.cells.replacements.isEmpty())state.put("replacementCells",run.cells.replacements.stream().map(BlockPos::asLong).toList());
        if(!run.cells.materialShortages.isEmpty())state.put("materialShortages",run.cells.materialShortages.stream().map(BlockPos::asLong).toList());
        var zoning=run.plan.zoned()?run.zoning():null;
        if(zoning==null && run.plan.zoned())zoning=new BuildZoneCheckpoint(run.startLayer==null?run.plan.minY():run.startLayer,
            GhastProjectionPlan.ZonePass.WORK,null,Set.of(),Set.of(),List.of(),Set.of(),0,0,run.startLayer,true);
        if(zoning!=null)state.put("zoning",zoning.fields());
        state.put("layer",zoning==null?run.layer:zoning.layer());state.put("position",position());
        state.put("activeMillis",run.usageClock.activeMillis());
        state.put("deferredWork",run.journal.ledger(run.cells.deferred));
        if(!run.mapArt()){
            state.put("retainedSummary",run.cells.deferred.retainedSummary());state.put("retainedEntities",run.retainedEntities);
        }
        int main=run.layerStarted||run.retryingLayer||run.plan.done()?run.layer:run.resumeLayer;
        if(main!=Integer.MIN_VALUE)state.put("mainLayer",main);
        if(run.workHeightKnown)state.put("workingHeight",run.motion.workY);
        else if(main==run.resumeLayer && Double.isFinite(run.resumeHeight))state.put("workingHeight",run.resumeHeight);
        if(!run.mapSession.checkpoint(state,run.journal) && run.totalTargets>=0){
            state.put("remainingBlocks",run.remainingBlocks());state.put("confirmed",run.confirmed);
        }
        if(run.phase().equals("complete"))state.put("totalTargets",run.mapSession.total(run.totalTargets));
        if(run.stock.supply!=null) {state.put("unresolvedOrder",run.stock.supply.pending());state.put("order",run.stock.supply.pendingOrder());state.put("supply",run.stock.supply.checkpoint());}
        if(run.stock.supplyPosition!=null)state.put("supplyAnchor",Map.of("position",List.of(run.stock.supplyPosition.x,run.stock.supplyPosition.y,run.stock.supplyPosition.z),"layer",run.stock.supplyLayer));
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
    static List<Double> position(){return MC.player==null?List.of():List.of(MC.player.getX(),MC.player.getY(),MC.player.getZ());}
    private void moveState(String next,String detail) {
        try {recordLocal("state_transition",machine.move(GhastBuildMachine.State.read(next),stock.supply!=null&&stock.supply.pending(),detail,java.time.Instant.now(),System.nanoTime()));}
        catch(IllegalStateException error){faultEvent(FATAL_PAUSE,"state_transition_rejected",Map.of("next",next,"reason",error.getMessage()));throw error;}
    }
    void transition(String next,String detail) {
        printerPermitted=false;priorityTarget=null;
        moveState(next,detail);recordUsage(next,running);status=detail;age=stable=0;motion.retriedLocal=false;chunkWait="";
        recordLocal("phase",Map.of("phase",next,"detail",detail,"layer",layer,"position",position()));
        if(ticks-lastCheckpointTick>=20 || next.equals("supply") || next.equals("back")){checkpoint();lastCheckpointTick=ticks;}
    }
    private void observeMount() {
        observedMount=mount();mountEntityId=observedMount.getId();mountHealth=observedMount.getHealth();mountWasHurt=false;
        if(!observedMount.isAlive() || mountHealth<=0)throw new IllegalStateException("乐魂已无生命值，不能施工");
    }
    Map<String,Object> mountState() {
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
    void checkMountHealth() {
        float health=observedMount.getHealth();
        if(mountWasHurt || observedMount.hurtTime>0 || health<mountHealth || !observedMount.isAlive() || observedMount.isRemoved()) {
            faultEvent(FATAL_PAUSE,"mount_unsafe",Map.of("previousHealth",mountHealth,"mountState",mountState(),"damageSignal",mountWasHurt));
            throw new IllegalStateException(observedMount.isRemoved()?"绑定乐魂已消失，施工已暂停":"乐魂受伤，已停止施工以免继续受损");
        }
        mountHealth=health;
    }
    void waitForChunk(String site,String detail){
        printerPermitted=false;printer.pause();flight.coast();status=detail;
        if(chunkWait.isEmpty())chunkWaitSince=age;
        if(!chunkWait.equals(site)){
            chunkWait=site;
            faultEvent(LOCAL_RECOVER,"chunk_hover_wait",Map.of("site",site,"limitTicks",200,"layer",layer,"remaining",cells.current.size()));
        }
        if(age-chunkWaitSince>=200){
            faultEvent(LOCAL_RECOVER,"chunk_hover_timeout",Map.of("site",site,"ticks",age-chunkWaitSince,"remaining",cells.current.size()));
            throw new GhastRecovery.Transient(GhastRecovery.Cause.CHUNK_UNLOADED,detail);
        }
    }
    void localTimeout(int limit,String reason,boolean remount){
        if(age<limit-20)return;
        if(motion.retriedLocal){if(age>limit+20)throw new IllegalStateException(reason);return;}
        var ghast=mount();checkMountHealth();
        flight.release();if(remount)flight.mount(ghast);
        motion.retriedLocal=true;stable=0;
        faultEvent(LOCAL_RECOVER,"local_recovery_retry",Map.of("reason",reason,"ticks",age,"mount",mountId.toString(),"remount",remount));
    }
    void checkPersistence(){
        if(!journal.failure().isEmpty())throw new IllegalStateException("施工记录写入失败 "+journal.failure());
        String warning=BuildProjects.warning();if(!warning.isEmpty())throw new IllegalStateException(warning);
    }
    void seedNativeRepairs(){
        cells.targets.values().forEach(row->row.forEach((p,state)->{
            var actual=MC.level.getBlockState(p);
            if(GhastProjectionPlan.requiresRepair(state,actual))cells.replacements.add(p.immutable());
        }));
    }
    static final class NoSupplySpace extends IllegalStateException {
        NoSupplySpace(String message){super(message);}
    }
    void configureDriving(){
        if(cells.shouldRejectAirProtocol())printer.disableProtocol();
        motion.continuous=printer.continuous() && !cells.shouldRejectAirProtocol();flight.fixedCamera(true);
    }
    boolean usesAirProtocol(BlockPos pos,BlockState wanted){
        var actual=MC.level.getBlockState(pos);
        return motion.continuous && actual.canBeReplaced() && GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.REBUILD && !nativePlacement(pos,wanted)
            && !(mapArt() && mapSession.needsMapFace(pos,wanted));
    }
    boolean canClickFrom(BlockPos pos,BlockState wanted,Vec3 eye){
        return clickTest(pos,wanted).test(eye);
    }
    java.util.function.Predicate<Vec3> clickTest(BlockPos pos,BlockState wanted){
        if(usesAirProtocol(pos,wanted))return eye->true;
        var actual=MC.level.getBlockState(pos);
        double reach=MC.player.blockInteractionRange()-.15;
        var item=GhastBuildTools.adjustmentItem(wanted,actual);
        if(!actual.canBeReplaced() || item!=null){
            if(GhastBlockInteraction.difference(wanted,actual)==GhastBlockInteraction.Kind.FLUID)
                return eye->GhastWaterlogging.click(MC.player,eye,pos,actual,item)!=null;
            if(GhastBlockInteraction.multiface(wanted) && item instanceof BlockItem block)
                return eye->GhastNativePlacement.click(MC.player,eye,pos,wanted,block,item.getDefaultInstance())!=null;
            if(item instanceof BlockItem block && item==actual.getBlock().asItem())
                return eye->executor.stackHit(eye,pos,wanted,actual,block,item.getDefaultInstance(),reach)!=null;
            return eye->executor.adjustmentHit(eye,pos,wanted,actual,reach)!=null;
        }
        var stack=stock.requiredItem(pos,wanted);
        return eye->stack.getItem() instanceof BlockItem block && GhastNativePlacement.click(MC.player,eye,pos,wanted,block,stack)!=null;
    }
    private boolean hasMatchingEcho(BlockPos pos,BlockState wanted){
        var echo=cells.echoed.get(pos);
        return echo!=null && MC.level.hasChunkAt(pos) && plan.matchesAt(pos,wanted,echo) && plan.matchesAt(pos,wanted,MC.level.getBlockState(pos));
    }
    void prune() {
        var completed=new ArrayList<BlockPos>();
        for(var pos:cells.echoed.keySet()){
            var wanted=cells.current.get(pos);
            if(wanted!=null && hasMatchingEcho(pos,wanted))completed.add(pos);
        }
        var placedItems=new LinkedHashMap<String,Long>();
        for(var p:completed)if(cells.placeAttempts.containsKey(p))placedItems.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(targetAt(p).getBlock()).toString(),1L,Long::sum);
        long placed=placedItems.values().stream().mapToLong(Long::longValue).sum();
        completed.forEach(cells::confirmCell);
        var rows=cells.targets.headMap(layer,true).entrySet().iterator();
        while(rows.hasNext()) {
            var row=rows.next();
            if(row.getValue().isEmpty()) {
                if(!plan.zoned())recordLocal("layer_completed",Map.of("layer",row.getKey(),"confirmed",confirmed+completed.size()));
                rows.remove();
            }
        }
        if(!completed.isEmpty()) {
            if(hasSelectedBatch()){
                var chunks=new HashSet<Long>();
                for(var p:completed)if(chunks.add(GhastProjectionPlan.chunkKey(p.getX()>>4,p.getZ()>>4)))printer.refreshProjection(p);
            }
            stock.supplyPlanRetries=0;
            confirmProgress(completed.size());lastProgress=ticks;routeRound=confirmationWaits=0;
            recordLocal("blocks_confirmed",Map.of("layer",layer,"positions",completed.stream().map(BlockPos::toShortString).toList(),"remaining",cells.current.size(),"total",confirmed,"placed",placed,"items",placedItems));
        }
    }
    void confirmProgress(int count){confirmed+=count;flightRecoveryWaits=continuousFailures=0;if(motion.stationaryFallback)motion.fallbackProgress=true;}
    enum Work { UNLOADED, AWAITING_ECHO, BLOCKED, NEEDS_MATERIAL, READY }
    public static Direction mapSupport(BlockPos pos){return running&&instance!=null?instance.mapSession.mapSupport(pos):null;}
    boolean freshIntent(BlockPos p){
        var tick=cells.intentTick.get(p);return tick!=null && ticks-tick<BuildCellLedger.RECEIPT_WINDOW || cells.awaitingProtocol(p,ticks);
    }
    static double cruiseSpeed(double reach,double vertical,int pending,boolean edgeBacklog){
        if(edgeBacklog)return 0;
        if(pending==0)return .34;
        double radius=LayerSweep.radius(reach,vertical,.2);
        return Math.min(.34,Math.max(.06,radius*4/pending));
    }
    static int emptyHandSlot(net.minecraft.client.player.LocalPlayer player){
        var inventory=player.getInventory();
        if(inventory.getItem(inventory.getSelectedSlot()).isEmpty())return inventory.getSelectedSlot();
        for(int hotbar=0;hotbar<9;hotbar++)if(inventory.getItem(hotbar).isEmpty())return hotbar;
        return -1;
    }
    static boolean useEmptyHand(Minecraft mc,net.minecraft.world.phys.BlockHitResult hit){
        var player=mc.player;int hotbar=emptyHandSlot(player);if(hotbar<0)return false;
        player.getInventory().setSelectedSlot(hotbar);
        if(!player.getMainHandItem().isEmpty())return false;
        // The normal UseBlockCallback records the attempt and waits for its server echo.
        return mc.gameMode.useItemOn(player,net.minecraft.world.InteractionHand.MAIN_HAND,hit).consumesAction();
    }
    void reconcileDeferred(){
        if(resumeLayer!=Integer.MIN_VALUE)cells.deferred.completed(Math.max(cells.deferred.completedThrough(),resumeLayer-1));
        for(var e:cells.deferred.entries()){
            var row=cells.targets.get(e.pos().getY());
            if(row==null || !row.containsKey(e.pos())){cells.deferred.resolved(e.pos());continue;}
            if(!e.wanted().equals(row.get(e.pos()).toString()))throw new IllegalStateException("遗留位置与工程目标不一致，请核对投影");
        }
        int reopened=cells.deferred.reopenLegacySearchFailures(e->{
            var wanted=cells.targets.get(e.pos().getY()).get(e.pos());
            return usesAirProtocol(e.pos(),wanted);
        });
        if(reopened>0)recordLocal("legacy_range_failures_reopened",Map.of("count",reopened,"layer",cells.deferred.completedThrough()-1));
        cells.targets.headMap(cells.deferred.completedThrough(),true).values().forEach(row->row.forEach((pos,state)->{
            if(!cells.deferred.recorded(pos))cells.deferred.defer(pos,state.toString(),"重新核对发现已越过楼层的缺块，保留遗留记录",true);
        }));
    }
    void complete() {
        if(stock.returnBeforeFinish())return;
        mapSession.flush(journal);
        recordUsage(phase(),false);
        var map=mapSession.progress();long failures=map==null?cells.deferred.failures():map.retained();
        boolean clean=failures==0&&retainedEntities==0;
        String completed=startLayer==null?"整座投影核对完成":"Y"+startLayer+" 及以上范围核对完成";
        flight.release();closePrinter();running=false;moveState("complete",clean?completed:"施工结束并保留遗留清单");
        status=clean?completed:map==null?"施工流程结束 · "+retainedText():"施工流程结束 · 遗留 "+failures+" 格，可在工程日志查看";
        try{BuildAutoResume.finished();}catch(Exception error){recordLocal("auto_resume_save_failed",Map.of("reason",FlightClient.message(error)));report("自动续建停止状态保存失败 · "+FlightClient.message(error));}
        publishProgress();
        FlightClient.instance().warehouse().buildingStopped();
        recordLocal("completed",Map.of("confirmed",mapSession.confirmed(confirmed),"ticks",ticks,"position",position()));checkpoint();journal.close();
        report(status+" · 可在自动建造页查看工程；打印已停止，操作已交还。");
        var project=BuildProjects.running();if(project!=null)BuildProjects.requestHistory(project.id(),true);
    }
}
