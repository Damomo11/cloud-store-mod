package dev.cloudflight;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;

/** A plan entry and its JDK-only executor, shipped as one class to the exit process. */
public record HubModInstaller(String action, String id, String fileName, String sha256,
        String previousFile, String previousSha256, String targetSha256, List<String> requires) {
    static final int MAX_JAR = 64 * 1024 * 1024;
    static final int MAX_CHANGES = 128;
    static final int MAX_JSON = 256 * 1024;
    static final String PLAN = "pending-mods.json", ERROR = "install-error.txt";
    static final String INSTALL = "INSTALL", UPDATE = "UPDATE", REMOVE = "REMOVE";
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Pattern JAR = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._+-]{0,159}\\.jar");
    private static final Pattern DEVICE = Pattern.compile("(?i:con|prn|aux|nul|com[0-9]|lpt[0-9])");
    private static final Pattern SHA = Pattern.compile("[a-f0-9]{64}");
    private static final String HEADER = "{\"schema\":1,\"changes\":[";
    private static final Pattern ROW = Pattern.compile("\\{\"action\":\"(INSTALL|UPDATE|REMOVE)\",\"id\":\"([^\"]*)\","
        + "\"fileName\":\"([^\"]*)\",\"sha256\":\"([^\"]*)\",\"previousFile\":\"([^\"]*)\","
        + "\"previousSha256\":\"([^\"]*)\",\"targetSha256\":\"([^\"]*)\",\"requires\":\\[(.*)]}");

    public HubModInstaller {
        requires = List.copyOf(requires);
        if (!modId(id) || requires.size() > MAX_CHANGES || requires.stream().anyMatch(dep -> !modId(dep) || dep.equals(id))) {
            throw new IllegalArgumentException("无效的模组 ID 或依赖");
        }
        boolean valid = switch (action) {
            case INSTALL -> jarName(fileName) && validSha(sha256) && previousFile.isEmpty() && previousSha256.isEmpty()
                && (targetSha256.isEmpty() || validSha(targetSha256));
            case UPDATE -> jarName(fileName) && validSha(sha256) && jarName(previousFile) && validSha(previousSha256)
                && targetSha256.isEmpty() && (fileName.equals(previousFile) || !fileName.equalsIgnoreCase(previousFile));
            case REMOVE -> fileName.isEmpty() && sha256.isEmpty() && jarName(previousFile) && validSha(previousSha256)
                && targetSha256.isEmpty() && requires.isEmpty();
            default -> false;
        };
        if (!valid) throw new IllegalArgumentException("无效的模组操作：" + id);
    }

    static boolean modId(String value) { return ID.matcher(value).matches(); }
    static boolean validSha(String value) { return SHA.matcher(value).matches(); }
    static boolean jarName(String value) {
        return JAR.matcher(value).matches() && !DEVICE.matcher(value.substring(0, value.indexOf('.'))).matches();
    }

    static Path directory(Path path) throws IOException {
        if (!Files.isDirectory(path, NOFOLLOW)) throw new IOException("目录不存在或为符号链接：" + path);
        return path.toRealPath();
    }

    static List<HubModInstaller> readPlan(Path plan) throws IOException {
        if (Files.notExists(plan, NOFOLLOW)) return List.of();
        if (!Files.isRegularFile(plan, NOFOLLOW) || Files.size(plan) > MAX_JSON) throw new IOException("待生效计划无效或过大");
        byte[] bytes;
        try (var input = Files.newInputStream(plan, NOFOLLOW)) { bytes = input.readNBytes(MAX_JSON + 1); }
        if (bytes.length > MAX_JSON) throw new IOException("待生效计划过大");
        var lines = new String(bytes, StandardCharsets.UTF_8).lines().toList();
        int last = lines.size() - 1;
        if (last < 1 || last > MAX_CHANGES + 1 || !lines.getFirst().equals(HEADER) || !lines.getLast().equals("]}")) {
            throw new IOException("待生效计划格式无效");
        }
        var changes = new ArrayList<HubModInstaller>();
        try {
            for (int index = 1; index < last; index++) {
                String line = lines.get(index);
                if (index < last - 1 && line.endsWith(",")) line = line.substring(0, line.length() - 1);
                else if (index < last - 1) throw new IOException("待生效计划缺少分隔符");
                var row = ROW.matcher(line);
                if (!row.matches()) throw new IOException("待生效计划操作无效");
                var requires = new ArrayList<String>();
                if (!row.group(8).isEmpty()) {
                    for (String token : row.group(8).split(",", -1)) {
                        if (token.length() < 2 || !token.startsWith("\"") || !token.endsWith("\"")) throw new IOException("待生效计划依赖无效");
                        requires.add(token.substring(1, token.length() - 1));
                    }
                }
                changes.add(new HubModInstaller(row.group(1), row.group(2), row.group(3), row.group(4), row.group(5),
                    row.group(6), row.group(7), requires));
            }
            validatePlan(changes);
        } catch (IllegalArgumentException error) {
            throw new IOException("待生效计划无效：" + error.getMessage(), error);
        }
        return List.copyOf(changes);
    }

    private static void validatePlan(List<HubModInstaller> changes) throws IOException {
        if (changes.size() > MAX_CHANGES) throw new IOException("待生效操作过多");
        var ids = new HashSet<String>();
        var names = new HashSet<String>();
        for (var entry : changes) {
            if (!ids.add(entry.id) || (!entry.fileName.isEmpty() && !names.add(entry.fileName.toLowerCase(Locale.ROOT)))
                    || (!entry.previousFile.isEmpty() && !entry.previousFile.equals(entry.fileName)
                    && !names.add(entry.previousFile.toLowerCase(Locale.ROOT)))) {
                throw new IOException("待生效操作的模组或文件名冲突：" + entry.id);
            }
        }
    }

    static void writePlan(Path plan, List<HubModInstaller> changes) throws IOException {
        validatePlan(changes);
        if (changes.isEmpty()) {
            Files.deleteIfExists(plan);
            return;
        }
        var rows = new ArrayList<String>();
        for (var change : changes) {
            String requires = change.requires.isEmpty() ? "" : "\"" + String.join("\",\"", change.requires) + "\"";
            rows.add("{\"action\":\"%s\",\"id\":\"%s\",\"fileName\":\"%s\",\"sha256\":\"%s\","
                .formatted(change.action, change.id, change.fileName, change.sha256)
                + "\"previousFile\":\"%s\",\"previousSha256\":\"%s\",\"targetSha256\":\"%s\",\"requires\":[%s]}"
                .formatted(change.previousFile, change.previousSha256, change.targetSha256, requires));
        }
        String text = HEADER + "\n" + String.join(",\n", rows) + "\n]}\n";
        if (text.length() > MAX_JSON) throw new IOException("待生效计划过大");
        writeText(plan, text);
    }

    static void writeText(Path target, String text) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".mod-manager-", ".tmp");
        try {
            Files.writeString(temporary, text);
            replace(temporary, target);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void replace(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static String digest(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW)) throw new IOException("不是普通 JAR 文件：" + file.getFileName());
        try (var stream = new DigestInputStream(Files.newInputStream(file, NOFOLLOW), MessageDigest.getInstance("SHA-256"))) {
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            for (int count; (count = stream.read(buffer)) != -1;) {
                if ((total += count) > MAX_JAR) throw new IOException("JAR 文件过大：" + file.getFileName());
            }
            return HexFormat.of().formatHex(stream.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    static String fingerprint(Path file) throws IOException {
        return Files.notExists(file, NOFOLLOW) ? "" : digest(file);
    }

    private static void verify(Path file, String expected) throws IOException {
        if (!fingerprint(file).equals(expected)) throw new IOException("文件在排队后被修改或移动，未覆盖：" + file.getFileName());
    }

    static Process launch(Path directory, Path mods) throws IOException {
        directory = directory(directory);
        Path log = directory.resolve("installer.log");
        if (!Files.notExists(log, NOFOLLOW) && !Files.isRegularFile(log, NOFOLLOW)) throw new IOException("安装日志路径不安全");
        Path helper = Files.createTempFile(directory, "installer-", ".jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(helper));
             var code = HubModInstaller.class.getResourceAsStream("HubModInstaller.class")) {
            if (code == null) throw new IOException("缺少模组安装程序");
            jar.putNextEntry(new JarEntry("dev/cloudflight/HubModInstaller.class"));
            code.transferTo(jar);
            jar.closeEntry();
        }
        String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", executable);
        return new ProcessBuilder(java.toString(), "-cp", helper.toString(), HubModInstaller.class.getName(),
            Long.toString(ProcessHandle.current().pid()), directory.toString(), mods.toAbsolutePath().toString())
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected parent PID, manager directory and mods directory");
        Path directory = directory(Path.of(args[1]));
        try {
            var parent = ProcessHandle.of(Long.parseLong(args[0]));
            if (parent.isPresent()) parent.get().onExit().get();
            try (var channel = FileChannel.open(directory.resolve("installer.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, NOFOLLOW);
                 var lock = channel.tryLock()) {
                if (lock != null) {
                    Path plan = directory.resolve(PLAN);
                    List<HubModInstaller> changes = readPlan(plan);
                    if (!changes.isEmpty() && Files.notExists(directory.resolve(ERROR), NOFOLLOW)) {
                        apply(directory, directory(Path.of(args[2])), plan, changes);
                    }
                }
            }
        } catch (Exception error) {
            StringBuilder message = new StringBuilder("插件变更未能生效：").append(error.getMessage());
            for (var suppressed : error.getSuppressed()) message.append("\n恢复失败：").append(suppressed.getMessage());
            writeText(directory.resolve(ERROR), message.toString());
            throw error;
        }
    }

    private static void apply(Path directory, Path mods, Path plan, List<HubModInstaller> changes) throws IOException {
        Path staged = null;
        var expected = new LinkedHashMap<Path, String>();
        for (var change : changes) {
            if (!change.sha256.isEmpty()) {
                if (staged == null) staged = directory(directory.resolve("staged"));
                verify(staged.resolve(change.sha256 + ".jar"), change.sha256);
                expected.put(mods.resolve(change.fileName), change.fileName.equals(change.previousFile) ? change.previousSha256 : change.targetSha256);
            }
            if (!change.previousFile.isEmpty()) expected.put(mods.resolve(change.previousFile), change.previousSha256);
        }
        for (var before : expected.entrySet()) verify(before.getKey(), before.getValue());

        var backups = new LinkedHashMap<Path, Path>();
        var copies = new LinkedHashMap<Path, Path>();
        var modified = new LinkedHashMap<Path, String>();
        try {
            if (expected.values().stream().anyMatch(value -> !value.isEmpty())) {
                Path backupRoot = directory.resolve("backups");
                if (Files.notExists(backupRoot, NOFOLLOW)) Files.createDirectory(backupRoot);
                Path batch = Files.createTempDirectory(directory(backupRoot), "batch-");
                for (var before : expected.entrySet()) {
                    if (before.getValue().isEmpty()) continue;
                    Path backup = batch.resolve(before.getKey().getFileName());
                    Files.copy(before.getKey(), backup, NOFOLLOW);
                    verify(backup, before.getValue());
                    backups.put(before.getKey(), backup);
                }
            }
            for (var change : changes) {
                if (change.sha256.isEmpty()) continue;
                Path temporary = Files.createTempFile(mods, ".hub-mod-", ".tmp");
                copies.put(mods.resolve(change.fileName), temporary);
                Files.copy(staged.resolve(change.sha256 + ".jar"), temporary, StandardCopyOption.REPLACE_EXISTING, NOFOLLOW);
                verify(temporary, change.sha256);
            }
            if (!changes.equals(readPlan(plan))) throw new IOException("待生效计划已更改，请重试");
            for (var change : changes) {
                if (!change.fileName.isEmpty()) {
                    Path target = mods.resolve(change.fileName);
                    verify(target, expected.get(target));
                    replace(copies.get(target), target);
                    modified.put(target, change.sha256);
                }
                if (!change.previousFile.isEmpty() && !change.previousFile.equals(change.fileName)) {
                    Path previous = mods.resolve(change.previousFile);
                    verify(previous, change.previousSha256);
                    Files.delete(previous);
                    modified.put(previous, "");
                }
            }
            Files.delete(plan);
        } catch (IOException error) {
            for (var applied : new ArrayList<>(modified.entrySet()).reversed()) {
                try {
                    restore(applied.getKey(), applied.getValue(), backups, expected);
                } catch (IOException rollback) {
                    error.addSuppressed(rollback);
                }
            }
            throw error;
        } finally {
            for (Path temporary : copies.values()) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException cleanup) { System.err.println(cleanup); }
            }
        }
    }

    private static void restore(Path target, String applied, Map<Path, Path> backups, Map<Path, String> expected) throws IOException {
        verify(target, applied);
        Path backup = backups.get(target);
        if (backup == null) Files.delete(target);
        else {
            Path temporary = Files.createTempFile(target.getParent(), ".hub-mod-rollback-", ".tmp");
            try {
                Files.copy(backup, temporary, StandardCopyOption.REPLACE_EXISTING, NOFOLLOW);
                verify(temporary, expected.get(target));
                replace(temporary, target);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }
}
