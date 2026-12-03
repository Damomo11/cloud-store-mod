package dev.cloudflight.ui.warehouse;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.cloudflight.HubCloudApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Parses warehouse JSON responses into structured UI models instead of dumping raw JSON text. */
public final class WarehouseResponseParser {
    private WarehouseResponseParser() {}

    public record ShortageEntry(String itemId, String name, long missing, long available, long requested) {}
    public record ReadyEntry(String itemId, String name, long amount, String note) {}
    public record PlanSummary(
        String headline,
        List<ShortageEntry> shortages,
        List<ReadyEntry> ready,
        List<String> notes
    ) {}

    public record InfoRow(String primary, String secondary, String badge, boolean highlight) {}

    public static PlanSummary parsePlan(JsonObject json) {
        if (json == null) return new PlanSummary("点击「预览缺料」核对当前清单", List.of(), List.of(), List.of());

        List<ShortageEntry> shortages = new ArrayList<>();
        List<ReadyEntry> ready = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        // Withdraw plan or Litematic plan missing / shortages arrays
        for (String key : List.of("missing", "shortages", "unprepared", "unavailable", "lacking")) {
            for (JsonElement el : HubCloudApi.array(json, key)) {
                if (!el.isJsonObject()) continue;
                JsonObject row = el.getAsJsonObject();
                String id = firstText(row, "itemId", "id", "item", "");
                String name = firstText(row, "displayName", "name", "itemName", id.isEmpty() ? "未知物品" : id);
                long req = firstNumber(row, "required", "requested", "need", "amount", 0);
                long avail = firstNumber(row, "available", "allocated", "stock", "inStock", 0);
                long miss = firstNumber(row, "missing", "shortage", "lack", "deficit", Math.max(0, req - avail));
                if (miss <= 0 && req > 0 && avail == 0) miss = req;
                shortages.add(new ShortageEntry(id, name, miss, avail, req));
            }
        }

        // Ready / selected / items entries
        for (String key : List.of("selected", "ready", "plan", "items", "deliveries")) {
            for (JsonElement el : HubCloudApi.array(json, key)) {
                if (!el.isJsonObject()) continue;
                JsonObject row = el.getAsJsonObject();
                String id = firstText(row, "itemId", "id", "item", "");
                String name = firstText(row, "displayName", "name", "itemName", id.isEmpty() ? firstText(row, "itemKey", "", "", "物品") : id);
                long amount = firstNumber(row, "amount", "count", "take", "quantity", 0);
                long shulkers = firstNumber(row, "shulkers", "boxes", "shulkerCount", "boxCount", 0);
                String note = shulkers > 0 ? ("含 " + shulkers + " 盒") : firstText(row, "source", "mode", "note", "");
                if (amount > 0) ready.add(new ReadyEntry(id, name, amount, note));
            }
        }

        // The normal withdrawal preview reports material totals, not container-source quantities.
        if (ready.isEmpty()) for (JsonElement el : HubCloudApi.array(json, "allocated")) {
            if (!el.isJsonObject()) continue;
            JsonObject row=el.getAsJsonObject();
            long amount=HubCloudApi.number(row,"amount",0);
            if(amount>0)ready.add(new ReadyEntry(HubCloudApi.text(row,"itemId",""),
                HubCloudApi.text(row,"displayName",HubCloudApi.text(row,"itemId","物品")),amount,""));
        }

        String msg = firstText(json, "message", "summary", "", "");
        long estBoxes = firstNumber(json, "totalBoxes", "shulkerBoxes", "estimatedBoxes", "boxCount", -1);
        String bot = firstText(json, "botName", "bot", "", "");
        if (!bot.isEmpty()) notes.add("执行机器人：" + bot);
        if (estBoxes >= 0) notes.add("预计潜影盒：" + estBoxes + " 盒");
        if (!msg.isEmpty()) notes.add(msg);

        String headline;
        if (!shortages.isEmpty()) {
            headline = "发现 " + shortages.size() + " 项缺料，" + ready.size() + " 项可取出";
        } else if (!ready.isEmpty()) {
            headline = "全部 " + ready.size() + " 项库存充足，可直接提交";
        } else if (!msg.isEmpty()) {
            headline = msg;
        } else {
            headline = "预览完成（可点击「复制JSON」查看原始字段）";
        }

        return new PlanSummary(headline, shortages, ready, notes);
    }

