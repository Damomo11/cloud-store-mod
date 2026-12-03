package dev.cloudflight.reconnect;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import dev.cloudflight.compat.MinecraftCompat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Uses the game's normal cancel, server list and connect flows. All calls run on the client thread. */
public final class AutoReconnect {
    private record Settings(boolean enabled, String address, String name) {}
    private static final Logger LOG = LoggerFactory.getLogger("flight_console");
    private static final Gson GSON = new Gson();
    private static final Path DIRECTORY = FabricLoader.getInstance().getConfigDir().resolve("flight-console");
    private static final Path CONFIG = DIRECTORY.resolve("reconnect.json");
    private static final ReconnectPolicy POLICY = new ReconnectPolicy();
    private static boolean installed, connected;
    private static String address = "", name = "", warning = "";
    private static int attempts;
    private static Button toggle;
    private static ServerData lastServer;

    private AutoReconnect() {}
    public static void install() {
        if (installed) return;
        installed = true;
        try {
            if (Files.exists(CONFIG)) {
                if (Files.size(CONFIG) > 16_384) throw new IOException("设置文件过大");
                Settings saved = GSON.fromJson(Files.readString(CONFIG), Settings.class);
                if (saved == null || saved.address == null || saved.name == null
                        || (!saved.address.isEmpty() && !valid(saved.address))) throw new IOException("设置格式错误");
                address = saved.address;name = saved.name;POLICY.enable(saved.enabled);
            }
        } catch (IOException | RuntimeException error) {
            warning = "重连设置无法读取，保留原文件：" + error.getMessage();
            LOG.error(warning, error);
        }
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> addToggle(screen));
        ClientTickEvents.END_CLIENT_TICK.register(AutoReconnect::tick);
        Screen current = MinecraftCompat.screen(Minecraft.getInstance());
        if (current != null) addToggle(current);
    }

    public static boolean enabled() { return POLICY.enabled(); }
    public static String target() { return address; }
    public static int attempts() { return attempts; }
    public static String status() {
        if (!warning.isEmpty()) return warning;
        if (!enabled()) return "已关闭";
        if (address.isEmpty()) return "已开启 · 请先连接一次服务器";
        long remaining = POLICY.retryAt() - now();
        return address + (remaining > 0 ? " · " + ((remaining + 999) / 1000) + " 秒后重试"
            : connected ? " · 已连接" : " · 等待连接结果");
    }
    public static void setEnabled(boolean value) {
        if (value == enabled()) return;
        if (!warning.isEmpty()) throw new IllegalStateException(warning);
        ServerData current = Minecraft.getInstance().getCurrentServer();
        if (current != null) remember(current);
        save(value);
        POLICY.enable(value);
        event(value ? "enabled" : "disabled", "");
        updateToggle();
    }
    public static void stop() {
        if (!enabled()) return;
        POLICY.enable(false);
        try { save(false); }
        catch (RuntimeException error) { LOG.error("Could not save reconnect stop", error); }
        event("disabled", "玩家按下停止");updateToggle();
    }
    public static void remember(ServerData server) {
        install();
        if (server == null || server.isRealm() || !valid(server.ip)) return;
        lastServer = server;
        boolean changed = !server.ip.equals(address) || !server.name.equals(name);
        if (!server.ip.equals(address)) POLICY.reset();
        address = server.ip;name = server.name;
        if (changed && warning.isEmpty()) {
            try { save(enabled()); }
            catch (RuntimeException error) { LOG.error("Could not remember reconnect target", error); }
        }
    }
    private static boolean valid(String value) {
        return value != null && !value.isBlank() && value.length() <= 512
            && value.chars().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
            && ServerAddress.isValidAddress(value);
    }
    private static void save(boolean enabled) {
        try {
            Files.createDirectories(DIRECTORY);
            Path temporary = Files.createTempFile(DIRECTORY, "reconnect-", ".tmp");
            try {
                Files.writeString(temporary, new GsonBuilder().setPrettyPrinting().create()
                    .toJson(new Settings(enabled, address, name)) + "\n");
                try { Files.move(temporary, CONFIG, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (java.nio.file.AtomicMoveNotSupportedException error) {
                    Files.move(temporary, CONFIG, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally { Files.deleteIfExists(temporary); }
        } catch (IOException error) { throw new IllegalStateException("无法保存自动重连设置", error); }
    }
    private static void addToggle(Screen screen) {
        if (!(screen instanceof TitleScreen || screen instanceof JoinMultiplayerScreen
                || screen instanceof DisconnectedScreen || screen instanceof ConnectScreen)) return;
        toggle = Button.builder(Component.empty(), button -> {
            try { setEnabled(!enabled()); }
            catch (RuntimeException error) { button.setTooltip(Tooltip.create(Component.literal(error.getMessage()))); }
        }).bounds(Math.max(4, screen.width - 150), 6, 144, 20).build();
        Screens.getWidgets(screen).add(toggle);
        updateToggle();
    }
    private static void updateToggle() {
        if (toggle == null) return;
        long seconds = Math.max(0, POLICY.retryAt() - now() + 999) / 1000;
        toggle.setMessage(Component.literal("自动重连：" + (enabled() ? "开" : "关")
            + (enabled() && seconds > 0 ? " · " + seconds + "秒" : "")));
        toggle.setTooltip(Tooltip.create(Component.literal(status()
            + "\n失败后返回列表，按 5/10/20/30 秒重试；连接超时 60 秒。返回标题页取消本轮重试。")));
    }
    private static long now() { return System.nanoTime() / 1_000_000; }
    private static void tick(Minecraft client) {
        try {
            Screen screen = MinecraftCompat.screen(client);
            boolean inWorld = client.level != null && client.player != null;
            if (inWorld && !connected && client.getCurrentServer() != null) {
                remember(client.getCurrentServer());event("connected", "");
            }
            connected = inWorld;
            var view = inWorld ? ReconnectPolicy.View.CONNECTED
                : screen instanceof ConnectScreen ? ReconnectPolicy.View.CONNECTING
                : screen instanceof DisconnectedScreen ? ReconnectPolicy.View.DISCONNECTED
                : screen instanceof JoinMultiplayerScreen ? ReconnectPolicy.View.SERVER_LIST
                : screen instanceof TitleScreen ? ReconnectPolicy.View.TITLE : ReconnectPolicy.View.OTHER;
            var action = POLICY.step(view, !address.isEmpty(), now());
            if (action == ReconnectPolicy.Action.RETURN_TO_LIST || action == ReconnectPolicy.Action.CANCEL_TO_LIST) {
                String reason = action == ReconnectPolicy.Action.CANCEL_TO_LIST ? "连接界面超过 60 秒"
                    : screen.getNarrationMessage().getString();
                event("retry_scheduled", reason);
                if (action == ReconnectPolicy.Action.CANCEL_TO_LIST) {
                    Button cancel = Screens.getWidgets(screen).stream().filter(widget -> widget instanceof Button
                        && widget.getMessage().equals(ConnectScreen.ABORT_CONNECTION)).map(widget -> (Button)widget)
                        .findFirst().orElseThrow(() -> new IllegalStateException("找不到原版取消连接按钮"));
                    cancel.onPress(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
                }
                MinecraftCompat.setScreen(client, new JoinMultiplayerScreen(new TitleScreen()));
                event("returned_to_server_list", reason);
            } else if (action == ReconnectPolicy.Action.CONNECT) {
                ServerList servers = new ServerList(client);servers.load();
                ServerData server = servers.get(address);
                if (server == null) server = lastServer != null && address.equals(lastServer.ip) ? lastServer
                    : new ServerData(name.isBlank() ? address : name, address, ServerData.Type.OTHER);
                attempts++;event("connect_attempt", "");
                ConnectScreen.startConnecting(screen, client, ServerAddress.parseString(address), server, false, null);
            }
            updateToggle();
        } catch (RuntimeException error) {
            POLICY.enable(false);
            warning = "自动重连已停止：" + error.getMessage();
            event("error", warning);LOG.error(warning, error);updateToggle();
        }
    }
    private static void event(String type, String reason) {
        if (reason.length() > 2048) reason = reason.substring(0, 2048);
        var record = Map.of("at", Instant.now().toString(), "type", type, "address", address,
            "attempt", attempts, "consecutiveFailures", POLICY.failures(), "reason", reason,
            "retryInMs", Math.max(0, POLICY.retryAt() - now()));
        LOG.info("Auto reconnect: {}", GSON.toJson(record));
        try {
            Files.createDirectories(DIRECTORY);
            Files.writeString(DIRECTORY.resolve("reconnect-events.jsonl"), GSON.toJson(record) + "\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) { LOG.error("Could not write reconnect event", error); }
    }
}
