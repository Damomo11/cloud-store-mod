package net.minecraft.client;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Offline fixture. Never starts, attaches to, or controls the actual game. */
public final class Minecraft {
    private static final Minecraft INSTANCE = new Minecraft();
    public final ConcurrentLinkedQueue<Runnable> callbacks = new ConcurrentLinkedQueue<>();
    public Player player;
    public Object level, server = new Object();
    public Connection connection;
    public static Minecraft getInstance() { return INSTANCE; }
    public Connection getConnection() { return connection; }
    public Object getCurrentServer() { return server; }
    public void execute(Runnable callback) { callbacks.add(callback); }
    public void drain() { for (Runnable callback; (callback = callbacks.poll()) != null;) callback.run(); }
    public static final class Player {
        public Name getName() { return new Name(); }
        public java.util.UUID getUUID(){return java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");}
    }
    public static final class Name { public String getString() { return "FixturePlayer"; } }
    public static final class Connection {
        public final List<String> commands = new ArrayList<>();
        public Object getPlayerInfo(String name) { return null; }
        public void sendCommand(String command) { commands.add(command); }
    }
}
