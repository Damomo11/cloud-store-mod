package dev.cloudflight;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class TeleportRequestsTest {
    private static int checks;
    private static final String SERVER = "0123456789abcdef01234567", OTHER = "1123456789abcdef01234567";
    private static final List<String> BUTTONS = List.of("/tsl tpa accept valid-Token_1", "/tsl tpa deny valid-Token_1");
    private static void check(boolean value, String name) { checks++;if (!value) throw new AssertionError(name); }
    private static TeleportRequests.Request request(boolean travel) {
        return TeleportRequests.parse("[10:33:02] ≡ TSL » XMCBot01 " + (travel ? "请求你传送到他的位置" : "请求传送到你的位置") + " （60 秒内有效） [接受] [拒绝]", BUTTONS);
    }
    public static void main(String[] args) throws Exception {
        var come = request(false);var travel = request(true);
        check(come != null && come.direction() == TeleportRequests.Direction.COME, "Actual incoming TSL envelope");
        String current = "≡ TSL » Muyuoa 想传送到你身边（60 秒内有效） [接受] [拒绝]";
        var incoming = TeleportRequests.parse(current, BUTTONS);
        check(incoming != null && incoming.direction() == TeleportRequests.Direction.COME
            && incoming.player().equals("Muyuoa") && incoming.command().equals(come.command()), "Current TSL delivery invitation");
        check(TeleportRequests.parse("Player > " + current, BUTTONS) == null, "Reject copied delivery text");
        check(!new TeleportRequests().shouldAccept(incoming, GeneralData.Rule.DEFAULT, 100), "Still requires permission");
        check(travel != null && travel.direction() == TeleportRequests.Direction.TRAVEL, "Actual reverse TSL envelope");
        check(come.command().equals("tsl tpa accept valid-Token_1"), "Preserve token case in exact command");
        check(TeleportRequests.parse("Player > [10:33:02] ≡ TSL » XMCBot01 请求传送到你的位置 （60 秒内有效） [接受] [拒绝]", BUTTONS) == null, "Player chat imitation rejected");
        for (var invalid : List.of(List.<String>of(), List.of("/tpaccept XMCBot01"), List.of("/tsl tpa accept valid-Token_1"),
                List.of("/tsl tpa accept a", "/tsl tpa deny b"), List.of("/tsl tpa accept a\nsay hacked", "/tsl tpa deny a"),
                List.of("/tsl peek accept a", "/tsl peek deny a"), List.of("/tsl tpa accept a", "/tsl tpa accept b", "/tsl tpa deny a"))) {
            check(TeleportRequests.parse("≡ TSL » XMCBot01 请求传送到你的位置 （60 秒内有效） [接受] [拒绝]", invalid) == null, "Malformed/unpaired buttons rejected");
            check(TeleportRequests.parse(current, invalid) == null, "Current wording also requires paired buttons");
        }
        var rule = new GeneralData.Rule(true, GeneralData.Mode.WHITELIST, List.of("XMCBot01"), List.of());
        var settings = new GeneralData.Settings(rule, GeneralData.Rule.DEFAULT, GeneralData.RepairOptions.DEFAULT);
        check(rule.allows("xmcbot01") && !rule.allows("XMCBot02"), "Exact case-insensitive whitelist");
        var blocked = new GeneralData.Rule(true, GeneralData.Mode.BLACKLIST, List.of("XMCBot01"), List.of("XMCBot01"));
        check(!blocked.allows("XMCBot01") && blocked.allows("Someone"), "Blacklist overrides whitelist");
        check(!GeneralData.Settings.DEFAULT.come().enabled() && !GeneralData.Settings.DEFAULT.travel().enabled(), "Defaults disabled");
        check(GeneralData.parseList("One,Two，three One").equals(List.of("one", "two", "three")), "Validate and normalize lists");
        for (String bad : List.of("*", "foo;op me", "bad\nname", "0123456789abcdefg")) {
            boolean rejected = false;try { GeneralData.playerId(bad); } catch (IllegalArgumentException e) { rejected = true; }
            check(rejected, "Invalid ID rejected");
        }
        var handler = new TeleportRequests();
        check(!handler.shouldAccept(come, GeneralData.Rule.DEFAULT, 1000), "Disabled direction does not accept");
        check(!handler.shouldAccept(travel, settings.rule(travel.direction()), 1000), "Two directions independent");
        check(handler.shouldAccept(come, settings.rule(come.direction()), 1000), "Whitelisted incoming accepted");
        check(!handler.shouldAccept(come, rule, 1001), "Duplicate token suppressed");
        handler.clear();check(handler.shouldAccept(come, rule, 1002), "Connection reset clears deduplication");
        Path directory = Files.createTempDirectory("muyu-general-tests");
        try {
            Path file = directory.resolve("general.json");var data = new GeneralData(file);
            data.save(SERVER, settings);data = new GeneralData(file);
            check(data.settings(SERVER).equals(settings), "Settings survive reload");
            check(data.settings(OTHER).equals(GeneralData.Settings.DEFAULT), "Server isolation");
            String corrupt = "{\"version\":1,\"servers\":{\"" + SERVER + "\":{\"acceptCome\":true,\"mode\":\"WHITELIST\",\"whitelist\":[\"*\"],\"blacklist\":[]}}}";
            Files.writeString(file, corrupt);data = new GeneralData(file);
            check(!data.warning().isEmpty() && !data.settings(SERVER).come().enabled(), "Corrupt settings fail closed");
            boolean denied = false;try { data.save(SERVER, settings); } catch (java.io.IOException e) { denied = true; }
            check(denied && Files.readString(file).equals(corrupt), "Corrupt original is never overwritten");
            Path blocker = directory.resolve("not-a-directory");Files.writeString(blocker, "preserve");
            data = new GeneralData(blocker.resolve("general.json"));
            denied = false;try { data.save(SERVER, settings); } catch (java.io.IOException e) { denied = true; }
            check(denied && data.settings(SERVER).equals(GeneralData.Settings.DEFAULT), "Save failure leaves previous policy active");
            Path legacy = directory.resolve("legacy.json");
            String old = "{\"version\":1,\"servers\":{\"" + SERVER + "\":{\"acceptCome\":true,\"acceptTravel\":false,\"mode\":\"WHITELIST\",\"whitelist\":[\"XMCBot01\"],\"blacklist\":[\"blocked_id\"]}}}";
            Files.writeString(legacy, old);data = new GeneralData(legacy);
            check(data.warning().isEmpty() && data.settings(SERVER).come().enabled() && !data.settings(SERVER).travel().enabled(), "Legacy toggle states preserved");
            check(data.settings(SERVER).come().whitelist().equals(List.of("xmcbot01")) && data.settings(SERVER).travel().whitelist().equals(List.of("xmcbot01")), "Shared legacy list migrates to both independent directions");
            check(Files.readString(legacy).equals(old), "Read-only migration does not rewrite the original");
            var travelRule = new GeneralData.Rule(true, GeneralData.Mode.BLACKLIST, List.of("Someone"), List.of("XMCBot01"));
            data.save(SERVER, data.settings(SERVER).rule(TeleportRequests.Direction.TRAVEL, travelRule).repair(new GeneralData.RepairOptions(true)));
            data = new GeneralData(legacy);
            check(data.settings(SERVER).come().whitelist().equals(List.of("xmcbot01")) && data.settings(SERVER).come().mode() == GeneralData.Mode.WHITELIST, "Editing travel policy cannot alter come policy");
            check(data.settings(SERVER).travel().mode() == GeneralData.Mode.BLACKLIST && !data.settings(SERVER).travel().allows("XMCBot01") && data.settings(SERVER).come().allows("XMCBot01"), "Opposite directions enforce separate modes and blacklists");
            check(data.settings(SERVER).repair().autoSwitch(), "Repair preferences survive reload");
            check(Files.readString(legacy).contains("\"version\": 2"), "First save writes v2 schema");
            String previousVersion = Files.readString(legacy).replace("\"autoSwitch\": true", "\"autoSwitch\": true, \"botId\": \"XMCBot01\"");
            Files.writeString(legacy, previousVersion);data = new GeneralData(legacy);
            check(data.warning().isEmpty() && data.settings(SERVER).repair().autoSwitch(), "Old fixed robot ID is ignored while existing settings remain readable");
            Path missing = directory.resolve("missing-servers.json");Files.writeString(missing, "{\"version\":2}");
            data = new GeneralData(missing);check(!data.warning().isEmpty() && data.settings(SERVER).equals(GeneralData.Settings.DEFAULT), "Missing server data is corrupt and fails closed");
        } finally {
            try (var files = Files.walk(directory)) { for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path); }
        }
        System.out.println("Teleport requests: " + checks + " checks passed");
    }
}