    public static List<InfoRow> parseInfo(String kind, JsonObject json) {
        if (json == null) return List.of();
        List<InfoRow> rows = new ArrayList<>();

        if ("流水".equals(kind)) {
            JsonArray arr = firstArray(json, "transactions", "items", "rows", "records", "data");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String type = firstText(o, "type", "action", "kind", "记录");
                String item = firstText(o, "displayName", "itemName", "itemId", firstText(o, "summary", "message", "", ""));
                long delta = firstNumber(o, "amount", "delta", "count", "quantity", 0);
                String time = firstText(o, "createdAt", "timestamp", "time", "");
                String actor = firstText(o, "username", "player", "actor", "");
                String title = item.isEmpty() ? type : (item + (delta != 0 ? " ×" + delta : ""));
                String sub = joinNonEmpty(" · ", type, actor, shortenTime(time));
                rows.add(new InfoRow(title, sub, delta > 0 ? "+" + delta : (delta < 0 ? Long.toString(delta) : ""), false));
            }
        } else if ("在线玩家".equals(kind)) {
            JsonArray arr = firstArray(json, "players", "onlinePlayers", "list", "data");
            for (JsonElement el : arr) {
                if (el.isJsonPrimitive()) {
                    rows.add(new InfoRow(el.getAsString(), "在线", "在线", false));
                } else if (el.isJsonObject()) {
                    JsonObject o = el.getAsJsonObject();
                    String name = firstText(o, "username", "name", "player", "玩家");
                    String sub = joinNonEmpty(" · ", firstText(o, "server", "world", "dimension", ""), firstText(o, "role", "status", "", ""));
                    rows.add(new InfoRow(name, sub.isEmpty() ? "在线" : sub, "在线", false));
                }
            }
        } else if ("组织仓库".equals(kind)) {
            JsonArray arr = firstArray(json, "organizations", "orgs", "items", "data");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String name = firstText(o, "name", "label", "orgName", "组织");
                String role = firstText(o, "role", "permission", "", "");
                long members = firstNumber(o, "memberCount", "members", -1, -1, -1);
                String sub = joinNonEmpty(" · ", role, members >= 0 ? members + " 成员" : "", firstText(o, "ownerUuid", "id", "", ""));
                rows.add(new InfoRow(name, sub, role.isEmpty() ? "组织" : role, false));
            }
        } else if ("订阅".equals(kind)) {
            JsonArray arr = firstArray(json, "subscriptions", "items", "plans", "data");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String name = firstText(o, "name", "plan", "title", "订阅");
                String status = firstText(o, "status", "state", "", "");
                String exp = firstText(o, "expiresAt", "expireAt", "until", "");
                rows.add(new InfoRow(name, joinNonEmpty(" · ", status, shortenTime(exp)), status.isEmpty() ? "订阅" : status, false));
            }
        } else if ("机器人".equals(kind)) {
            JsonArray arr = firstArray(json, "bots", "items", "data");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String name = firstText(o, "username", "botName", "name", "机器人");
                boolean online = o.has("online") && o.get("online").isJsonPrimitive() && o.get("online").getAsBoolean();
                String state = firstText(o, "status", "state", "task", online ? "在线空闲" : "离线");
                String sub = joinNonEmpty(" · ", state, firstText(o, "message", "server", "dimension", ""));
                rows.add(new InfoRow(name, sub, online ? "在线" : "离线", !online));
            }
        }

        // Generic fallback so nothing is ever blank even if backend schema evolves
        if (rows.isEmpty()) {
            for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                if ("ok".equals(entry.getKey())) continue;
                JsonElement v = entry.getValue();
                String text = v.isJsonPrimitive() ? v.getAsString()
                    : v.isJsonArray() ? (v.getAsJsonArray().size() + " 项")
                    : v.isJsonObject() ? ("对象 (" + v.getAsJsonObject().size() + " 字段)") : "null";
                rows.add(new InfoRow(entry.getKey(), text, "", false));
            }
        }
        return rows;
    }

    private static JsonArray firstArray(JsonObject json, String... keys) {
        for (String key : keys) {
            if (json.has(key) && json.get(key).isJsonArray()) return json.getAsJsonArray(key);
        }
        return new JsonArray();
    }

    private static String firstText(JsonObject obj, String k1, String k2, String k3, String fallback) {
        for (String k : new String[]{k1, k2, k3}) {
            if (!k.isEmpty()) {
                String v = HubCloudApi.text(obj, k, "");
                if (!v.isEmpty()) return v;
            }
        }
        return fallback;
    }

    private static long firstNumber(JsonObject obj, String k1, String k2, String k3, String k4, long fallback) {
        for (String k : new String[]{k1, k2, k3, k4}) {
            if (!k.isEmpty() && obj.has(k) && !obj.get(k).isJsonNull()) {
                long v = HubCloudApi.number(obj, k, Long.MIN_VALUE);
                if (v != Long.MIN_VALUE) return v;
            }
        }
        return fallback;
    }

    private static long firstNumber(JsonObject obj, String k1, String k2, long ignoredA, long ignoredB, long fallback) {
        return firstNumber(obj, k1, k2, "", "", fallback);
    }

    private static String joinNonEmpty(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                if (!sb.isEmpty()) sb.append(sep);
                sb.append(p.strip());
            }
        }
        return sb.toString();
    }

    private static String shortenTime(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.replace('T', ' ').replaceAll("\\.\\d+Z$", "").replace("Z", "");
    }
}
