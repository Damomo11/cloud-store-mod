package dev.cloudflight;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

/** The in-game half of mod management. Only the exit helper writes to the mods directory. */
public final class HubModManager {
    public enum State { INSTALLED, UPDATE_AVAILABLE, NOT_INSTALLED, PENDING_INSTALL, PENDING_UPDATE, PENDING_REMOVE, UNSUPPORTED_GAME }
    public record Entry(String id, String packageId, String version, String name, String category, String summary,
        List<String> requires, List<String> minecraft, String fileName, URI url, int bytes, String sha256) {}
    public record Row(Entry entry, State state, String installedVersion) {}
    record Installed(Version version, Path jar, String packageId, Set<String> requires) {}
    @FunctionalInterface interface Launcher { Process launch(Path directory, Path mods) throws IOException; }
    @FunctionalInterface private interface Job { String run() throws Exception; }

    public static final List<String> BUILDING = List.of("malilib", "litematica", "litematica-printer");
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final Set<String> PROTECTED = Set.of("flight_console", "flight_console_runtime", "flight_console_common", "fabricloader", "minecraft", "java");
    private static final Pattern EMT_BUILD = Pattern.compile("[^+]+-EMT\\+([0-9]{1,8})\\.mc([0-9.]+)(?:fix([0-9]{1,8}))?");
    private final String game;
    private final Path directory, mods, plan, errorFile;
    private final URI source;
    private final HttpClient http;
    private final Map<String, Installed> installed;
    private final Launcher launcher;
    private volatile List<Entry> catalog = List.of();
    private volatile Map<String, HubModInstaller> pending = Map.of();
    private volatile boolean busy, statusError;
    private volatile long revision;
    private volatile String status = "", installError = "";
    private boolean requested, closing;
    private Process installer;

    HubModManager(Path config) {
        this(config.resolve("mod-manager"), FabricLoader.getInstance().getGameDir().resolve("mods"),
            BuildTarget.MINECRAFT, catalogSource(), HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build(), loadedMods(), HubModInstaller::launch);
    }

    static URI catalogSource() {
        return HubUpdateTransport.secureUri(HubUpdater.UPDATE_SOURCE).resolve("../mods/catalog.json");
    }

    HubModManager(Path directory, Path mods, String game, URI source, HttpClient http,
            Map<String, Installed> installed, Launcher launcher) {
        this.game = game;
        this.source = HubUpdateTransport.secureUri(source.toString());
        this.http = http;
        this.installed = Map.copyOf(installed);
        this.launcher = launcher;
        this.directory = directory.toAbsolutePath().normalize();
        this.mods = mods.toAbsolutePath().normalize();
        this.plan = this.directory.resolve(HubModInstaller.PLAN);
        this.errorFile = this.directory.resolve(HubModInstaller.ERROR);
        try {
            if (!Files.notExists(this.directory, NOFOLLOW)) {
                HubModInstaller.directory(this.directory);
                if (!Files.notExists(errorFile, NOFOLLOW)) {
                    if (!Files.isRegularFile(errorFile, NOFOLLOW) || Files.size(errorFile) > 16_384) throw new IOException("安装错误记录无效");
                    installError = Files.readString(errorFile).strip();
                    if (installError.isEmpty()) installError = "安装未完成，请检查并撤销失败的变更。";
                }
                var restored = new LinkedHashMap<String, HubModInstaller>();
                for (var change : HubModInstaller.readPlan(plan)) restored.put(change.id(), change);
                pending = Collections.unmodifiableMap(restored);
            }
        } catch (IOException error) {
            installError = "无法读取插件安装记录：" + FlightClient.message(error);
        }
    }

