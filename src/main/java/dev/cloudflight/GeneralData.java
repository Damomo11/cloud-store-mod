package dev.cloudflight;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Per-server teleport preferences. Invalid files remain untouched and disabled. */
public final class GeneralData {
    public enum Mode { WHITELIST, BLACKLIST }
    public record Rule(boolean enabled, Mode mode, List<String> whitelist, List<String> blacklist) {
        public static final Rule DEFAULT = new Rule(false, Mode.WHITELIST, List.of(), List.of());
        public Rule {
            Objects.requireNonNull(mode, "名单模式不能为空");
            whitelist = cleanList(whitelist);blacklist = cleanList(blacklist);
        }
        public boolean allows(String id) {
            String key = playerId(id);
            return !blacklist.contains(key) && (mode == Mode.BLACKLIST || whitelist.contains(key));
        }
        public boolean blocked(String id) { return blacklist.contains(playerId(id)); }
        public Rule enabled(boolean value) { return new Rule(value, mode, whitelist, blacklist); }
    }
    public record RepairOptions(boolean autoSwitch) {
        public static final RepairOptions DEFAULT = new RepairOptions(false);
    }
    public record Settings(Rule come, Rule travel, RepairOptions repair) {
        public static final Settings DEFAULT = new Settings(Rule.DEFAULT, Rule.DEFAULT, RepairOptions.DEFAULT);
        public Settings { Objects.requireNonNull(come);Objects.requireNonNull(travel);Objects.requireNonNull(repair); }
        public Rule rule(TeleportRequests.Direction direction) { return direction == TeleportRequests.Direction.COME ? come : travel; }
        public Settings rule(TeleportRequests.Direction direction, Rule value) {
            return direction == TeleportRequests.Direction.COME ? new Settings(value, travel, repair) : new Settings(come, value, repair);
        }
        public Settings repair(RepairOptions value) { return new Settings(come, travel, value); }
    }
    private record LegacySettings(boolean acceptCome, boolean acceptTravel, Mode mode, List<String> whitelist, List<String> blacklist) {}
    private static final class LegacyState {
        Map<String, LegacySettings> servers;
    }
    private static final class State {
        int version = 2;
        Map<String, Settings> servers = new LinkedHashMap<>();
    }
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private State state = new State();
    private String warning = "";

    public GeneralData(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            if (Files.size(file) > 1_000_000) throw new IOException("文件过大");
            var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (!json.has("servers") || !json.get("servers").isJsonObject()) throw new IllegalArgumentException("缺少服务器设置");
            int version = json.get("version").getAsInt();
            State loaded;
            if (version == 1) {
                LegacyState legacy = GSON.fromJson(json, LegacyState.class);loaded = new State();
                for (var entry : Objects.requireNonNull(legacy.servers).entrySet()) {
                    var old = Objects.requireNonNull(entry.getValue());
                    loaded.servers.put(entry.getKey(), new Settings(new Rule(old.acceptCome(), old.mode(), old.whitelist(), old.blacklist()),
                        new Rule(old.acceptTravel(), old.mode(), old.whitelist(), old.blacklist()), RepairOptions.DEFAULT));
                }
            } else if (version == 2) loaded = GSON.fromJson(json, State.class);
            else throw new IllegalArgumentException("未知版本");
            if (loaded == null || loaded.servers == null || loaded.servers.size() > 256
                    || loaded.servers.entrySet().stream().anyMatch(e -> !e.getKey().matches("[a-f0-9]{24}") || e.getValue() == null))
                throw new IllegalArgumentException("格式错误");
            state = loaded;
        } catch (IOException | RuntimeException error) {
            warning = "通用设置无法读取，自动同意已关闭；保留原文件，禁止覆盖。";
        }
    }
    public String warning() { return warning; }
    public Settings settings(String server) { return state.servers.getOrDefault(server, Settings.DEFAULT); }
    public void save(String server, Settings settings) throws IOException {
        if (!warning.isEmpty()) throw new IOException(warning);
        if (!server.matches("[a-f0-9]{24}")) throw new IllegalArgumentException("无效的服务器标识");
        Objects.requireNonNull(settings);
        State next = new State();next.servers.putAll(state.servers);next.servers.put(server, settings);
        if (next.servers.size() > 256) throw new IOException("服务器设置数量已满");
        String payload = GSON.toJson(next) + "\n";
        if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1_000_000) throw new IOException("通用设置文件过大");
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "general-", ".tmp");
        try {
            Files.writeString(temporary, payload);
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException error) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
            state = next;
        } finally { Files.deleteIfExists(temporary); }
    }
    public static String playerId(String value) {
        if (value == null || !value.strip().matches("[A-Za-z0-9_]{3,16}"))
            throw new IllegalArgumentException("玩家 ID 需要 3–16 位字母、数字或下划线");
        return value.strip().toLowerCase(Locale.ROOT);
    }
    public static List<String> parseList(String text) {
        return text.isBlank() ? List.of() : cleanList(List.of(text.strip().split("[\\s,，;；]+")));
    }
    private static List<String> cleanList(List<String> values) {
        if (values == null || values.size() > 256) throw new IllegalArgumentException("每份名单最多 256 个玩家 ID");
        return values.stream().map(GeneralData::playerId).distinct().toList();
    }
}
