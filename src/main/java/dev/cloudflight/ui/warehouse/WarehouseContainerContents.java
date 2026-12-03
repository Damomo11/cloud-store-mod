package dev.cloudflight.ui.warehouse;

import com.google.gson.*;
import java.util.*;

/** Decode one container only. Slot data wins over the server's aggregated item totals. */
public final class WarehouseContainerContents {
    public record Slot(int index, String itemId, int count, JsonObject source) {}
    public record Preview(boolean container, boolean known, boolean exactSlots, boolean incomplete, List<Slot> slots) {
        public static final Preview NONE = new Preview(false, false, false, false, List.of());
        public long total() { return slots.stream().mapToLong(Slot::count).sum(); }
        public String summary() {
            if (!known) return "服务器未提供盒内数据";
            if (incomplete && slots.isEmpty()) return "盒内数据无法完整解析";
            if (slots.isEmpty()) return "空盒 · 0 / 27 格";
            return exactSlots ? "单盒：" + slots.size() + " / 27 格 · " + total() + " 件"
                : "单盒内容汇总 · " + slots.size() + " 种 · " + total() + " 件";
        }
    }
    private WarehouseContainerContents() {}

    public static Preview parse(String itemId, JsonObject source) {
        boolean box = itemId.endsWith("shulker_box");
        if (source == null) return box ? new Preview(true, false, false, false, List.of()) : Preview.NONE;
        JsonElement raw = containerComponent(source);
        if (raw == null) raw = containerComponent(WarehouseComponentData.parse(source.get("metaJson")));
        if (raw != null) {
            raw = WarehouseComponentData.unwrap(raw);
            if (raw.isJsonObject()) {
                var obj = raw.getAsJsonObject();
                raw = obj.has("contents") ? WarehouseComponentData.unwrap(obj.get("contents"))
                    : obj.has("items") ? WarehouseComponentData.unwrap(obj.get("items")) : raw;
            }
            if (raw.isJsonArray()) return readSlots(raw.getAsJsonArray(), true);
        }
        JsonElement nbt = WarehouseComponentData.normalize(WarehouseComponentData.parse(source.get("nbtJson")));
        JsonElement meta = WarehouseComponentData.parse(source.get("metaJson"));
        if (nbt.isJsonNull() && meta.isJsonObject()) nbt = WarehouseComponentData.normalize(meta.getAsJsonObject().get("metadata"));
        if (nbt.isJsonObject()) {
            JsonObject root = nbt.getAsJsonObject();
            if (root.has("BlockEntityTag") && root.get("BlockEntityTag").isJsonObject()) root = root.getAsJsonObject("BlockEntityTag");
            if (root.has("Items") && root.get("Items").isJsonArray()) return readSlots(root.getAsJsonArray("Items"), true);
        }
        if (source.has("shulkerContents") && source.get("shulkerContents").isJsonArray()) {
            JsonArray summary = source.getAsJsonArray("shulkerContents");
            return readSlots(summary, summary.isEmpty());
        }
        return box || raw != null ? new Preview(true, false, false, raw != null, List.of()) : Preview.NONE;
    }
    private static JsonElement containerComponent(JsonElement root) {
        root = WarehouseComponentData.unwrap(root);
        if (!root.isJsonObject()) return null;
        JsonElement components = root.getAsJsonObject().get("components");
        if (components == null) return null;
        if (components.isJsonObject()) {
            JsonObject obj = components.getAsJsonObject();
            return obj.has("minecraft:container") ? obj.get("minecraft:container") : obj.get("container");
        }
        if (components.isJsonArray()) for (JsonElement row : components.getAsJsonArray()) {
            if (!row.isJsonObject()) continue;
            JsonObject obj = row.getAsJsonObject();
            String type = text(obj.get("type"));
            if (type.equals("container") || type.equals("minecraft:container")) return obj.has("data") ? obj.get("data") : JsonNull.INSTANCE;
        }
        return null;
    }
    private static Preview readSlots(JsonArray rows, boolean exact) {
        List<Slot> slots = new ArrayList<>(); Set<Integer> occupied = new HashSet<>();
        boolean incomplete = rows.size() > 27;
        for (int i = 0; i < Math.min(rows.size(), 27); i++) {
            JsonElement row = WarehouseComponentData.normalize(rows.get(i));
            if (row.isJsonNull()) continue;
            if (!row.isJsonObject()) { incomplete = true; continue; }
            JsonObject entry = row.getAsJsonObject();
            int index = entry.has("slot") ? integer(entry.get("slot"), -1) : entry.has("Slot") ? integer(entry.get("Slot"), -1) : i;
            JsonObject item = entry.has("item") && entry.get("item").isJsonObject() ? entry.getAsJsonObject("item") : entry;
            String id = text(item.has("itemId") ? item.get("itemId") : item.get("id"));
            JsonElement countValue = item.has("itemCount") ? item.get("itemCount") : item.has("count") ? item.get("count") : item.has("Count") ? item.get("Count") : item.get("amount");
            int count = countValue == null ? (id.isEmpty() ? 0 : 1) : integer(countValue,-1);
            if (count == 0 || id.equals("minecraft:air") || id.equals("air")) continue;
            if (!id.contains(":") && id.matches("[a-z_][a-z0-9_./-]*")) id = "minecraft:" + id;
            if (count < 0 || index < 0 || index >= 27 || !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || !occupied.add(index)) {
                incomplete = true; continue;
            }
            JsonObject data = item.deepCopy();
            if (!data.has("components") && data.has("tag")) data.addProperty("nbtJson", data.get("tag").toString());
            slots.add(new Slot(index, id, count, data));
        }
        slots.sort(Comparator.comparingInt(Slot::index));
        return new Preview(true, true, exact, incomplete, List.copyOf(slots));
    }
    private static String text(JsonElement value) { return value != null && value.isJsonPrimitive() ? value.getAsString() : ""; }
    private static int integer(JsonElement value, int fallback) {
        try { return value.getAsBigDecimal().intValueExact(); } catch (RuntimeException error) { return fallback; }
    }
}
