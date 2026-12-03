package dev.cloudflight;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Only local coordinates and flight results are persisted. No account credentials. */
public final class FlightData {
    public record Point(double x, double y, double z) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > 29_999_000 || Math.abs(z) > 29_999_000 || y < -2048 || y > 4096)
                throw new IllegalArgumentException("坐标超出范围或不是有效数字");
        }
        public double distance(Point other) { return Math.hypot(x - other.x, z - other.z); }
        public String label() { return String.format(Locale.ROOT, "%.2f  %.2f  %.2f", x, y, z); }
        public static Point parse(String x, String y, String z) {
            try { return new Point(Double.parseDouble(x.strip()), Double.parseDouble(y.strip()), Double.parseDouble(z.strip())); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("请输入有效的 X、Y、Z 数字"); }
        }
        public static Point pasted(String text) {
            String value = text.strip();
            boolean command = value.startsWith("/tp ") || value.startsWith("/teleport ") || value.contains(" run tp ");
            if (value.contains(" run tp ")) value = value.substring(value.lastIndexOf(" run tp ") + 8);
            else if (value.startsWith("/tp ")) value = value.substring(4);
            else if (value.startsWith("/teleport ")) value = value.substring(10);
            value = value.replace('，', ' ').replace(',', ' ').replaceAll("(?i)[XYZ]\\s*[:=：]\\s*", " ");
            String[] parts = value.strip().split("\\s+");
            int first = command && parts.length > 0 && !parts[0].matches("[-+0-9.].*") ? 1 : 0;
            if (parts.length - first != 3 && !(command && parts.length - first == 5))
                throw new IllegalArgumentException("粘贴内容需要包含 X Y Z 三项绝对坐标");
            return parse(parts[first], parts[first + 1], parts[first + 2]);
        }
    }

    public record Place(String id, String name, Point point, Boolean adaptiveHeight) {
        public boolean automaticHeight() { return !Boolean.FALSE.equals(adaptiveHeight); }
    }
    public record Visit(String id, String name, Point point, long at, String result, double seconds, Boolean adaptiveHeight) {
        public boolean automaticHeight() { return !Boolean.FALSE.equals(adaptiveHeight); }
    }
    public static final class Context {
        public List<Place> favorites = new ArrayList<>();
        public List<Visit> history = new ArrayList<>();
        public Point draft;
        public String draftName = "";
        public Boolean draftAdaptiveHeight;
        public boolean automaticHeight() { return !Boolean.FALSE.equals(draftAdaptiveHeight); }
    }
    private static final class State {
        int version = 1;
        Map<String, Context> contexts = new LinkedHashMap<>();
        FlightOptions options = FlightOptions.DEFAULT;
    }
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private State state = new State();
    private String warning = "";

    public FlightData(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            if (Files.size(file) > 2_000_000) throw new IOException("文件过大");
            State loaded = GSON.fromJson(Files.readString(file), State.class);
            if (loaded == null || loaded.version != 1 || loaded.contexts == null) throw new JsonParseException("格式错误");
            if (loaded.options == null) loaded.options = FlightOptions.DEFAULT;
            for (Context context : loaded.contexts.values()) {
                if (context == null || context.favorites == null || context.history == null) throw new JsonParseException("列表无效");
                for (Place place : context.favorites) validate(place.id(), place.name(), place.point());
                for (Visit visit : context.history) {
                    validate(visit.id(), visit.name(), visit.point());
                    if (visit.result() == null || !Double.isFinite(visit.seconds()) || visit.seconds() < 0) throw new JsonParseException("历史记录无效");
                }
                if (context.draftName == null) context.draftName = "";
            }
            state = loaded;
        } catch (IOException | RuntimeException error) {
            warning = "坐标文件无法读取；已保留原文件，本次禁止覆盖。";
        }
    }

    private static void validate(String id, String name, Point point) {
        if (id == null || name == null || point == null) throw new JsonParseException("坐标记录无效");
        new Point(point.x(), point.y(), point.z());
    }
    public String warning() { return warning; }
    public FlightOptions options() { return state.options; }
    public void options(FlightOptions value) throws IOException {
        FlightOptions previous = state.options;
        state.options = java.util.Objects.requireNonNull(value);
        try { save(); }
        catch (IOException error) { state.options = previous;throw error; }
    }
    public Context context(String scope) { return state.contexts.computeIfAbsent(scope, ignored -> new Context()); }
    public Place favorite(String scope, String id, String name, Point point) throws IOException {
        return favorite(scope, id, name, point, true);
    }
    public Place favorite(String scope, String id, String name, Point point, boolean automaticHeight) throws IOException {
        name = cleanName(name);
        Context context = context(scope);
        Place place = new Place(id == null ? UUID.randomUUID().toString() : id, name, point, automaticHeight);
        context.favorites.removeIf(item -> item.id().equals(place.id()));
        context.favorites.addFirst(place);
        save();
        return place;
    }
    public Visit visit(String scope, String name, Point point, String result) throws IOException {
        return visit(scope, name, point, result, true);
    }
    public Visit visit(String scope, String name, Point point, String result, boolean automaticHeight) throws IOException {
        Context context = context(scope);
        Visit visit = new Visit(UUID.randomUUID().toString(), name.isBlank() ? "未命名坐标" : cleanName(name), point, System.currentTimeMillis(), result, 0, automaticHeight);
        context.history.addFirst(visit);
        while (context.history.size() > 60) context.history.removeLast();
        save();
        return visit;
    }
    public void finish(String scope, String id, String result, double seconds) throws IOException {
        finish(scope, id, result, seconds, null);
    }
    public void finish(String scope, String id, String result, double seconds, Point actualTarget) throws IOException {
        Context context = context(scope);
        for (int i = 0; i < context.history.size(); i++) {
            Visit old = context.history.get(i);
            if (old.id().equals(id)) context.history.set(i, new Visit(old.id(), old.name(), actualTarget == null ? old.point() : actualTarget, old.at(), result, Math.max(0, seconds), old.adaptiveHeight()));
        }
        save();
    }
    public void delete(String scope, String id, boolean favorite) throws IOException {
        if (favorite) context(scope).favorites.removeIf(item -> item.id().equals(id));
        else context(scope).history.removeIf(item -> item.id().equals(id));
        save();
    }
    public void draft(String scope, Point point, String name) throws IOException {
        draft(scope, point, name, true);
    }
    public void draft(String scope, Point point, String name, boolean automaticHeight) throws IOException {
        Context context = context(scope);
        context.draft = point;
        context.draftName = name.strip();
        context.draftAdaptiveHeight = automaticHeight;
        save();
    }
    public static String cleanName(String name) {
        String result = name.strip();
        if (result.isEmpty() || result.length() > 32 || result.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("收藏名称需要 1–32 个字，不能包含换行");
        return result;
    }
    private void save() throws IOException {
        if (!warning.isEmpty()) throw new IOException(warning);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "coordinates-", ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(state) + "\n");
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
