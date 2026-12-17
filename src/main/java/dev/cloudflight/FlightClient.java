package dev.cloudflight;

import dev.cloudflight.compat.MinecraftCompat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.ui.shell.HubSessionState;
import dev.cloudflight.ui.shell.HubShellScreen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FlightClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("flight_console");
    private static FlightClient instance;
    private KeyMapping openKey, stopKey;
    private KeyMapping comeKey, travelKey, repairKey;
    private FlightData data;
    private GeneralData general;
    private HubWarehouse warehouse;
    private HubUpdater updater;
    private HubModManager mods;
    private HubBuildRecords records;
    private HubConstruction construction;
    private HubProjectSync projectSync;
    public record EquipmentStatus(int tridentRemaining, int tridentMax, int elytraRemaining, int elytraMax) {}

    private final TeleportRequests teleports = new TeleportRequests();
    private final HubSessionState uiState = new HubSessionState();
    private RepairController repair;
    private Path directory;
    private FlightController controller;
    private FlightMap map = FlightMap.NONE;
    private String notice = "";
    private String lastScope = "";
    private Object lastLevel;

    public static FlightClient instance() { return instance; }
    @Override public void onInitializeClient() {
        if (instance != null) return;
        directory = FabricLoader.getInstance().getConfigDir().resolve("flight-console");
        data = new FlightData(directory.resolve("coordinates.json"));
        general = new GeneralData(directory.resolve("general.json"));
        warehouse = new HubWarehouse(this, directory);
        updater = new HubUpdater(this, directory);
        mods = new HubModManager(directory);
        records = new HubBuildRecords(this,directory);
        construction = new HubConstruction(this);
        projectSync = new HubProjectSync(this,directory);
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("flight_console", "controls"));
        openKey = new KeyMapping("key.flight_console.open", MinecraftCompat.keyboard(), InputConstants.KEY_V, category);
        stopKey = new KeyMapping("key.flight_console.stop", MinecraftCompat.keyboard(), InputConstants.KEY_F8, category);
        KeyMappingHelper.registerKeyMapping(openKey);
        KeyMappingHelper.registerKeyMapping(stopKey);
        int unbound = InputConstants.UNKNOWN.getValue();
        comeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.accept_come", MinecraftCompat.keyboard(), unbound, category));
        travelKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.accept_travel", MinecraftCompat.keyboard(), unbound, category));
        repairKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.flight_console.repair", MinecraftCompat.keyboard(), unbound, category));
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            if (migrateUnboundKeys()) client.options.save();
        });
        repair = new RepairController(new MinecraftRepairDriver(this));
        instance = this;
        dev.cloudflight.reconnect.AutoReconnect.install();
        if(dev.cloudflight.compat.PrinterCapabilities.buildingSupported()) {
            dev.cloudflight.building.GhastBuilder.install();
            dev.cloudflight.building.BuildInput.install();
        }
        net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback.EVENT.register(data ->
            data instanceof dev.cloudflight.ui.warehouse.WarehouseContainerTooltip.Data container
                ? new dev.cloudflight.ui.warehouse.WarehouseContainerTooltip(container.item()) : null);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> updater.stopping());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> mods.stopping());
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("flight_console","speed_diagnostics"),(graphics,delta)->{
            if(MinecraftCompat.screen(Minecraft.getInstance())==null){FlightHud.render(this,graphics,8);}
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {repair.message(message.getString(), monotonicMillis());warehouse.message(message.getString());handleTeleport(message);}
        });
        LOG.info("TSL Hub (by Muyu) initialized; V opens the screen, F8 releases control");
    }

    // 26.3 uses SDL scancodes. An old -1 binding indexes outside the keyboard buffer on focus.
    boolean migrateUnboundKeys() {
        if (InputConstants.UNKNOWN.getValue() == -1) return false;
        boolean changed = false;
        for (KeyMapping mapping : new KeyMapping[]{comeKey, travelKey, repairKey}) {
            if (!"key.keyboard.-1".equals(mapping.saveString())) continue;
            mapping.setKey(InputConstants.UNKNOWN);
            changed = true;
        }
        if (changed) KeyMapping.resetMapping();
        return changed;
    }

    private void tick(Minecraft client) {
        while (stopKey.consumeClick()) stop();
        if ((flying() || repairing()) && dev.cloudflight.compat.AutomationCameraGuard.detached()) {stop();notifyUser("其他模组正在使用相机，自动控制已暂停");}
        if (controller != null) controller.tick();
        repair.tick(monotonicMillis());
        while (comeKey.consumeClick()) if (client.player != null && client.level != null && MinecraftCompat.screen(client) == null) toggleFromKey(TeleportRequests.Direction.COME);
        while (travelKey.consumeClick()) if (client.player != null && client.level != null && MinecraftCompat.screen(client) == null) toggleFromKey(TeleportRequests.Direction.TRAVEL);
        while (repairKey.consumeClick()) if (client.player != null && client.level != null && MinecraftCompat.screen(client) == null) {
            try {toggleRepair();}catch (RuntimeException error) {notifyUser(message(error));}
        }
        while (openKey.consumeClick()) if (client.player != null && MinecraftCompat.screen(client) == null) open();
        if (client.level != lastLevel) {
            FlightNetwork.CLOCK.reset();
            lastLevel = client.level;
            lastScope = "";
            teleports.clear();
            uiState.resetForConnectionChange();
        }
        warehouse.tick();
        var areaRequest = warehouse.takeAreaRequest();
        if (areaRequest != null) acceptTeleport(areaRequest, true);
        records.tick();
        construction.tick();
        projectSync.tick();
        updater.tick();
    }

    public FlightData data() { return data; }
    public GeneralData general() { return general; }
    public HubWarehouse warehouse() { return warehouse; }
    public HubUpdater updater() { return updater; }
    public HubModManager mods() { return mods; }
    public HubBuildRecords records(){return records;}
    public HubConstruction construction(){return construction;}
    public HubProjectSync projectSync(){return projectSync;}
    public KeyMapping openKey() { return openKey; }
    public KeyMapping comeKey() {return comeKey;}
    public KeyMapping travelKey() {return travelKey;}
    public KeyMapping repairKey() {return repairKey;}
    public boolean repairing() {return repair != null && repair.running();}
    public String repairStatus() {return repair == null ? "" : repair.status();}
    static long monotonicMillis() {return System.nanoTime() / 1_000_000;}
    public void toggleTeleport(TeleportRequests.Direction direction) throws IOException {
        String server = serverScope();var settings = general.settings(server);var rule = settings.rule(direction);
        general.save(server, settings.rule(direction, rule.enabled(!rule.enabled())));
        notifyUser((direction == TeleportRequests.Direction.COME ? "同意传送到我：" : "同意请求我过去：") + (rule.enabled() ? "关" : "开"));
    }
    private void toggleFromKey(TeleportRequests.Direction direction) {
        try {toggleTeleport(direction);}catch (IOException error) {notifyUser(message(error));}
    }
    public void toggleRepair() {
        if (repairing()) {repair.stop("已停止修装备");return;}
        if (flying()) throw new IllegalStateException("请先停止飞行并安全落地");
        if (!general.warning().isEmpty()) throw new IllegalStateException(general.warning());
        var settings = general.settings(serverScope());
        dev.cloudflight.compat.AutomationCameraGuard.requireBody();
        repair.start(settings.repair(), monotonicMillis());
    }
    public void bind(KeyMapping mapping, InputConstants.Key key) {
        if (!key.equals(InputConstants.UNKNOWN)) for (KeyMapping other : Minecraft.getInstance().options.keyMappings)
            if (other != mapping && MinecraftCompat.matches(other,key) && !dev.cloudflight.building.BuildInput.canShare(mapping,other)) throw new IllegalArgumentException("此键已被“" + Component.translatable(other.getName()).getString() + "”占用");
        mapping.setKey(key);KeyMapping.resetMapping();Minecraft.getInstance().options.save();
    }
    public String serverScope() { String scope = scope();return scope.substring(0, scope.indexOf('/')); }
    private void handleTeleport(Component message) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.getConnection() == null || !general.warning().isEmpty()) return;
        var commands = new ArrayList<String>();
        message.visit((style, text) -> {
            if (style.getClickEvent() instanceof ClickEvent.RunCommand action) commands.add(action.command());
            return Optional.empty();
        }, Style.EMPTY);
        var request = TeleportRequests.parse(message.getString(), commands);
        if (request == null || warehouse.holdAreaRequest(request)) return;
        acceptTeleport(request, false);
    }
    private void acceptTeleport(TeleportRequests.Request request, boolean area) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.getConnection() == null || !general.warning().isEmpty()) return;
        var rule = general.settings(serverScope()).rule(request.direction());
        if (area && rule.blocked(request.player())) return;
        boolean forRepair = repair.expects(request, monotonicMillis()) && !rule.blocked(request.player());
        boolean forDelivery = area || (warehouse.expectsDelivery(request) && !rule.blocked(request.player()));
        if (forRepair || forDelivery) rule = new GeneralData.Rule(true, GeneralData.Mode.WHITELIST, java.util.List.of(GeneralData.playerId(request.player())), rule.blacklist());
        if (!teleports.shouldAccept(request, rule, System.currentTimeMillis())) return;
        if (request.direction() == TeleportRequests.Direction.TRAVEL) stop();
        client.getConnection().sendCommand(request.command());
        if (forRepair) repair.accepted(request.player(), monotonicMillis());
        if (forDelivery && !area) warehouse.acceptedDelivery();
        notifyUser("已自动同意 " + request.player() + (request.direction() == TeleportRequests.Direction.COME ? " 传送到你的位置" : " 请求你传送过去"));
    }
    public FlightOptions options() { return data.options(); }
    public FlightController controller() { return controller; }
    public boolean flying() { return controller != null && controller.running(); }
    public String notice() { return notice; }
    public KeyMapping stopKey() { return stopKey; }
    public void setMap(FlightMap provider) { map = java.util.Objects.requireNonNull(provider); }
    public void open() {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && client.level != null) MinecraftCompat.setScreen(client,new HubShellScreen(this, uiState));
    }
    public FlightData.Point position() {
        var player = Minecraft.getInstance().player;
        if (player == null) throw new IllegalStateException("请先进入世界");
        return new FlightData.Point(player.getX(), player.getY(), player.getZ());
    }
    public String dimension() {
        var level = Minecraft.getInstance().level;
        return level == null ? "" : level.dimension().identifier().toString();
    }
    public String dimensionLabel() {
        return switch (dimension()) {
            case "minecraft:the_nether" -> "地狱";
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_end" -> "末地";
            default -> dimension();
        };
    }
    public String scope() {
        Minecraft client = Minecraft.getInstance();
        if (!lastScope.isEmpty()) return lastScope;
        String server;
        if (client.getCurrentServer() != null) server = "server:" + client.getCurrentServer().ip;
        else if (client.getSingleplayerServer() != null) server = "local:" + client.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
        else throw new IllegalStateException("尚未连接世界");
        try {
            lastScope = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(server.getBytes(StandardCharsets.UTF_8))).substring(0, 24) + "/" + dimension();
            return lastScope;
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    public EquipmentStatus equipmentStatus() {
        var player = Minecraft.getInstance().player;
        if (player == null) return new EquipmentStatus(0, 0, 0, 0);
        var trident = player.getMainHandItem();
        for (int slot = 0; slot < 9; slot++) if (player.getInventory().getItem(slot).is(Items.TRIDENT)) {
            trident = player.getInventory().getItem(slot);
            break;
        }
        var elytra = player.getItemBySlot(EquipmentSlot.CHEST);
        int tMax = trident.is(Items.TRIDENT) ? trident.getMaxDamage() : 0;
        int tRem = tMax > 0 ? Math.max(0, tMax - trident.getDamageValue()) : 0;
        int eMax = FlightController.isGlider(elytra) ? elytra.getMaxDamage() : 0;
        int eRem = eMax > 0 ? Math.max(0, eMax - elytra.getDamageValue()) : 0;
        return new EquipmentStatus(tRem, tMax, eRem, eMax);
    }

    public String equipment() {
        var player = Minecraft.getInstance().player;
        if (player == null) return "";
        var trident = player.getMainHandItem();
        for (int slot = 0; slot < 9; slot++) if (player.getInventory().getItem(slot).is(Items.TRIDENT)) {
            trident = player.getInventory().getItem(slot);
            break;
        }
        var elytra = player.getItemBySlot(EquipmentSlot.CHEST);
        String first = trident.is(Items.TRIDENT) ? (trident.getMaxDamage() - trident.getDamageValue()) + "/" + trident.getMaxDamage() : "未放入快捷栏";
        String second = FlightController.isGlider(elytra) ? (elytra.getMaxDamage() - elytra.getDamageValue()) + "/" + elytra.getMaxDamage() : "未穿戴";
        return "三叉戟 " + first + "  ·  鞘翅 " + second;
    }
    public String durabilityPreview(FlightOptions options) {
        var player = Minecraft.getInstance().player;
        if (player == null) return "进入世界并装备后显示耐久点数";
        var trident = player.getMainHandItem();
        for (int slot = 0; slot < 9; slot++) if (player.getInventory().getItem(slot).is(Items.TRIDENT)) {
            trident = player.getInventory().getItem(slot);break;
        }
        var elytra = player.getItemBySlot(EquipmentSlot.CHEST);
        if (!trident.is(Items.TRIDENT) || !FlightController.isGlider(elytra)) return "装备三叉戟和鞘翅后显示耐久点数";
        return "停止阈值：三叉戟余 " + options.minimumRemaining(trident.getMaxDamage()) + " · 鞘翅余 " + options.minimumRemaining(elytra.getMaxDamage());
    }
    public void check(FlightData.Point target) throws Exception {
        check(target, data.context(scope()).automaticHeight());
    }
    public void check(FlightData.Point target, boolean automaticHeight) throws Exception {
        if (flying()) throw new IllegalStateException("已有飞行任务");
        new FlightController().prepare(Minecraft.getInstance(), target, map, automaticHeight, options());
    }
    public void start(FlightData.Point target, String name) throws Exception {
        start(target, name, data.context(scope()).automaticHeight());
    }
    public void start(FlightData.Point target, String name, boolean automaticHeight) throws Exception {
        start(target,name,automaticHeight,options());
    }
    public void start(FlightData.Point target, String name, boolean automaticHeight, FlightOptions flightOptions) throws Exception {
        if (repairing()) throw new IllegalStateException("请先停止修装备");
        if (flying()) throw new IllegalStateException("已有飞行任务，请先停止");
        dev.cloudflight.compat.AutomationCameraGuard.requireBody();
        String scope = scope();
        FlightData.Visit visit = data.visit(scope, name, target, "准备起飞", automaticHeight);
        FlightController next = new FlightController();
        try {
            next.start(Minecraft.getInstance(), target, directory.resolve("flights"), map, automaticHeight, flightOptions, outcome -> {
                String result = outcome.reason().equals("landed") ? "已到达" : outcome.reason();
                try { data.finish(scope, visit.id(), result, outcome.seconds(), outcome.actualTarget()); }
                catch (IOException failure) { LOG.error("Could not save flight result", failure); result += "（历史保存失败）"; }
                notifyUser(result + " · " + FlightEstimate.duration(outcome.seconds()));
            });
            controller = next;
            notifyUser("自动飞行已开始，界面将保持打开；F8 或停止按钮接管");
        } catch (Exception failure) {
            try { data.finish(scope, visit.id(), "未起飞：" + message(failure), 0); }
            catch (IOException writeError) { failure.addSuppressed(writeError); }
            throw failure;
        }
    }
    public void stop() {
        dev.cloudflight.reconnect.AutoReconnect.stop();
        if(dev.cloudflight.compat.PrinterCapabilities.buildingSupported())
            dev.cloudflight.building.GhastBuilder.pause("玩家按下停止");
        if (repairing()) repair.stop("已停止修装备");
        if (!flying()) return;
        try { controller.stop(); }
        catch (RuntimeException failure) {
            LOG.error("Could not fully restore flight settings", failure);
            notifyUser("自动控制已结束，设置恢复失败：" + message(failure));
        }
    }
    public void notifyUser(String value) {
        notice = value;
        if (Minecraft.getInstance().player != null) MinecraftCompat.overlay(Minecraft.getInstance(),Component.literal(value));
    }
    public static String message(Throwable error) {
        return FailureMessage.describe(error);
    }
    public static String phaseLabel(String phase) {
        return switch (phase) {
            case "preflight" -> "准备";
            case "launch" -> "蓄力起飞";
            case "cruise" -> "巡航";
            case "safety_brake" -> "避障 / 等待区块";
            case "safety_climb" -> "爬升越障";
            case "avoidance_level" -> "越障后拉平";
            case "approach_brake", "approach_align" -> "进近减速";
            case "land" -> "落地定位";
            case "fast_drop" -> "快速下降";
            case "fast_settle" -> "快速落点确认";
            case "go_around" -> "调整进近";
            default -> phase;
        };
    }
}
