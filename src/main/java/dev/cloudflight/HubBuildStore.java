package dev.cloudflight;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;

/** One optional installation key per server and player. Never saved with public sessions. */
public final class HubBuildStore {
    private HubCloudApi client;
    private JsonObject snapshot = new JsonObject(), evidence;
    private String error = "", message = "";
    private long next, updated;
    private int revision;
    private boolean pending;

    void close() {
        client = null; snapshot = new JsonObject(); evidence = null;
        pending = false; updated = next = 0; message = error = ""; revision++;
    }
    void open(String server, UUID player) {
        close();
        if (!server.matches("[0-9a-f]{24}") || player == null) return;
        try {
            Path path = Path.of(System.getProperty("user.home"), ".config", "tsl-hub", "build-store", server, player + ".key");
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 100) return;
            if (Files.getFileStore(path).supportsFileAttributeView("posix") &&
                    Files.getPosixFilePermissions(path).stream().anyMatch(p -> !p.name().startsWith("OWNER_")))
                throw new IOException("配对密钥必须仅本人可读");
            client = HubCloudApi.privateWarehouse(Files.readString(path).strip());
        } catch (RuntimeException | IOException failure) { error = "建造共享仓配对文件无法读取，请检查文件权限"; }
    }
    HubCloudApi client() { return client; }
    public boolean paired() { return client != null; }
    public boolean busy() { return pending; }
    public int revision() { return revision; }
    public JsonObject snapshot() { return snapshot; }
    public JsonObject evidence() { return evidence; }
    public String error() { return error; }
    public String message() { return message; }
    public boolean fresh() { return updated > 0 && error.isEmpty() && System.currentTimeMillis() - updated < 12_000; }

    public void tick() {
        if (client != null && !pending && System.currentTimeMillis() >= next) refresh();
    }
    public void refresh() { request("status", null); }
    public void inspect(long id) {
        JsonObject body = new JsonObject(); body.addProperty("id", id);
        request("evidence", body);
    }
    public void act(String action, long id, String direction) {
        JsonObject body = new JsonObject();
        body.addProperty("requestId", UUID.randomUUID().toString());
        body.addProperty("action", action);
        if (id > 0) body.addProperty("id", id);
        if (action.equals("bind")) body.addProperty("direction", direction);
        if (action.equals("autoRestock")) body.addProperty("value", !HubCloudApi.flag(snapshot, "autoRestock"));
        request("action", body);
    }

    // OP polling has no access to the foreground inventory request or its cancellation token.
    private void request(String route, JsonObject body) {
        if (client == null || pending) return;
        HubCloudApi target = client;
        var connection = Minecraft.getInstance().getConnection();
        pending = true;
        CompletableFuture.runAsync(() -> {
            JsonObject response = null;
            String problem = "";
            try { response = target.request("/api/op/" + route, body); }
            catch (Exception e) { problem = FlightClient.message(e); }
            JsonObject data = response; String failure = problem;
            Minecraft.getInstance().execute(() -> {
                if (target != client || connection != Minecraft.getInstance().getConnection()) return;
                pending = false; revision++; error = failure;
                long now = System.currentTimeMillis();
                next = now + (failure.isEmpty() ? 2000 : 5000);
                if (data == null) { message = ""; return; }
                if (route.equals("evidence")) { evidence = data; return; }
                if (!data.has("bot") || !data.get("bot").isJsonObject() || !data.has("queue") || !data.get("queue").isJsonArray()) {
                    error = "共享仓状态不完整，请刷新"; return;
                }
                snapshot = data; updated = now;
                if (route.equals("action")) { message = "操作已受理，请查看任务结果"; evidence = null; }
            });
        });
    }
}
