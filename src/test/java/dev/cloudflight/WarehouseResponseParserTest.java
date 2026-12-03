package dev.cloudflight;

import com.google.gson.JsonParser;
import dev.cloudflight.ui.warehouse.WarehouseResponseParser;
import java.util.List;

public final class WarehouseResponseParserTest {
    private static int checks;

    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        var planJson = JsonParser.parseString("""
            {
              "ok": true,
              "botName": "MuyuBot_01",
              "totalBoxes": 2,
              "selected": [
                {"itemId": "minecraft:iron_block", "displayName": "铁块", "amount": 1728, "shulkers": 1},
                {"itemId": "minecraft:piston", "displayName": "活塞", "amount": 64}
              ],
              "missing": [
                {"itemId": "minecraft:redstone_lamp", "displayName": "红石灯", "required": 1024, "available": 640, "missing": 384}
              ]
            }
            """).getAsJsonObject();

        var plan = WarehouseResponseParser.parsePlan(planJson);
        check(plan.ready().size() == 2, "Two ready items parsed");
        check(plan.shortages().size() == 1, "One shortage parsed");
        check(plan.shortages().getFirst().missing() == 384, "Shortage count preserved");
        check(plan.shortages().getFirst().itemId().equals("minecraft:redstone_lamp"), "Shortage itemId preserved for direct crafting");
        check(plan.headline().contains("1 项缺料"), "Headline summarizes shortage");

        var normal=WarehouseResponseParser.parsePlan(JsonParser.parseString("{\"allocated\":[{\"itemId\":\"minecraft:stone\",\"amount\":64}],\"shortages\":[{\"itemId\":\"minecraft:redstone\",\"requested\":10,\"allocated\":3,\"missing\":7}]}").getAsJsonObject());
        check(normal.ready().size()==1 && normal.ready().getFirst().amount()==64,"Native withdrawal preview material totals are displayed");
        check(normal.shortages().getFirst().available()==3 && normal.shortages().getFirst().missing()==7,"Allocated and missing quantities remain distinct");

        var txJson = JsonParser.parseString("""
            {"ok": true, "transactions": [{"type": "withdraw", "displayName": "铁锭", "amount": -1728, "username": "Steve", "createdAt": "2026-12-03T10:00:00Z"}]}
            """).getAsJsonObject();
        List<WarehouseResponseParser.InfoRow> txRows = WarehouseResponseParser.parseInfo("流水", txJson);
        check(txRows.size() == 1 && txRows.getFirst().primary().contains("铁锭"), "Transaction row parsed");

        var botsJson = JsonParser.parseString("""
            {"ok": true, "bots": [{"username": "MuyuBot_01", "online": true, "status": "idle"}, {"username": "MuyuBot_02", "online": false}]}
            """).getAsJsonObject();
        List<WarehouseResponseParser.InfoRow> botRows = WarehouseResponseParser.parseInfo("机器人", botsJson);
        check(botRows.size() == 2 && "在线".equals(botRows.get(0).badge()) && "离线".equals(botRows.get(1).badge()), "Bot status rows parsed");

        var onlineJson = JsonParser.parseString("{\"ok\": true, \"players\": [\"Alex\", \"Steve\"]}").getAsJsonObject();
        check(WarehouseResponseParser.parseInfo("在线玩家", onlineJson).size() == 2, "Primitive online player list parsed");

        System.out.println("Passed " + checks + " structured warehouse response parser checks");
    }
}
