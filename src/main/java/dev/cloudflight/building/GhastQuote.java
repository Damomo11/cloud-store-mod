package dev.cloudflight.building;

import com.google.gson.JsonArray;
import java.util.Map;
import java.util.TreeMap;

/** A withdrawal allocation covers the quoted net demand; it is not the warehouse's total stock. */
public final class GhastQuote {
    private GhastQuote() {}
    public static boolean current(JsonArray requests, Map<String,Long> demand, Map<String,Long> inventory) {
        var quoted = new TreeMap<String,Long>();
        for (var value : requests) {
            var row = value.getAsJsonObject();
            String id = row.get("itemId").getAsString();
            long amount = row.get("amount").getAsBigDecimal().longValueExact();
            if (id.isBlank() || amount <= 0) throw new IllegalArgumentException("库存预览用量无效");
            quoted.merge(id, amount, Math::addExact);
        }
        var needed = new TreeMap<String,Long>();
        for (var entry : demand.entrySet()) {
            long amount = Math.max(0, entry.getValue() - inventory.getOrDefault(entry.getKey(), 0L));
            if (amount > 0) needed.put(entry.getKey(), amount);
        }
        return needed.equals(quoted);
    }
}
