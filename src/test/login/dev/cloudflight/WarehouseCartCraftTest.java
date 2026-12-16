package dev.cloudflight;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;

/** Local HTTPS warehouse and a recording Minecraft connection. No real commands. */
public final class WarehouseCartCraftTest {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final String PLANKS = "minecraft:oak_planks", STAIRS = "minecraft:oak_stairs";
    private static final String BOT = "[FixtureBot ➥ FixturePlayer] ";
    private static HubCloudApi fixture;
    private static HubWarehouse cloud;
    private static int checks;

    private static void check(boolean value,String why) {
        if (!value) throw new AssertionError(why + " / " + cloud.status() + " / " + MC.connection.commands);
        checks++;
    }
    private static void blocked(Runnable action) {
        try { action.run(); throw new AssertionError("Operation should have been blocked"); }
        catch (IllegalStateException expected) { checks++; }
    }
    private static void setup(String json) throws Exception {
        fixture.request("/api/control/cart",JsonParser.parseString(json).getAsJsonObject());
    }
    private static void stock(int stairs,int planks) throws Exception {
        setup("{\"stock\":{\"" + STAIRS + "\":" + stairs + ",\"" + PLANKS + "\":" + planks + "}}");
    }
    private static void await(BooleanSupplier ready) throws Exception {
        long end = System.currentTimeMillis() + 8000;
        do {
            MC.drain();
            cloud.tick();
            if (ready.getAsBoolean()) return;
            Thread.sleep(5);
        } while (System.currentTimeMillis() < end);
        var job = cloud.cartCraft();
        throw new AssertionError("Timed out / " + cloud.status() + " / " + (job == null ? "-" : job.status() + job.lines()) + MC.connection.commands);
    }
    private static HubCartCraft preview() throws Exception {
        var job = cloud.prepareCartCraft();
        await(() -> job.preview() || job.done());
        check(job.preview() && !job.full(),"Fresh preview defaults to shortages");
        return job;
    }
    private static HubCartCraft.Line row(HubCartCraft job, String id) {
        return job.lines().stream().filter(l -> id.equals(l.id())).findFirst().orElseThrow();
    }
    private static void finish(String item, long amount, long made) {
        cloud.message(BOT + "合成完成：" + item + " ×" + amount + "，产物与余料已回云仓并记账。本单实际新增 " + made + "。");
    }
    private static void expectCommand(String item, long quantity) throws Exception {
        await(() -> !MC.connection.commands.isEmpty());
        check(MC.connection.commands.equals(List.of("msg FixtureBot !合成 " + item + " " + quantity)), "One precise craft command");
        MC.connection.commands.clear();
    }
    private static void shortage() throws Exception {
        cloud.setDelegateRecipient("OtherPlayer");
        cloud.addCraftTarget(PLANKS,64);
        cloud.addCraftTarget(STAIRS,8);
        cloud.addCraftTarget("minecraft:diamond_ore",10);
        Map<String,Long> saved = Map.copyOf(cloud.cart());
        stock(2,32);
        var job = preview();
        check(row(job,STAIRS).amount() == 6 && row(job,PLANKS).amount() == 32, "Use fresh server stock");
        check(row(job,"minecraft:diamond_ore").note().contains("配方"),"Unsupported row remains visible");
        check(MC.connection.commands.isEmpty(),"Preview cannot send");
        job.start();
        blocked(cloud::clearCart);
        blocked(() -> cloud.withdraw("OtherPlayer",false));
        blocked(() -> cloud.addCraftTarget(PLANKS,6));
        blocked(() -> cloud.selectOwner("vault:demo"));
        blocked(() -> cloud.craft(STAIRS,12));
        blocked(() -> cloud.importMaterials(Map.of(STAIRS,1L)));
        blocked(cloud::prepareCartCraft);
        await(() -> !MC.connection.commands.isEmpty());
        await(() -> !cloud.busy());
        expectCommand(STAIRS,6);
        long before = cloud.craftReceiptSequence();
        cloud.message("[Someone ➥ FixturePlayer] 合成完成：" + STAIRS + " ×6");
        finish(PLANKS,6,6);
        finish(STAIRS,8,8);
        check(cloud.craftReceiptSequence() == before, "Ignore wrong sender, item and stale amount");
        stock(10,26);
        finish(STAIRS,6,8);
        expectCommand(PLANKS,38);
        stock(10,66);
        finish(PLANKS,38,40);
        await(job::done);
        check(job.completed() == 2 && job.status().contains("未补齐 1"),"Both finished, unsupported row remains");
        check(saved.equals(cloud.cart()) && "OtherPlayer".equals(cloud.delegateRecipient()),"Preserve cart and recipient");
        check(cloud.craftPending().isEmpty() && MC.connection.commands.isEmpty(), "No more commands");
        String requests = fixture.request("/api/requests",null).toString();
        check(!requests.contains("OtherPlayer") && requests.contains("withdraw/plan") && !requests.contains("withdraw\""),"Self-only preview, no delivery");
    }
    private static void full() throws Exception {
        cloud.clearCart();
        cloud.addCraftTarget(STAIRS,8);
        stock(19,0);
        var job = preview();
        check(row(job,STAIRS).amount() == 0,"Covered item excluded by default");
        blocked(job::start);
        job.mode(true);
        check(row(job,STAIRS).amount() == 8,"Full mode requests additional units");
        job.start();
        job.mode(false);
        expectCommand(STAIRS,8);
        await(() -> job.status().contains("等待回执"));
        check(job.full() && job.active() && job.completed() == 0 && MC.connection.commands.isEmpty(), "Old stock cannot prove production");
        stock(27,0);
        finish(STAIRS,8,8);
        await(job::done);
        check(job.completed() == 1 && MC.connection.commands.isEmpty(),"Full quantity confirmed exactly once");
        var next = preview();
        next.mode(true);
        next.start();
        expectCommand(STAIRS,8);
        cloud.message(BOT + "仓库里已有足够目标物品，无需继续合成。");
        await(next::done);
        check(next.completed() == 0, "Existing stock is not additional production");
    }
    private static void identityAndBounds() throws Exception {
        cloud.clearCart();
        cloud.setCartAmount("fixture-item",5);
        cloud.addCraftTarget("minecraft:stone",9);
        setup("{\"stock\":{\"minecraft:stone\":4}}");
        var plain = preview();
        check(plain.lines().size() == 1 && plain.lines().getFirst().amount() == 10, "Merge by-ID and ordinary keyed entries");
        setup("{\"variant\":true}");
        var variant = preview();
        variant.mode(true);
        check(variant.lines().getFirst().amount() == 0 && variant.lines().getFirst().note().contains("特殊"),"Never substitute special items");
        blocked(variant::start);
        cloud.clearCart();
        cloud.addCraftTarget(STAIRS,1_000_001);
        var large = preview();
        check(row(large,STAIRS).amount() == 0, "Block requests over the command limit");
        cloud.addCraftTarget(STAIRS,8);
        blocked(large::start);
        for (String invalid : List.of("\"requests\":[]","\"shortages\":[]","\"owner\":{\"uuid\":\"vault:demo\"}",
                "\"craft\":[{\"itemId\":\"minecraft:oak_stairs\",\"amount\":9}]",
                "\"shortages\":[{\"itemId\":\"minecraft:oak_stairs\",\"requested\":8,\"allocated\":4,\"missing\":8}]",
                "\"allocated\":[{\"itemId\":\"minecraft:stone\",\"amount\":1}]",
                "\"allocated\":[{\"itemId\":\"minecraft:oak_stairs\",\"amount\":7}]","\"craft\":null")) {
            setup("{\"override\":{" + invalid + "}}");
            var broken = cloud.prepareCartCraft();
            await(() -> broken.done() || broken.preview());
            check(broken.done() && MC.connection.commands.isEmpty(),"Malformed preview refused " + invalid);
        }
    }
    private static void delayed() throws Exception {
        cloud.clearCart();
        cloud.addCraftTarget(STAIRS,8);
        stock(2,0);
        var job = preview();
        stock(4,0);
        job.start();
        expectCommand(STAIRS,4);
        finish(STAIRS,4,4);
        await(() -> job.status().contains("正在刷新回仓数量"));
        stock(8,0);
        await(job::done);
        check(job.completed() == 1 && MC.connection.commands.isEmpty(),"Late warehouse update rechecked without reissuing");
        stock(0,0);
        var busy = preview();
        setup("{\"active\":{\"type\":\"craft\",\"username\":\"FixturePlayer\",\"message\":\"Other task\"}}");
        busy.start();
        await(() -> busy.status().contains("等待本人任务"));
        check(MC.connection.commands.isEmpty(),"Wait for existing own order");
        busy.stop();
        stock(0,0);
        var cancelled = preview();
        cancelled.start();
        await(() -> cancelled.status().contains("正在合成") && cloud.busy());
        cancelled.stop();
        await(() -> !cloud.busy() && cloud.craftPending().isEmpty());
        check(MC.connection.commands.isEmpty(),"Stop before final profile check cannot send");
        var timeout = preview();
        timeout.start();
        expectCommand(STAIRS,8);
        timeout.tick(System.currentTimeMillis() + 301_000);
        check(timeout.done() && !cloud.craftPending().isEmpty() && MC.connection.commands.isEmpty(), "Timeout holds original order without replay");
        cloud.endCraftWait();
    }
    private static void failures() throws Exception {
        cloud.clearCart();
        cloud.addCraftTarget(STAIRS,8);
        cloud.addCraftTarget("minecraft:oak_slab",4);
        stock(0,0);
        var job = preview();
        job.start();
        expectCommand(STAIRS,8);
        cloud.message(BOT + "仓库内原料不足，需补充橡木板。");
        expectCommand("minecraft:oak_slab",4);
        cloud.message(BOT + "合成失败：minecraft:oak_slab ×4，本轮停止并进入恢复对账");
        await(job::done);
        check(row(job,STAIRS).note().contains("原料不足") && job.status().contains("恢复对账"),"Separate item failure from uncertain recovery");
        check(!cloud.craftPending().isEmpty() && MC.connection.commands.isEmpty(),"Keep ambiguous order for reconciliation");
        blocked(cloud::prepareCartCraft);
        cloud.endCraftWait();
        var stopped = preview();
        stopped.start();
        expectCommand(STAIRS,8);
        stopped.stop();
        check(stopped.done() && !cloud.craftPending().isEmpty(),"Stopping preserves prior request");
        finish(STAIRS,8,8);
        await(() -> cloud.craftPending().isEmpty());
        check(MC.connection.commands.isEmpty(),"Late reply does not restart queue");
        var changed = preview();
        setup("{\"owner\":\"vault:demo\"}");
        changed.start();
        await(changed::done);
        check(MC.connection.commands.isEmpty() && changed.status().contains("仓库"), "Last-moment default warehouse switch prevents dispatch");
    }
    public static void main(String[] args) throws Exception {
        fixture = new HubCloudApi(args[0]);
        setup("{}");
        var dir = Files.createTempDirectory("warehouse-cart-");
        var settings = new HubCloudSettings(dir.resolve("warehouse.json"));
        settings.get("a".repeat(24) + "/fixtureplayer").endpoint = args[0];
        settings.save();
        MC.player = new Minecraft.Player();
        MC.level = new Object();
        MC.connection = new Minecraft.Connection();
        cloud = new HubWarehouse(new FlightClient(),dir);
        await(() -> cloud.loggedIn() && !cloud.busy() && !cloud.items().isEmpty());
        MC.connection.commands.clear();
        shortage();
        full();
        identityAndBounds();
        delayed();
        failures();
        System.out.println("Passed " + checks + " local cart craft, order isolation, fresh stock and receipt checks");
    }
}