    private static Map<String, Installed> loadedMods() {
        var loader = FabricLoader.getInstance();
        var result = new LinkedHashMap<String, Installed>();
        for (var candidate : loader.getAllMods()) {
            var loaded = loader.getModContainer(candidate.getMetadata().getId()).orElse(candidate);
            var outer = loaded;
            for (var parent = outer.getContainingMod(); parent.isPresent(); parent = outer.getContainingMod()) outer = parent.get();
            Path path = null;
            var origin = outer.getOrigin();
            if (origin.getKind() == ModOrigin.Kind.PATH && origin.getPaths().size() == 1) {
                path = origin.getPaths().getFirst().toAbsolutePath().normalize();
            }
            var metadata = loaded.getMetadata();
            var requires = new HashSet<String>();
            for (var dependency : metadata.getDependencies()) {
                if (dependency.getKind() == ModDependency.Kind.DEPENDS) requires.add(dependency.getModId());
            }
            var info = new Installed(metadata.getVersion(), path, outer.getMetadata().getId(), Set.copyOf(requires));
            result.put(metadata.getId(), info);
            for (String alias : metadata.getProvides()) result.putIfAbsent(alias, info);
        }
        return result;
    }

    public String game() { return game; }
    public boolean busy() { return busy; }
    public long revision() { return revision; }
    public String status() { return status; }
    public boolean statusError() { return statusError; }
    public String installError() { return installError; }
    public int pendingCount() { return pending.size(); }
    public boolean supportsCatalog() { return catalog.stream().anyMatch(entry -> entry.minecraft.contains(game)); }
    public boolean catalogLoaded() { return !catalog.isEmpty(); }
    public boolean supportsBuildingBundle() { return BUILDING.stream().allMatch(id -> entry(id) != null); }
    public long missingBuilding() { return BUILDING.stream().filter(id -> !activeAfter(id, pending)).count(); }

    public List<Row> rows() {
        var entries = new LinkedHashMap<String, Entry>();
        for (var entry : catalog) {
            if (entry.minecraft.contains(game)) entries.put(entry.id, entry);
            else entries.putIfAbsent(entry.id, entry);
        }
        Map<String, HubModInstaller> changes = pending;
        changes.forEach((id, change) -> {
            if (!entries.containsKey(id) || !entries.get(id).minecraft.contains(game)) {
                String category = id.equals("malilib") ? "core" : BUILDING.contains(id) ? "building" : "recommended";
                entries.put(id, new Entry(id, id, "", id, category, "此变更已排队；可在退出前撤销。",
                    change.requires(), List.of(game), change.fileName(), source, 0, change.sha256()));
            }
        });
        return entries.values().stream().map(entry -> {
            Installed local = installed.get(entry.id);
            var change = changes.get(entry.id);
            State state;
            if (!entry.minecraft.contains(game)) state = State.UNSUPPORTED_GAME;
            else if (change != null) state = switch (change.action()) {
                case HubModInstaller.INSTALL -> State.PENDING_INSTALL;
                case HubModInstaller.UPDATE -> State.PENDING_UPDATE;
                default -> State.PENDING_REMOVE;
            };
            else if (local == null) state = State.NOT_INSTALLED;
            else state = compare(local, entry) < 0 ? State.UPDATE_AVAILABLE : State.INSTALLED;
            return new Row(entry, state, local == null ? "" : local.version.getFriendlyString());
        }).toList();
    }

    public synchronized void refreshIfNeeded() {
        if (!requested && !busy) refresh();
    }

    public synchronized void refresh() {
        if (!busy && !closing) requested = true;
        submit("正在刷新插件目录…", () -> {
            catalog = readCatalog(HubUpdateTransport.fetchSameOrigin(http, source, source, HubModInstaller.MAX_JSON));
            return supportsCatalog() ? "插件目录已刷新" : "当前游戏版本暂未开放模组安装";
        });
    }

    public void install(String id) {
        submit("正在下载并校验模组…", () -> prepare(List.of(id), true));
    }

    public void installBuildingBundle() {
        submit("正在补齐自动建造模组…", () -> prepare(BUILDING, false));
    }

    private String prepare(List<String> ids, boolean update) throws Exception {
        checkInstallError();
        for (String id : ids) requireEntry(id);
        var next = new LinkedHashMap<>(pending);
        for (String id : ids) prepare(requireEntry(id), update, next);
        if (next.equals(pending)) return "所需模组已安装或已排队";
        savePlan(next);
        return "变更已就绪，完全退出并重启 Minecraft 后生效";
    }

