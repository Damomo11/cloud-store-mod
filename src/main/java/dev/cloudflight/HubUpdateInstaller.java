package dev.cloudflight;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.jar.*;

/** Runs from its own small jar after Minecraft has exited, including on Windows. */
public final class HubUpdateInstaller {
    private HubUpdateInstaller() {}
    /** Start while the client is alive; installation waits for this JVM to exit. */
    static Process launch(Path plan) throws IOException {
        Path directory = plan.toAbsolutePath().getParent();
        Path helper = directory.resolve("installer-" + ProcessHandle.current().pid() + ".jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(helper));
             InputStream code = HubUpdateInstaller.class.getResourceAsStream("HubUpdateInstaller.class")) {
            if (code == null) throw new IOException("缺少更新安装程序");
            jar.putNextEntry(new JarEntry("dev/cloudflight/HubUpdateInstaller.class"));
            code.transferTo(jar); jar.closeEntry();
        }
        String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", executable);
        return new ProcessBuilder(java.toString(), "-cp", helper.toString(), "dev.cloudflight.HubUpdateInstaller",
                Long.toString(ProcessHandle.current().pid()), plan.toAbsolutePath().toString())
            .redirectErrorStream(true).redirectOutput(directory.resolve("installer.log").toFile()).start();
    }
    public static void main(String[] args) throws Exception {
        if (args.length!=2) throw new IllegalArgumentException("Expected parent PID and update plan");
        Path plan = Path.of(args[1]).toAbsolutePath(); Path directory = plan.getParent().toRealPath();
        try {
            ProcessHandle parent = ProcessHandle.of(Long.parseLong(args[0])).orElse(null);
            if (parent!=null) parent.onExit().get(24,java.util.concurrent.TimeUnit.HOURS);
            if (Files.notExists(plan)) return; // Cancelled while the client was still running.
            if (!plan.toRealPath().getParent().equals(directory)) throw new IOException("Invalid update plan path");
            if (Files.size(plan)>100000) throw new IOException("Update plan too large");
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(plan)) { properties.load(reader); }
            if (properties.getProperty("version","").contains("-beta.")
                    && !Files.isRegularFile(directory.resolve("beta.enabled"), LinkOption.NOFOLLOW_LINKS)) return;
            Path source = Path.of(properties.getProperty("source")).toRealPath();
            Path target = Path.of(properties.getProperty("target")).toRealPath();
            String expected = properties.getProperty("sha256",""), previous = properties.getProperty("previousSha256","");
            if (!source.getParent().equals(directory) || !target.getParent().getFileName().toString().equals("mods") ||
                    !source.toString().endsWith(".jar") || !target.toString().endsWith(".jar") || !expected.matches("[a-f0-9]{64}")) throw new IOException("Invalid update paths");
            if (Files.size(source)>64*1024*1024 || !digest(source).equals(expected)) throw new IOException("Staged file verification failed");
            if (digest(target).equals(expected)) return;
            if (!digest(target).equals(previous)) throw new IOException("Installed jar changed after staging; kept both files for review");
            Path backups = directory.resolve("backups"); Files.createDirectories(backups);
            Path backup = backups.resolve(Instant.now().toEpochMilli()+"-"+target.getFileName());
            Files.copy(target,backup);
            Path temporary = Files.createTempFile(target.getParent(),"muyu-update-",".tmp");
            try {
                Files.copy(source,temporary,StandardCopyOption.REPLACE_EXISTING);
                if (!digest(temporary).equals(expected)) throw new IOException("Copied file verification failed");
                IOException last = null;
                for (int attempt=0;attempt<30;attempt++) {
                    try {
                        try { Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                        catch (AtomicMoveNotSupportedException error) { Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING); }
                        last = null; break;
                    } catch (IOException error) { last = error; Thread.sleep(1000); }
                }
                if (last!=null) throw last;
                Files.deleteIfExists(directory.resolve("install-error.txt"));
            } finally { Files.deleteIfExists(temporary); }
        } catch (Exception error) {
            Files.writeString(directory.resolve("install-error.txt"),error.toString()); throw error;
        }
    }
    private static String digest(Path file) throws Exception {
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try (InputStream stream=Files.newInputStream(file)) { byte[] buffer=new byte[32768]; int n; while((n=stream.read(buffer))!=-1) hash.update(buffer,0,n); }
        return HexFormat.of().formatHex(hash.digest());
    }
}
