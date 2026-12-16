package dev.cloudflight;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Preferences and verified sessions, isolated by game server, player and endpoint. */
public final class HubCloudSettings {
    public static final class Server {
        public String endpoint = HubCloudApi.DEFAULT_ENDPOINT;
        public String bot = "";
        public String sessionCookie = "";
        public String delegateRecipient = "";
        public boolean useBuildStore;
        public int tileSize = 48;
        public Set<String> favorites = new LinkedHashSet<>();
    }
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final class State { Map<String, Server> servers = new LinkedHashMap<>(); }
    private final Path file;
    private State state = new State();
    private String warning = "";
    HubCloudSettings(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            if (Files.size(file) > 1_000_000) throw new IOException("设置文件过大");
            state = JSON.fromJson(Files.readString(file), State.class);
            if (state == null || state.servers == null || state.servers.size() > 256) throw new IOException("设置格式错误");
            for (var entry : state.servers.entrySet()) {
                if (!entry.getKey().matches("[a-f0-9]{24}/[A-Za-z0-9_-]{3,36}")) throw new IOException("无效的账户配置");
                Server server = Objects.requireNonNull(entry.getValue());
                var endpoint = HubCloudApi.endpoint(server.endpoint);
                if ("https".equalsIgnoreCase(endpoint.getScheme()) && HubCloudApi.officialEndpoint(server.endpoint)) {
                    server.endpoint = HubCloudApi.DEFAULT_ENDPOINT;
                    server.sessionCookie = "";
                }
                if (server.bot == null || (!server.bot.isEmpty() && !server.bot.matches("[A-Za-z0-9_]{3,16}")) || server.favorites == null)
                    throw new IOException("云仓配置格式错误");
                if (server.sessionCookie == null || (!server.sessionCookie.isEmpty() && !server.sessionCookie.matches("cs_sid=[A-Za-z0-9_-]{1,256}")))
                    server.sessionCookie = "";
                if (!HubWarehouse.validPlayerIdInput(server.delegateRecipient)) server.delegateRecipient = "";
                if (server.tileSize < 32 || server.tileSize > 64) server.tileSize = 48;
            }
        } catch (Exception error) { state = new State(); warning = "云仓设置读取失败，原文件已保留。"; }
    }
    Server get(String scope) { return state.servers.computeIfAbsent(scope, ignored -> new Server()); }
    String warning() { return warning; }
    void save() throws IOException {
        if (!warning.isEmpty()) throw new IOException(warning);
        if (state.servers.size() > 256) throw new IOException("账户配置已满");
        write(file, JSON.toJson(state));
    }
    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "muyu-", ".tmp");
        try {
            if (Files.getFileStore(temporary).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(temporary, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            Files.writeString(temporary, text);
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException error) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