    private void prepare(Entry entry, boolean update, Map<String, HubModInstaller> next) throws Exception {
        var change = next.get(entry.id);
        if (change != null && !change.action().equals(HubModInstaller.REMOVE)) return;
        for (String dependency : entry.requires) {
            if (!activeAfter(dependency, next)) prepare(requireEntry(dependency), false, next);
        }
        if (change != null) next.remove(entry.id);
        var local = installed.get(entry.id);
        if (local != null && (!update || compare(local, entry) >= 0)) return;

        Path live = HubModInstaller.directory(mods);
        Path target = live.resolve(entry.fileName);
        String targetSha = HubModInstaller.fingerprint(target);
        HubModInstaller operation;
        if (local == null) {
            boolean occupied = installed.values().stream().anyMatch(other -> other.jar != null
                && other.jar.getFileName() != null && other.jar.getFileName().toString().equalsIgnoreCase(entry.fileName));
            if (occupied) throw new IOException("目标文件已被已加载的其他模组使用：" + entry.fileName);
            operation = new HubModInstaller(HubModInstaller.INSTALL, entry.id, entry.fileName, entry.sha256, "", "", targetSha, entry.requires);
        } else {
            Path previous = managedJar(entry, local);
            if (!target.equals(previous) && !targetSha.isEmpty()) throw new IOException("更新目标文件已经存在：" + entry.fileName);
            operation = new HubModInstaller(HubModInstaller.UPDATE, entry.id, entry.fileName, entry.sha256,
                previous.getFileName().toString(), HubModInstaller.digest(previous), "", entry.requires);
        }
        stage(entry);
        next.put(entry.id, operation);
    }

    public void remove(String id) {
        submit("正在检查卸载依赖…", () -> {
            checkInstallError();
            var entry = requireEntry(id);
            var local = installed.get(id);
            if (local == null || pending.containsKey(id)) throw new IOException("模组未安装或已有待生效操作");
            var path = managedJar(entry, local);
            var next = new LinkedHashMap<>(pending);
            next.put(id, new HubModInstaller(HubModInstaller.REMOVE, id, "", "", path.getFileName().toString(),
                HubModInstaller.digest(path), "", List.of()));
            var blockers = blockingDependents(id, next);
            if (!blockers.isEmpty()) throw new IOException("不能卸载「" + entry.name + "」：" + String.join("、", blockers) + " 仍依赖它，请先安排卸载这些模组。");
            savePlan(next);
            return "已安排卸载，完全退出并重启 Minecraft 后生效";
        });
    }

    public void undo(String id) {
        submit("正在撤销变更…", () -> {
            var next = new LinkedHashMap<>(pending);
            if (next.remove(id) == null) return "没有可撤销的变更";
            int initial = next.size();
            List<String> invalid;
            do {
                invalid = next.values().stream().filter(change -> change.action().equals(HubModInstaller.REMOVE)
                    ? !blockingDependents(change.id(), next).isEmpty()
                    : change.requires().stream().anyMatch(dependency -> !activeAfter(dependency, next)))
                    .map(HubModInstaller::id).toList();
                invalid.forEach(next::remove);
            } while (!invalid.isEmpty());
            savePlan(next);
            return initial == next.size() ? "已撤销变更" : "已撤销变更及 " + (initial - next.size()) + " 项受影响的操作";
        });
    }

    public void undoAll() {
        submit("正在撤销全部变更…", () -> {
            savePlan(Map.of());
            return "已撤销全部变更";
        });
    }

    public void clearError() {
        submit("正在清除失败记录…", () -> {
            synchronized (this) {
                savePlan(Map.of());
                Files.deleteIfExists(errorFile);
                installError = "";
            }
            return "已清除失败记录并取消失败的变更";
        });
    }

    private void checkInstallError() throws IOException {
        if (!installError.isEmpty()) throw new IOException("请先清除上次安装失败的记录");
    }

    private boolean activeAfter(String id, Map<String, HubModInstaller> changes) {
        var change = changes.get(id);
        if (change != null) return !change.action().equals(HubModInstaller.REMOVE);
        var local = installed.get(id);
        if (local == null) return false;
        return changes.values().stream().noneMatch(removed -> removalContains(removed, local));
    }

