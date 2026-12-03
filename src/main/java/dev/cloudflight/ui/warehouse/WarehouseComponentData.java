package dev.cloudflight.ui.warehouse;

import com.google.gson.*;
import java.util.*;
import java.util.function.BiFunction;

/** Convert wire-format field names to the vanilla component codecs; never invent missing values. */
public final class WarehouseComponentData {
    private WarehouseComponentData() {}
    public static JsonElement parse(JsonElement value) {
        if (value == null || value.isJsonNull()) return JsonNull.INSTANCE;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return value;
        String raw = value.getAsString().strip();
        if (raw.equals("null")) return JsonNull.INSTANCE;
        if (!raw.startsWith("{") && !raw.startsWith("[")) return value;
        try { return JsonParser.parseString(raw); } catch (JsonParseException error) { return value; }
    }
    public static JsonElement unwrap(JsonElement value) {
        if (value == null || value.isJsonNull()) return JsonNull.INSTANCE;
        if (value.isJsonObject()) {
            JsonObject obj = value.getAsJsonObject();
            if (obj.has("type") && obj.has("value") && obj.get("type").isJsonPrimitive() &&
                    Set.of("byte","short","int","long","float","double","string","list","compound","byteArray","intArray","longArray").contains(obj.get("type").getAsString()))
                return unwrap(obj.get("value"));
        }
        return value;
    }
    public static JsonElement normalize(JsonElement value) { return normalize(value, 0); }
    private static JsonElement normalize(JsonElement value, int depth) {
        value = unwrap(value);
        if (depth >= 32 || value.isJsonNull() || value.isJsonPrimitive()) return value;
        if (value.isJsonArray()) {
            JsonArray out = new JsonArray();
            for (JsonElement entry : value.getAsJsonArray()) out.add(normalize(entry, depth + 1));
            return out;
        }
        JsonObject out = new JsonObject();
        for (var entry : value.getAsJsonObject().entrySet()) out.add(entry.getKey(), normalize(entry.getValue(), depth + 1));
        return out;
    }
    public static JsonElement vanilla(String type, JsonElement value, BiFunction<String,Integer,String> registryName) {
        value = normalize(value);
        if (type.equals("custom_name") || type.equals("item_name")) return normalize(parse(value));
        if (type.equals("lore") && value.isJsonObject() && value.getAsJsonObject().has("lines")) return vanilla(type,value.getAsJsonObject().get("lines"),registryName);
        if (type.equals("lore") && value.isJsonArray()) {
            JsonArray out = new JsonArray(); for (JsonElement line : value.getAsJsonArray()) out.add(normalize(parse(line))); return out;
        }
        if (type.equals("attribute_modifiers") && value.isJsonObject() && value.getAsJsonObject().has("modifiers"))
            return value.getAsJsonObject().get("modifiers");
        if ((type.equals("charged_projectiles") || type.equals("bundle_contents")) && value.isJsonArray()) {
            JsonArray out = new JsonArray();
            for (JsonElement row : value.getAsJsonArray()) out.add(stack(row, registryName));
            return out;
        }
        if (type.equals("potion_contents") || type.equals("fireworks") || type.equals("firework_explosion")) {
            value = rename(value, Map.of("customColor","custom_color", "customEffects","custom_effects", "customName","custom_name",
                "flightDuration","flight_duration", "fadeColors","fade_colors", "hasTrail","has_trail", "hasTwinkle","has_twinkle",
                "showParticles","show_particles", "showIcon","show_icon"));
            if (type.equals("potion_contents") && value.isJsonObject()) {
                JsonObject obj = value.getAsJsonObject();
                if (obj.has("potionId")) {
                    JsonElement id = obj.remove("potionId");
                    if (!id.isJsonNull()) obj.add("potion", registryValue("potion", id, registryName));
                }
                obj.entrySet().removeIf(entry -> entry.getValue().isJsonNull());
                if (obj.has("custom_effects") && obj.get("custom_effects").isJsonArray()) for (JsonElement effect : obj.getAsJsonArray("custom_effects")) {
                    if (!effect.isJsonObject()) continue;
                    JsonObject data = effect.getAsJsonObject();
                    if (data.has("effectId")) data.add("id", registryValue("mob_effect", data.remove("effectId"), registryName));
                    else if (data.has("id")) data.add("id", registryValue("mob_effect", data.get("id"), registryName));
                }
            }
        }
        return value;
    }
    private static JsonElement registryValue(String registry, JsonElement value, BiFunction<String,Integer,String> lookup) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            String key;
            try { key = lookup.apply(registry, value.getAsBigDecimal().intValueExact()); } catch (RuntimeException error) { return value; }
            if (key != null) return new JsonPrimitive(key);
        }
        return value;
    }
    private static JsonElement rename(JsonElement value, Map<String,String> aliases) {
        if (value.isJsonArray()) { JsonArray out = new JsonArray(); for (JsonElement row : value.getAsJsonArray()) out.add(rename(row, aliases)); return out; }
        if (!value.isJsonObject()) return value;
        JsonObject out = new JsonObject();
        for (var entry : value.getAsJsonObject().entrySet()) out.add(aliases.getOrDefault(entry.getKey(), entry.getKey()), rename(entry.getValue(), aliases));
        return out;
    }
    private static JsonElement stack(JsonElement value, BiFunction<String,Integer,String> lookup) {
        if (!value.isJsonObject() || !value.getAsJsonObject().has("itemId")) return value;
        JsonObject raw = value.getAsJsonObject(), out = new JsonObject();
        out.add("id", raw.get("itemId")); out.add("count", raw.has("itemCount") ? raw.get("itemCount") : new JsonPrimitive(1));
        if (raw.has("components") && raw.get("components").isJsonArray()) {
            JsonObject components = new JsonObject();
            for (JsonElement entry : raw.getAsJsonArray("components")) if (entry.isJsonObject() && entry.getAsJsonObject().has("type")) {
                JsonObject row = entry.getAsJsonObject(); String type = row.get("type").getAsString().replace("minecraft:", "");
                components.add("minecraft:" + type, vanilla(type, row.has("data") ? row.get("data") : JsonNull.INSTANCE, lookup));
            }
            out.add("components", components);
        }
        return out;
    }
}
