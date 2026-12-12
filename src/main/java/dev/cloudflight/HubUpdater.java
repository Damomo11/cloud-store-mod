package dev.cloudflight;

import dev.cloudflight.compat.MinecraftCompat;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;
import java.util.zip.ZipFile;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.minecraft.client.Minecraft;

/** Downloads to a staging directory; a small JDK-only worker applies after exit. */
public final class HubUpdater {
    private static final int MAX_JAR = 64 * 1024 * 1024;
    private static final int MAX_HISTORY = 512 * 1024;
    private static final long CHECK_INTERVAL_MS = 60_000;
    public static final String UPDATE_SOURCE = BuildTarget.UPDATE_SOURCE;
    static final String BETA_SOURCE = secureUri(UPDATE_SOURCE).resolve("../beta/latest.json").toString();
    public record UpdateRecord(String version, String date, String notes) {}
    private record Release(String version, URI url, String sha256, String notes, long bytes) {}
    private final FlightClient app;
    private final Path directory, plan;
    private final String current;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r,"muyu-update"); t.setDaemon(true); return t; });
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    private volatile List<UpdateRecord> history = List.of();
    private volatile boolean betaEnabled;
    private volatile long channelGeneration;
    private volatile boolean busy;
    private volatile String status = "准备检查更新", notes = "";
    private volatile Release latest;
    private long nextCheck;
    private Process installer;
    private String startupMessage = "";
    private String seenVersion = "";

    HubUpdater(FlightClient app, Path root) {
        this.app = app; directory = root.resolve("updates"); plan = directory.resolve("pending.properties");
        current = FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString();
        betaEnabled = Files.isRegularFile(directory.resolve("beta.enabled"), LinkOption.NOFOLLOW_LINKS);
        try {
            Path seen = directory.resolve("seen-version.txt");
            if (Files.isRegularFile(seen) && Files.size(seen) <= 256) seenVersion = Files.readString(seen).strip();
        } catch (IOException error) { status = "更新提示记录读取失败，将重新显示版本说明"; }
        try {
            try (InputStream stream = HubUpdater.class.getResourceAsStream("/assets/flight_console/update-history.json")) {
                if (stream != null) {
                    byte[] bytes = stream.readNBytes(MAX_HISTORY+1);
                    if (bytes.length > MAX_HISTORY) throw new IOException("版本历史过大");
                    history = visibleHistory(parseHistory(JsonParser.parseString(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray()));
                }
            }
            if (Files.exists(plan)) {
                Properties pending = readProperties(plan);
                String version = pending.getProperty("version", "");
                if (Version.parse(current).compareTo(Version.parse(version)) >= 0) {
                    startupMessage = "TSL Hub 已更新至 " + current;
                    notes = current.equals(version) ? pending.getProperty("notes", "") :
                        history.stream().filter(row -> row.version().equals(current)).map(UpdateRecord::notes).findFirst().orElse("");
                    status = startupMessage;
                    Files.deleteIfExists(plan);
                } else if (!betaEnabled && isBeta(version)) {
                    Files.deleteIfExists(plan);
                    status = "已取消待安装的 Beta 版";
                } else if (Files.exists(directory.resolve("install-error.txt"))) {
                    status = "上次更新未完成，请查看更新详情";
                    notes = Files.readString(directory.resolve("install-error.txt"));
                } else status = "已下载 " + version + "，请完全退出并重启 Minecraft 客户端后生效";
                armInstaller();
            }
        } catch (Exception error) { status = "更新记录读取失败：" + FlightClient.message(error); }
    }
    public String current() { return current; }
    public String source() { return betaEnabled ? BETA_SOURCE : UPDATE_SOURCE; }
    public boolean betaEnabled() { return betaEnabled; }
    private static boolean isBeta(String version) { return version.contains("-beta."); }
    private List<UpdateRecord> visibleHistory(List<UpdateRecord> rows) {
        return betaEnabled ? rows : rows.stream().filter(row -> !isBeta(row.version())).toList();
    }
    public synchronized void setBetaEnabled(boolean enabled) throws IOException {
        if (enabled == betaEnabled) return;
        Path flag = directory.resolve("beta.enabled");
        if (enabled) HubCloudSettings.write(flag,"true\n");
        else Files.deleteIfExists(flag);
        // An HTTP response or main-thread callback from the previous channel cannot stage a new plan.
        channelGeneration++;
        betaEnabled = enabled;
        busy = false;
        latest = null;
        notes = "";
        nextCheck = 0;
        history = visibleHistory(history);
        status = enabled ? "已开启 Beta 模式，将接收正式版和测试版" : "已关闭 Beta 模式，仅接收正式版";
        if (!enabled) {
            Properties prepared = pending();
            if (prepared != null && isBeta(prepared.getProperty("version",""))) Files.deleteIfExists(plan);
        }
    }
    public List<UpdateRecord> history() { return history; }
    public boolean releaseNoticePending() { return !current.equals(seenVersion); }
    public boolean firstOpen() { return seenVersion.isEmpty(); }
    public UpdateRecord currentRelease() {
        return history.stream().filter(row -> row.version().equals(current)).findFirst()
            .orElse(new UpdateRecord(current, "", "云仓取货与合成、日常助手及自动更新。"));
    }
    public void acknowledgeReleaseNotice() throws IOException {
        HubCloudSettings.write(directory.resolve("seen-version.txt"), current);
        seenVersion = current;
    }
    public boolean busy() { return busy; }
    public boolean hasUpdate() { return latest != null || Files.exists(plan); }
    public boolean hasPendingUpdate() { return Files.exists(plan); }
    public String latestVersion() { return latest == null ? "" : latest.version(); }
    public String status() { return status; }
    public String notes() { return notes; }
    void tick() {
        if (!startupMessage.isEmpty() && Minecraft.getInstance().player != null) {
            String message = startupMessage;
            startupMessage = "";
            MinecraftCompat.chat(Minecraft.getInstance()).addClientSystemMessage(net.minecraft.network.chat.Component.literal(message + (notes.isEmpty() ? "" : " · " + notes)));
            app.notifyUser(message);
        }
        if (!busy && System.currentTimeMillis() >= nextCheck) check();
    }
    public synchronized void check() {
        if (busy) throw new IllegalStateException("正在检查或下载更新");
        long generation = channelGeneration;
        boolean includeBeta = betaEnabled;
        URI manifest = secureUri(source());
        busy = true; status = "正在检查更新…"; nextCheck = System.currentTimeMillis() + CHECK_INTERVAL_MS;
        org.slf4j.LoggerFactory.getLogger("flight_console").info("Checking TSL Hub update (current {})",current);
        worker.execute(() -> {
            try {
                if (generation != channelGeneration) return;
                JsonObject json = JsonParser.parseString(new String(fetch(manifest,64000),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                if (generation != channelGeneration) return;
                if (!"flight_console".equals(HubCloudApi.text(json,"modId","")) || !supportsMinecraft(json.get("minecraft"))) throw new IOException("更新清单不适用于 TSL Hub / Minecraft " + BuildTarget.MINECRAFT);
                String version = HubCloudApi.text(json,"version","");
                if (!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-beta\\.[1-9][0-9]*)?") || !includeBeta && isBeta(version))
                    throw new IOException("更新版本与所选通道不符");
                List<UpdateRecord> records = json.has("history") && json.get("history").isJsonArray()
                    ? parseHistory(json.getAsJsonArray("history")) : List.of();
                String historyUrl=HubCloudApi.text(json,"historyUrl","");
                if(!historyUrl.isEmpty())try{
                    URI archive=secureUri(historyUrl);
                    if(!manifest.getHost().equalsIgnoreCase(archive.getHost())||manifest.getPort()!=archive.getPort())throw new IOException("版本历史必须来自同一更新服务器");
                    var full=JsonParser.parseString(new String(fetch(archive,MAX_HISTORY),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonArray();
                    records=mergeHistory(parseHistory(full),records);
                }catch(Exception error){org.slf4j.LoggerFactory.getLogger("flight_console").warn("Could not refresh complete update history; retained existing records",error);}
                synchronized (this) {
                    if (generation != channelGeneration) return;
                    history = visibleHistory(mergeHistory(records,history));
                    notes = HubCloudApi.text(json,"notes","");
                    Properties prepared = pending();
                    if (!newer(version,prepared)) { keepPrepared(prepared); busy = false; return; }
                }
                String digest = HubCloudApi.text(json,"sha256","");
                long bytes = HubCloudApi.number(json,"bytes",0);
                if (!digest.matches("[a-fA-F0-9]{64}") || bytes < 1 || bytes > MAX_JAR) throw new IOException("更新清单缺少有效的 SHA-256 或文件大小");
                Release release = new Release(version,secureUri(HubCloudApi.text(json,"url","")),digest.toLowerCase(Locale.ROOT),HubCloudApi.text(json,"notes",""),bytes);
                Minecraft.getInstance().execute(() -> {
                    if (generation != channelGeneration) return;
                    busy = false; latest = release; notes = release.notes(); status = "发现新版 " + release.version(); app.notifyUser(status);
                    try { download(); } catch (RuntimeException error) { status = FlightClient.message(error); }
                });
            } catch (Exception error) {
                synchronized (this) {
                    if (generation != channelGeneration) return;
                    status = "检查更新失败：" + FlightClient.message(error) + (Files.exists(plan) ? "；待安装更新已保留" : ""); busy = false;
                }
                org.slf4j.LoggerFactory.getLogger("flight_console").warn(status,error);
            }
        });
    }
    public synchronized void download() {
        if (latest == null) throw new IllegalStateException("请先检查新版本");
        if (busy) throw new IllegalStateException("正在处理更新");
        long generation = channelGeneration;
        Release release = latest; busy = true; status = "正在下载 " + release.version() + "…";
        worker.execute(() -> {
            Path temporary = null;
            boolean committed = false;
            String phase = "准备更新失败：";
            try {
                synchronized (this) {
                    if (generation != channelGeneration) return;
                    Properties prepared = pending();
                    if (!newer(release.version(),prepared)) { keepPrepared(prepared); return; }
                }
                Path installed = installedJar();
                phase = "下载更新失败：";
                byte[] bytes = fetch(release.url(),(int)release.bytes());
                if (generation != channelGeneration) return;
                if (bytes.length != release.bytes() || !sha256(bytes).equals(release.sha256())) throw new IOException("更新包大小或 SHA-256 校验失败");
                Files.createDirectories(directory); temporary = Files.createTempFile(directory,"download-",".tmp"); Files.write(temporary,bytes);
                validateJar(temporary,release.version());
                String previousSha256 = sha256(Files.readAllBytes(installed));
                synchronized (this) {
                    if (generation != channelGeneration) return;
                    Properties prepared = pending();
                    if (!newer(release.version(),prepared)) { keepPrepared(prepared); return; }
                    if (prepared != null && (!installed.equals(Path.of(prepared.getProperty("target","")).toRealPath()) ||
                            !previousSha256.equals(prepared.getProperty("previousSha256",""))))
                        throw new IOException("已安装插件与原待安装记录不一致，请完全退出客户端后核对");
                    Path staged = directory.resolve("muyu-hub-" + release.sha256() + ".jar");
                    Files.move(temporary,staged,StandardCopyOption.REPLACE_EXISTING); temporary = null;
                    Properties pending = new Properties();
                    pending.setProperty("version",release.version()); pending.setProperty("sha256",release.sha256()); pending.setProperty("notes",release.notes());
                    pending.setProperty("target",installed.toString()); pending.setProperty("source",staged.toString());
                    pending.setProperty("previousSha256",previousSha256);
                    StringWriter text = new StringWriter(); pending.store(text,"Muyu Hub update"); HubCloudSettings.write(plan,text.toString());
                    committed = true; latest = null;
                    armInstaller();
                    status = "已下载并校验 " + release.version() + "，请完全退出并重启 Minecraft 客户端后生效";
                    org.slf4j.LoggerFactory.getLogger("flight_console").info("TSL Hub {} downloaded and verified; installer waits for client process exit",release.version());
                    Minecraft.getInstance().execute(() -> { if (generation == channelGeneration) app.notifyUser(status); });
                }
            } catch (Exception error) {
                synchronized (this) {
                    if (generation != channelGeneration) return;
                    status = (committed ? "更新包已下载，安装程序启动失败：" : phase) + FlightClient.message(error) +
                        (!committed && Files.exists(plan) ? "；原待安装更新已保留" : "");
                }
                org.slf4j.LoggerFactory.getLogger("flight_console").warn(status,error);
            }
            finally {
                if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
                synchronized (this) { if (generation == channelGeneration) busy = false; }
            }
        });
    }
    private Properties pending() throws IOException { return Files.exists(plan) ? readProperties(plan) : null; }
    private boolean newer(String version,Properties prepared) throws Exception {
        Version candidate = Version.parse(version);
        return candidate.compareTo(Version.parse(current)) > 0 &&
            (prepared == null || candidate.compareTo(Version.parse(prepared.getProperty("version",""))) > 0);
    }
    private void keepPrepared(Properties prepared) throws Exception {
        latest = null;
        if (prepared == null) { status = "当前已是最新版本 " + current; return; }
        notes = prepared.getProperty("notes","");
        armInstaller();
        status = "已下载 " + prepared.getProperty("version","") + "，未发现更高版本；请完全退出并重启 Minecraft 客户端后生效";
    }
    void stopping() {
        try { armInstaller(); } catch (Exception error) {
            try { HubCloudSettings.write(directory.resolve("install-error.txt"),"启动更新安装失败：" + FlightClient.message(error)); }
            catch (IOException ignored) { }
        }
    }
    private synchronized void armInstaller() throws Exception {
        if (!Files.exists(plan) || (installer != null && installer.isAlive())) return;
        Properties pending = readProperties(plan);
        if (!betaEnabled && isBeta(pending.getProperty("version",""))) return;
        if (Version.parse(current).compareTo(Version.parse(pending.getProperty("version", ""))) >= 0) return;
        installer = HubUpdateInstaller.launch(plan);
    }
    private Path installedJar() throws Exception {
        var origins = FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getOrigin().getPaths();
        if (origins.size() != 1) throw new IOException("当前运行位置不支持自动替换，请手动更新");
        Path path;
        try { path = origins.getFirst().toRealPath(); }
        catch (NoSuchFileException error) { throw new IOException("运行中的插件文件已被移动或替换，请完全退出并重启 Minecraft 客户端后重试",error); }
        if (!Files.isRegularFile(path) || !path.toString().endsWith(".jar") || !path.getParent().getFileName().toString().equals("mods")) throw new IOException("请在普通 mods 目录安装 Muyu Hub 后使用自动更新");
        return path;
    }
    private byte[] fetch(URI uri,int maximum) throws Exception {
        return HubUpdateTransport.fetch(http,uri,maximum);
    }
    static URI secureUri(String text) { return HubUpdateTransport.secureUri(text); }
    static String sha256(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    private static void validateJar(Path jar,String version) throws Exception {
        try (ZipFile file = new ZipFile(jar.toFile())) {
            var entry = file.getEntry("fabric.mod.json"); if (entry==null) throw new IOException("更新包缺少模组信息");
            try (InputStream stream = file.getInputStream(entry)) {
                byte[] bytes = stream.readNBytes(64001); if (bytes.length>64000) throw new IOException("更新包元数据过大");
                JsonObject meta = JsonParser.parseString(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                if (!"flight_console".equals(HubCloudApi.text(meta,"id","")) || !version.equals(HubCloudApi.text(meta,"version","")) ||
                        !meta.has("depends") || !supportsMinecraft(meta.getAsJsonObject("depends").get("minecraft"))) throw new IOException("更新包模组 ID、版本或游戏版本不匹配");
            }
        }
    }
    static boolean supportsMinecraft(JsonElement versions) {
        if (versions == null) return false;
        if (versions.isJsonPrimitive() && versions.getAsJsonPrimitive().isString())
            return BuildTarget.MINECRAFT.equals(versions.getAsString());
        if (versions.isJsonArray()) {
            for (JsonElement version : versions.getAsJsonArray())
                if (version.isJsonPrimitive() && version.getAsJsonPrimitive().isString()
                        && BuildTarget.MINECRAFT.equals(version.getAsString())) return true;
        }
        return false;
    }
    private static List<UpdateRecord> parseHistory(JsonArray records) {
        List<UpdateRecord> result = new ArrayList<>();
        for (JsonElement value : records) {
            if (!value.isJsonObject()) continue;
            JsonObject row = value.getAsJsonObject();
            String version = HubCloudApi.text(row, "version", "");
            if (version.isBlank()) continue;
            result.add(new UpdateRecord(version, HubCloudApi.text(row, "date", ""), HubCloudApi.text(row, "notes", "")));
        }
        return List.copyOf(result);
    }
    private static List<UpdateRecord> mergeHistory(List<UpdateRecord> primary,List<UpdateRecord> fallback){
        var result=new LinkedHashMap<String,UpdateRecord>();
        for(var row:primary)result.putIfAbsent(row.version(),row);
        for(var row:fallback)result.putIfAbsent(row.version(),row);
        return List.copyOf(result.values());
    }
    private static Properties readProperties(Path path) throws IOException {
        if (Files.size(path)>100000) throw new IOException("更新记录过大");
        Properties result = new Properties(); try (Reader reader = Files.newBufferedReader(path)) { result.load(reader); } return result;
    }
}
