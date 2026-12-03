package dev.cloudflight;

import java.nio.file.Files;
import java.nio.file.Path;

public final class FlightDataTest {
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static void rejects(Runnable action) {
        try { action.run();throw new AssertionError("Expected invalid input to be rejected"); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    public static void main(String[] args) throws Exception {
        FlightData.Point point = new FlightData.Point(-123.5, 270, 9876.25);
        check(FlightData.Point.pasted("-123.5, 270, 9876.25").equals(point), "Comma-separated coordinates");
        check(FlightData.Point.pasted("X: -123.5 Y: 270 Z: 9876.25").equals(point), "Labeled coordinates");
        check(FlightData.Point.pasted("/tp @s -123.5 270 9876.25").equals(point), "Teleport coordinate clipboard");
        check(FlightData.Point.pasted("/execute in minecraft:the_nether run tp @s -123.5 270 9876.25 180 0").equals(point), "F3 location clipboard");
        rejects(() -> FlightData.Point.pasted("~ 270 5"));
        rejects(() -> FlightData.Point.pasted("1 2"));
        rejects(() -> FlightData.Point.pasted("1 2 3 4"));
        rejects(() -> FlightData.Point.parse("NaN", "270", "1"));
        rejects(() -> FlightData.Point.parse("1", "Infinity", "1"));
        rejects(() -> new FlightData.Point(30_000_000, 270, 1));
        rejects(() -> FlightData.cleanName("  "));
        rejects(() -> FlightData.cleanName("one\ntwo"));

        Path directory = Files.createTempDirectory("flight-console-test-");
        Path file = directory.resolve("coordinates.json");
        FlightData data = new FlightData(file);
        String scope = "server-a/minecraft:the_nether";
        FlightData.Place saved = data.favorite(scope, null, " 主仓库 ", point);
        check(saved.name().equals("主仓库"), "Favorite name trimmed");
        data.favorite(scope, saved.id(), "补给站", point);
        check(data.context(scope).favorites.size() == 1, "Rename must update, not duplicate");
        data.draft(scope, point, "未完成的目标");
        FlightData.Visit visit = data.visit(scope, "测试飞行", point, "准备起飞");
        data.finish(scope, visit.id(), "已到达", 77);
        FlightData reloaded = new FlightData(file);
        check(reloaded.context(scope).favorites.getFirst().name().equals("补给站"), "Rename survives reload");
        check(reloaded.context(scope).history.getFirst().result().equals("已到达"), "History result survives reload");
        check(reloaded.context(scope).history.getFirst().seconds() == 77, "Duration survives reload");
        check(reloaded.context(scope).draft.equals(point), "Target draft survives reload");
        check(reloaded.context("server-b/minecraft:the_nether").favorites.isEmpty(), "Servers isolated");
        check(reloaded.context("server-a/minecraft:overworld").favorites.isEmpty(), "Dimensions isolated");
        reloaded.delete(scope, saved.id(), true);
        check(new FlightData(file).context(scope).favorites.isEmpty(), "Favorite deletion persists");
        for (int i = 0; i < 65; i++) reloaded.visit(scope, "坐标 " + i, point, "已记录坐标");
        check(new FlightData(file).context(scope).history.size() == 60, "History bounded to newest 60 records");
        check(new FlightData(file).context(scope).history.getFirst().name().equals("坐标 64"), "Newest history first");

        reloaded.favorite(scope, null, "固定平台", point, false);
        reloaded.draft(scope, point, "固定平台", false);
        reloaded.options(new FlightOptions(35));
        FlightData settingsReload = new FlightData(file);
        check(settingsReload.options().durabilityPercent() == 35, "Custom durability option persists");
        check(!settingsReload.options().fastMode(),"Existing ordinary settings do not enable consumptive fast mode");
        settingsReload.options(new FlightOptions(35,true));
        check(new FlightData(file).options().fastMode(),"Fast mode is saved and restored independently of durability");
        check(!settingsReload.context(scope).favorites.getFirst().automaticHeight(), "Favorite preserves manual height mode");
        check(!settingsReload.context(scope).automaticHeight(), "Draft preserves manual height mode");
        FlightData.Visit adaptive = settingsReload.visit(scope, "自动高度", point, "准备", true);
        settingsReload.finish(scope, adaptive.id(), "已到达", 77, new FlightData.Point(point.x(),256,point.z()));
        FlightData afterArrival = new FlightData(file);
        check(afterArrival.context(scope).history.getFirst().automaticHeight() && afterArrival.context(scope).history.getFirst().point().y() == 256, "Auto history retains its mode and the actually resolved landing Y");
        rejects(() -> new FlightOptions(0));
        rejects(() -> new FlightOptions(96));
        check(new FlightOptions(1).minimumRemaining(250) == 3, "Small custom thresholds round up");
        check(new FlightOptions(35).minimumRemaining(432) == 152, "Custom elytra threshold uses the selected percentage");
        check(FlightEstimate.requiredRemaining(250,10000,new FlightOptions(5)) == 38, "Single-leg budget uses the custom floor");

        Path legacyFile = directory.resolve("legacy.json");
        Files.writeString(legacyFile, "{\"version\":1,\"contexts\":{\"old\":{\"favorites\":[{\"id\":\"p\",\"name\":\"旧收藏\",\"point\":{\"x\":1,\"y\":270,\"z\":2}}],\"history\":[]}}}");
        FlightData legacy = new FlightData(legacyFile);
        check(legacy.warning().isEmpty() && legacy.options().durabilityPercent() == 20, "Existing config upgrades with the original 20% default");
        check(!legacy.options().fastMode(),"Legacy files default to ordinary mode");
        check(legacy.context("old").automaticHeight() && legacy.context("old").favorites.getFirst().automaticHeight(), "Missing legacy height modes default to adaptive");

        Files.writeString(file, "{broken");
        FlightData damaged = new FlightData(file);
        check(!damaged.warning().isEmpty(), "Malformed data surfaced to user");
        try { damaged.favorite(scope, null, "Cannot overwrite", point);throw new AssertionError("Overwrote invalid config"); }
        catch (java.io.IOException expected) { checks++; }
        check(Files.readString(file).equals("{broken"), "Malformed original file preserved");

        check(Math.abs(FlightEstimate.seconds(10000) - 76.9967) < .001, "10k measured model");
        check(FlightEstimate.seconds(0) == 0, "No travel when already at target");
        check(!FlightEstimate.calibrated(20000) && FlightEstimate.calibrated(5000), "Extrapolation range explicit");
        check(FlightEstimate.requiredRemaining(250, 10000) == 75, "20% floor plus single-leg consumption margin");
        check(FlightEstimate.requiredRemaining(432, 10000) == 131, "Elytra consumption margin rounds upward");
        System.out.println("Passed " + checks + " coordinate, persistence, isolation and estimate checks");
    }
}