    private boolean removalContains(HubModInstaller change, Installed local) {
        if (!change.action().equals(HubModInstaller.REMOVE)) return false;
        var removed = installed.get(change.id());
        return removed != null && removed.jar != null && removed.jar.equals(local.jar);
    }

    private Set<String> blockingDependents(String id, Map<String, HubModInstaller> changes) {
        var lost = new HashSet<String>();
        var removal = changes.get(id);
        lost.add(id);
        installed.forEach((other, local) -> {
            if (removalContains(removal, local) && !activeAfter(other, changes)) lost.add(other);
        });
        var blockers = new LinkedHashSet<String>();
        installed.forEach((other, local) -> {
            if (!activeAfter(other, changes)) return;
            var entry = entry(other);
            HubModInstaller change = changes.get(other);
            if (!Collections.disjoint(local.requires, lost) || (entry != null && !Collections.disjoint(entry.requires, lost))
                    || (change != null && !Collections.disjoint(change.requires(), lost))) blockers.add(label(other));
        });
        changes.forEach((other, change) -> {
            if (!Collections.disjoint(change.requires(), lost)) blockers.add(label(other));
        });
        return blockers;
    }

    private String label(String id) {
        var entry = entry(id);
        return entry == null ? id : entry.name;
    }

    private Path managedJar(Entry entry, Installed local) throws IOException {
        if (local.jar == null || (!local.packageId.equals(entry.packageId) && !local.packageId.equals(entry.id))
                || local.jar.getFileName() == null || !HubModInstaller.jarName(local.jar.getFileName().toString())
                || !Files.isRegularFile(local.jar, NOFOLLOW)) throw new IOException("该模组不在可管理的 mods JAR 中，请手动处理");
        Path real = local.jar.toRealPath();
        if (!real.getParent().equals(HubModInstaller.directory(mods))) throw new IOException("不可操作 mods 目录之外的模组文件");
        return real;
    }

    private Entry entry(String id) {
        return catalog.stream().filter(entry -> entry.id.equals(id) && entry.minecraft.contains(game)).findFirst().orElse(null);
    }

    private Entry requireEntry(String id) throws IOException {
        var entry = entry(id);
        if (entry == null) throw new IOException("当前 Minecraft " + game + " 的目录未提供此模组：" + id);
        return entry;
    }

    private synchronized void submit(String doing, Job job) {
        if (busy || closing) return;
        busy = true;
        status = doing;
        statusError = false;
        revision++;
        CompletableFuture.runAsync(() -> {
            try {
                status = job.run();
            } catch (Exception error) {
                status = FlightClient.message(error);
                statusError = true;
            } finally {
                synchronized (this) { busy = false; revision++; }
            }
        });
    }

    private Path ensureDirectory() throws IOException {
        if (Files.notExists(directory.getParent(), NOFOLLOW)) Files.createDirectories(directory.getParent());
        HubModInstaller.directory(directory.getParent());
        if (Files.notExists(directory, NOFOLLOW)) Files.createDirectory(directory);
        return HubModInstaller.directory(directory);
    }

    private synchronized void savePlan(Map<String, HubModInstaller> next) throws IOException {
        if (closing) throw new IOException("正在退出，未保存新变更");
        ensureDirectory();
        HubModInstaller.writePlan(plan, new ArrayList<>(next.values()));
        pending = Collections.unmodifiableMap(new LinkedHashMap<>(next));
        armInstaller();
    }

    synchronized void stopping() {
        closing = true;
        try {
            armInstaller();
        } catch (IOException error) {
            installError = "启动模组安装器失败：" + FlightClient.message(error);
            try { HubModInstaller.writeText(errorFile, installError); }
            catch (IOException writeError) { System.err.println(installError + "；" + writeError); }
        }
    }

    private void armInstaller() throws IOException {
        if (pending.isEmpty() || !installError.isEmpty() || (installer != null && installer.isAlive())) return;
        installer = launcher.launch(directory, HubModInstaller.directory(mods));
    }

    private void stage(Entry entry) throws Exception {
        byte[] bytes = HubUpdateTransport.fetchSameOrigin(http, source, entry.url, entry.bytes);
        if (bytes.length != entry.bytes) throw new IOException("模组包大小不匹配：" + entry.name);
        Path staging = ensureDirectory().resolve("staged");
        if (Files.notExists(staging, NOFOLLOW)) Files.createDirectory(staging);
        staging = HubModInstaller.directory(staging);
        Path temporary = Files.createTempFile(staging, "verify-", ".tmp");
        try {
            Files.write(temporary, bytes);
            if (!HubModInstaller.digest(temporary).equals(entry.sha256)) throw new IOException("模组包 SHA-256 校验失败：" + entry.name);
            var found = new ArrayList<String>();
            verifyJar(temporary, entry, 0, new long[] {64, 2L * HubModInstaller.MAX_JAR}, found);
            if (!found.equals(List.of(entry.version))) throw new IOException("模组包内的逻辑 ID 或版本不匹配：" + entry.name);
            HubModInstaller.replace(temporary, staging.resolve(entry.sha256 + ".jar"));
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void verifyJar(Path path, Entry entry, int depth, long[] budget, List<String> found) throws Exception {
        if (depth > 4 || --budget[0] < 0) throw new IOException("嵌套模组包层级或数量超限");
        try (var jar = new ZipFile(path.toFile())) {
            var meta = json(jarEntry(jar, "fabric.mod.json", HubModInstaller.MAX_JSON));
            String id = text(meta, "id"), version = text(meta, "version");
            if (!HubModInstaller.modId(id)) throw new IOException("无效的模组元数据 ID");
            if (depth == 0 && (!id.equals(entry.packageId) || !version.equals(entry.version))) {
                throw new IOException("模组包外层 ID 或版本不匹配：" + entry.name);
            }
            if (depth == 0 || id.equals(entry.id)) {
                JsonElement depends = meta.get("depends");
                if (depends != null && depends.getAsJsonObject().has("minecraft")) {
                    JsonElement games = depends.getAsJsonObject().get("minecraft");
                    var predicates = games.isJsonArray() ? games.getAsJsonArray().asList() : List.of(games);
                    boolean supported = false;
                    for (var predicate : predicates) supported |= VersionPredicate.parse(text(predicate)).test(version(game));
                    if (!supported) throw new IOException("模组包元数据不支持 Minecraft " + game);
                }
            }
            if (id.equals(entry.id)) found.add(version);
            if (!meta.has("jars")) return;
            for (var value : meta.getAsJsonArray("jars")) {
                String name = text(value.getAsJsonObject(), "file");
                if (!name.endsWith(".jar") || name.contains("\\") || List.of(name.split("/", -1)).stream()
                        .anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals(".."))) throw new IOException("嵌套 JAR 路径不安全");
                byte[] data = jarEntry(jar, name, (int) Math.min(budget[1], HubModInstaller.MAX_JAR));
                budget[1] -= data.length;
                Path nested = Files.createTempFile(path.getParent(), "nested-", ".tmp");
                try {
                    Files.write(nested, data);
                    verifyJar(nested, entry, depth + 1, budget, found);
                } finally {
                    Files.deleteIfExists(nested);
                }
            }
        }
    }

    private static byte[] jarEntry(ZipFile jar, String name, int maximum) throws IOException {
        var entry = jar.getEntry(name);
        if (entry == null || entry.isDirectory() || entry.getSize() > maximum
                || jar.stream().filter(file -> file.getName().equals(name)).limit(2).count() != 1) {
            throw new IOException("JAR 内容缺失、重复或过大：" + name);
        }
        try (var in = jar.getInputStream(entry)) {
            byte[] data = in.readNBytes(maximum + 1);
            if (data.length > maximum) throw new IOException("JAR 内容超出大小限制：" + name);
            return data;
        }
    }

    private List<Entry> readCatalog(byte[] bytes) throws IOException {
        try {
            var root = json(bytes);
            var rows = root.getAsJsonArray("mods");
            if (number(root, "schema") != 1 || rows.isEmpty() || rows.size() > HubModInstaller.MAX_CHANGES) throw new IllegalArgumentException();
            var files = new HashSet<String>();
            var releases = new LinkedHashMap<String, Map<String, Entry>>();
            var entries = new ArrayList<Entry>();
            for (var value : rows) {
                var row = value.getAsJsonObject();
                String id = text(row, "id"), file = text(row, "fileName"), category = text(row, "category");
                String packageId = row.has("packageId") ? text(row, "packageId") : id;
                String version = text(row, "version"), digest = text(row, "sha256");
                int size = number(row, "bytes");
                var games = strings(row.getAsJsonArray("minecraft"));
                var requires = strings(row.getAsJsonArray("requires"));
                URI url = HubUpdateTransport.sameOrigin(source, URI.create(text(row, "url")));
                if (!HubModInstaller.modId(id) || !HubModInstaller.modId(packageId) || PROTECTED.contains(id) || PROTECTED.contains(packageId)
                        || !version.matches("[a-zA-Z0-9][a-zA-Z0-9.+_-]{0,95}") || !HubModInstaller.jarName(file)
                        || !files.add(file.toLowerCase(Locale.ROOT)) || !url.getRawPath().equals(source.resolve(file).getRawPath())
                        || url.getRawQuery() != null || !HubModInstaller.validSha(digest) || size < 1 || size > HubModInstaller.MAX_JAR
                        || games.isEmpty() || !Set.of("building", "core", "recommended").contains(category)) throw new IllegalArgumentException();
                var entry = new Entry(id, packageId, version, text(row, "name"), category, text(row, "summary"), requires, games, file, url, size, digest);
                for (String game : games) {
                    if (releases.computeIfAbsent(game, key -> new LinkedHashMap<>()).putIfAbsent(id, entry) != null) throw new IllegalArgumentException();
                }
                entries.add(entry);
            }
            for (var gameCatalog : releases.values()) {
                var checked = new HashSet<String>();
                for (String id : gameCatalog.keySet()) checkDependencies(id, gameCatalog, checked, new HashSet<>());
            }
            return List.copyOf(entries);
        } catch (RuntimeException error) {
            throw new IOException("插件目录格式或下载地址无效", error);
        }
    }

    private static void checkDependencies(String id, Map<String, Entry> entries, Set<String> checked, Set<String> visiting) {
        if (checked.contains(id)) return;
        var current = entries.get(id);
        if (current == null || !visiting.add(id)) throw new IllegalArgumentException("缺失或循环的模组依赖：" + id);
        for (String dependency : current.requires) checkDependencies(dependency, entries, checked, visiting);
        visiting.remove(id);
        checked.add(id);
    }

    private static JsonObject json(byte[] data) { return JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject(); }
    private static String text(JsonObject row, String key) { return text(row.get(key)); }
    private static String text(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
        String string = value.getAsString();
        if (string.isBlank() || string.length() > 240 || string.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
        return string;
    }
    private static int number(JsonObject row, String key) {
        var field = row.getAsJsonPrimitive(key);
        if (!field.isNumber()) throw new IllegalArgumentException();
        return Integer.parseInt(field.getAsString());
    }
    private static List<String> strings(JsonArray array) {
        if (array.size() > HubModInstaller.MAX_CHANGES) throw new IllegalArgumentException();
        var unique = new LinkedHashSet<String>();
        for (var value : array) if (!unique.add(text(value))) throw new IllegalArgumentException();
        return List.copyOf(unique);
    }
    private static Version version(String value) {
        try { return Version.parse(value); }
        catch (Exception error) { throw new IllegalArgumentException("无效的模组版本：" + value, error); }
    }

    private static int compare(Installed local, Entry candidate) {
        int precedence = local.version.compareTo(version(candidate.version));
        if (precedence != 0 || !candidate.id.equals("litematica-printer")) return precedence;
        var installed = EMT_BUILD.matcher(local.version.getFriendlyString());
        var offered = EMT_BUILD.matcher(candidate.version);
        if (!installed.matches() || !offered.matches() || !installed.group(2).equals(offered.group(2))) return precedence;
        int date = Integer.compare(Integer.parseInt(installed.group(1)), Integer.parseInt(offered.group(1)));
        if (date != 0) return date;
        return Integer.compare(installed.group(3) == null ? 0 : Integer.parseInt(installed.group(3)),
            offered.group(3) == null ? 0 : Integer.parseInt(offered.group(3)));
    }
}
