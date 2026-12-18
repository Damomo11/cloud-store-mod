package dev.cloudflight;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.nio.file.*;
import java.lang.reflect.Field;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;

public final class WarehouseLoginTest {
    private static final Minecraft MC = Minecraft.getInstance();
    private static String endpoint;
    private static int checks;
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
    private static void set(HubWarehouse warehouse, String field, Object value) throws Exception {
        Field f = HubWarehouse.class.getDeclaredField(field); f.setAccessible(true); f.set(warehouse, value);
    }
    private static Object get(HubWarehouse warehouse, String field) throws Exception {
        Field f = HubWarehouse.class.getDeclaredField(field); f.setAccessible(true); return f.get(warehouse);
    }
    private static void await(HubWarehouse warehouse, BooleanSupplier condition) throws Exception {
        long deadline = System.currentTimeMillis() + 8000;
        do {
            MC.drain(); warehouse.tick();
            if (condition.getAsBoolean()) return;
            Thread.sleep(5);
        } while (System.currentTimeMillis() < deadline);
        throw new AssertionError("Timeout: " + warehouse.status());
    }
    private static void awaitReady(HubWarehouse warehouse) throws Exception {
        await(warehouse, () -> warehouse.loggedIn() && !warehouse.busy() && !warehouse.refreshingInventory() && warehouse.liveStock());
    }
    private static void mode(String mode) throws Exception { new HubCloudApi(endpoint).request("/api/control/" + mode, null); }
    private static String requests() throws Exception { return new HubCloudApi(endpoint).request("/api/requests", null).toString(); }
    private static HubWarehouse make(Path directory) throws Exception {
        var settings = new HubCloudSettings(directory.resolve("warehouse.json"));
        settings.get("a".repeat(24) + "/fixtureplayer").endpoint = endpoint; settings.save();
        return new HubWarehouse(new FlightClient(), directory);
    }
    private static void reconnect(HubWarehouse warehouse) {
        MC.connection = null; warehouse.tick(); MC.connection = new Minecraft.Connection(); warehouse.tick();
    }
    private static JsonArray orderBodies() throws Exception {
        return new HubCloudApi(endpoint).request("/api/requests", null).getAsJsonArray("orderBodies");
    }
    private static void delegatePickup(HubWarehouse warehouse, Path directory) throws Exception {
        var file = directory.resolve("warehouse.json");
        String server = "a".repeat(24);
        warehouse.setDelegateRecipient("Pickup_02");
        var loaded = new HubCloudSettings(file);
        check(loaded.get(server + "/fixtureplayer").delegateRecipient.equals("Pickup_02"), "Saved pickup ID did not reload");
        check(loaded.get(server + "/anotherplayer").delegateRecipient.isEmpty()
            && loaded.get("b".repeat(24) + "/fixtureplayer").delegateRecipient.isEmpty(), "Pickup ID leaked across profiles");

        warehouse.setCartAmount("fixture-item", 7);
        int before = orderBodies().size();
        for (String invalid : new String[]{"", "Pi", "bad id"}) {
            try { warehouse.withdrawFor(invalid); throw new AssertionError("Invalid pickup ID accepted: " + invalid); }
            catch (IllegalArgumentException expected) { checks++; }
        }
        check(orderBodies().size() == before && warehouse.cart().get("fixture-item") == 7L,
            "Invalid pickup altered the cart or sent an order");

        warehouse.withdrawFor(warehouse.delegateRecipient());
        await(warehouse, () -> !warehouse.busy());
        var orders = orderBodies();
        var delegated = JsonParser.parseString(orders.get(before).getAsString()).getAsJsonObject();
        var item = delegated.getAsJsonArray("items").get(0).getAsJsonObject();
        check(orders.size() == before + 1 && warehouse.cart().isEmpty() && requests().contains("POST /api/action/withdraw"),
            "Delegated pickup must submit exactly one normal withdrawal");
        check(delegated.get("targetUsername").getAsString().equals("Pickup_02")
            && delegated.get("ownerUuid").getAsString().equals("fixture-owner")
            && item.get("itemKey").getAsString().equals("fixture-item") && item.get("amount").getAsInt() == 7,
            "Delegated pickup changed the owner or items, or lost the recipient");

        warehouse.setCartAmount("fixture-item", 1);
        warehouse.withdraw("", false);
        await(warehouse, () -> !warehouse.busy());
        var ordinary = JsonParser.parseString(orderBodies().get(before + 1).getAsString()).getAsJsonObject();
        check(ordinary.get("targetUsername").getAsString().isEmpty() && warehouse.delegateRecipient().equals("Pickup_02"),
            "Normal pickup used or erased the saved delegate");
    }
    private static void gridSettings(Path directory)throws Exception {
        var file=directory.resolve("grid-preferences.json");String scope="a".repeat(24)+"/fixtureplayer";
        for(int size:new int[]{32,33,35,36,48,64,31,65}){
            var settings=new HubCloudSettings(file);var preferences=settings.get(scope);
            preferences.endpoint=endpoint;preferences.tileSize=size;preferences.sessionCookie="cs_sid=retained_fixture";
            preferences.favorites.add("minecraft:stone");settings.save();
            var loaded=new HubCloudSettings(file);var restored=loaded.get(scope);
            check(loaded.warning().isEmpty() && restored.tileSize==(size>=32&&size<=64?size:48),"Grid scale must survive a settings reload within the UI's accepted range: "+size);
            check(restored.sessionCookie.equals("cs_sid=retained_fixture")&&restored.favorites.contains("minecraft:stone"),"Grid settings reload lost the account session or favorites");
        }
    }
    private static void endpointMigration(Path directory)throws Exception {
        check(HubCloudApi.endpoint("tslmc.cc.cd:25555").toString().equals("http://tslmc.cc.cd:25555/"),"official domain was rewritten");
        check(HubCloudApi.DEFAULT_ENDPOINT.equals("http://106.15.65.173:25555")
            && HubCloudApi.endpoint("106.15.65.173:25555/").toString().equals(HubCloudApi.DEFAULT_ENDPOINT+"/"),"direct entry was not normalized");
        check(HubCloudApi.officialEndpoint("TSLMC.CC.CD:25555/") && !HubCloudApi.officialEndpoint("https://106.15.65.173:25555"),"official endpoint scope changed");
        check(HubCloudApi.officialEndpoint(HubCloudApi.DEFAULT_ENDPOINT)&&!HubCloudApi.officialEndpoint("https://other.invalid"),"official integrations accept another warehouse");
        for(String value:new String[]{"http://other.invalid:25555","http://tslmc.cc.cd","http://tslmc.cc.cd:25556","http://tslmc.cc.cd:25555/other","http://tslmc.cc.cd:25555@other.invalid","http://tslmc.cc.cd:25555?next=other","http://tslmc.cc.cd:25555#other",
                "http://106.15.65.173:25556","http://106.15.65.173:25555/other","http://106.15.65.173:25555@other.invalid","http://106.15.65.173:25555?next=other","http://106.15.65.173:25555#other","http://106.15.65.174:25555"}){
            try{HubCloudApi.endpoint(value);throw new AssertionError("Unexpected insecure endpoint accepted: "+value);}catch(IllegalArgumentException expected){checks++;}
        }
        var file=directory.resolve("migration.json");String scope="a".repeat(24)+"/fixtureplayer",other="b".repeat(24)+"/fixtureplayer";
        for(String legacy:new String[]{"https://tslmc.cc.cd","https://tslmc.cc.cd/","https://tslmc.cc.cd:443"}){
            var saved=new HubCloudSettings(file);var profile=saved.get(scope);profile.endpoint=legacy;profile.sessionCookie="cs_sid=legacy_fixture";profile.tileSize=36;profile.favorites.add("minecraft:stone");
            saved.get(other).endpoint=endpoint;saved.get(other).sessionCookie="cs_sid=other_fixture";saved.save();
            var loaded=new HubCloudSettings(file);var migrated=loaded.get(scope);
            check(loaded.warning().isEmpty()&&migrated.endpoint.equals(HubCloudApi.DEFAULT_ENDPOINT)&&migrated.sessionCookie.isEmpty(),"old official entry did not migrate without forwarding its old cookie");
            check(migrated.tileSize==36&&migrated.favorites.contains("minecraft:stone"),"endpoint migration lost UI preferences");
            check(loaded.get(other).endpoint.equals(endpoint)&&loaded.get(other).sessionCookie.equals("cs_sid=other_fixture"),"endpoint migration touched a custom server");
            loaded.save();check(new HubCloudSettings(file).get(scope).endpoint.equals(HubCloudApi.DEFAULT_ENDPOINT),"migrated entry did not survive reload");
        }
    }
    private static void officialHttpLogin(String proxy)throws Exception {
        var address=java.net.URI.create(proxy);var previous=java.net.ProxySelector.getDefault();
        java.net.ProxySelector.setDefault(java.net.ProxySelector.of(new java.net.InetSocketAddress(address.getHost(),address.getPort())));
        try{
            MC.server=new Object();
            var directory=Files.createTempDirectory("warehouse-http-fixture-");var settings=new HubCloudSettings(directory.resolve("warehouse.json"));
            var old=settings.get("a".repeat(24)+"/fixtureplayer");old.endpoint="https://tslmc.cc.cd";old.sessionCookie="cs_sid=legacy_must_not_be_forwarded";settings.save();
            var warehouse=new HubWarehouse(new FlightClient(),directory);reconnect(warehouse);awaitReady(warehouse);
            check(warehouse.preferences().endpoint.equals(HubCloudApi.DEFAULT_ENDPOINT),"actual login still used the stopped HTTPS entry");
            check(MC.connection.commands.size()==1&&!warehouse.preferences().sessionCookie.isEmpty()&&!warehouse.preferences().sessionCookie.equals("cs_sid=legacy_must_not_be_forwarded"),"migrated HTTP entry did not complete a fresh game-identity challenge");
            check(warehouse.recordsSession()!=null,"new official entry lost construction archive authentication");
            checkSharedStore(warehouse);
            var fixture=new HubCloudApi(HubCloudApi.DEFAULT_ENDPOINT);
            fixture.request("/api/control/normal",null);
            warehouse.configure(HubCloudApi.DOMAIN_ENDPOINT,"FixtureBot");awaitReady(warehouse);
            var domainSession=warehouse.preferences().sessionCookie;
            check(warehouse.recordsSession()!=null && fixture.request("/api/requests",null).get("domainSession").getAsBoolean(),"domain login did not reach its own host");
            reconnect(warehouse);awaitReady(warehouse);
            check(MC.connection.commands.isEmpty() && domainSession.equals(warehouse.preferences().sessionCookie),"working domain session was replaced");
            fixture.request("/api/control/both-down",null);reconnect(warehouse);
            await(warehouse,()->!warehouse.busy());
            check(!warehouse.loggedIn() && warehouse.preferences().endpoint.equals(HubCloudApi.DOMAIN_ENDPOINT)
                && domainSession.equals(warehouse.preferences().sessionCookie),"failed anonymous probe changed a saved login");
            fixture.request("/api/control/domain-down",null);reconnect(warehouse);awaitReady(warehouse);
            var saved=new HubCloudSettings(directory.resolve("warehouse.json")).get("a".repeat(24)+"/fixtureplayer");
            var calls=fixture.request("/api/requests",null).getAsJsonArray("requests").toString();
            check(!calls.contains("LEAKED_DOMAIN_COOKIE") && MC.connection.commands.size()==1 && !saved.sessionCookie.equals(domainSession)
                && saved.endpoint.equals(HubCloudApi.DEFAULT_ENDPOINT) && saved.bot.equals("FixtureBot"),"domain fallback did not isolate and persist a new login: "+calls);
            reconnect(warehouse);awaitReady(warehouse);
            check(MC.connection.commands.isEmpty() && warehouse.recordsSession()!=null,"direct login did not survive reconnect");
            fixture.request("/api/control/gateway-down",null);
            MC.connection.commands.clear();
            warehouse.configure(HubCloudApi.DOMAIN_ENDPOINT,"FixtureBot");awaitReady(warehouse);
            check(warehouse.preferences().endpoint.equals(HubCloudApi.DEFAULT_ENDPOINT) && MC.connection.commands.size()==1,
                "new login did not recover from a gateway failure before a challenge was sent");
        }finally{java.net.ProxySelector.setDefault(previous);}
    }
    private static void checkSharedStore(HubWarehouse warehouse) throws Exception {
        var first=warehouse.ownerOptions().getFirst();
        check(first.platform() && first.uuid().isEmpty() && first.label().equals("建造仓库") && !first.isDefault(),"platform store missing from official picker");
        var choices=warehouse.ownerOptions();
        check(choices.stream().filter(HubWarehouse.OwnerOption::platform).count()==1,"duplicate platform warehouse");
        check(!warehouse.buildStore().paired(),"fixture unexpectedly has an OP key");
        String cookie=warehouse.preferences().sessionCookie, original=warehouse.defaultOwner();
        var profile=((com.google.gson.JsonObject)get(warehouse,"me")).deepCopy();
        var organization=choices.stream().filter(o->o.uuid().equals("vault:demo")).findFirst().orElseThrow();
        try {
            HubCloudApi.sharedWarehouse(endpoint,cookie);
            throw new AssertionError("a third-party session could reach the shared service");
        } catch(IllegalArgumentException expected) { checks++; }
        dev.cloudflight.building.GhastBuilder.busy=true;
        try {
            warehouse.switchWarehouse();
            throw new AssertionError("switched stores during construction");
        } catch(IllegalStateException expected) { checks++; }
        finally { dev.cloudflight.building.GhastBuilder.busy=false; }
        // Keep the authenticated official proxy session. Never send fixture credentials to a live host.
        var server=MC.server;MC.server=null;
        try {
            warehouse.chooseWarehouse(first);
            var shared=(HubCloudApi)get(warehouse,"api");
            check(warehouse.privateMode() && shared.shared() && !warehouse.opAccess(),"switch granted OP or missed shared mode");
            check(warehouse.items().isEmpty() && !warehouse.liveStock(),"official inventory leaked across the switch");
            check(cookie.equals(shared.session()),"lost the verified player session");
            check(warehouse.ownerOptions().equals(choices)&&warehouse.ownerLabel().equals("建造仓库"),"platform must keep the same warehouse list offline");
            warehouse.chooseWarehouse(first);
            check(warehouse.privateMode(),"choosing the current platform should keep it selected");
            checkSharedQueue(warehouse);
            for (String route : new String[]{"/api/op/status","/api/../api/op/action","/api/../../other"}) {
                try { shared.request(route,null); throw new AssertionError("unscoped shared request "+route); }
                catch(java.io.IOException expected) { check(!(expected instanceof HubCloudApi.Unreachable),"unexpected external request"); }
            }
            set(warehouse,"pendingDeposit","pending-receipt");
            try { warehouse.chooseWarehouse(organization); throw new AssertionError("switched before deposit receipt"); }
            catch(IllegalStateException expected){checks++;}
            set(warehouse,"pendingDeposit","");
            warehouse.chooseWarehouse(organization);
            var accept=HubWarehouse.class.getDeclaredMethod("acceptMe",com.google.gson.JsonObject.class);accept.setAccessible(true);
            accept.invoke(warehouse,profile);
            check(organization.uuid().equals(warehouse.owner()) && original.equals(warehouse.defaultOwner()),"picker ignored non-default public target");
            warehouse.chooseWarehouse(first);
            warehouse.chooseWarehouse(organization);
            var reduced=profile.deepCopy();
            reduced.getAsJsonArray("owners").remove(1);
            accept.invoke(warehouse,reduced);
            check(original.equals(warehouse.owner()) && !warehouse.ownerOptions().contains(organization),"revoked cached owner remained accessible");
            try { warehouse.chooseWarehouse(organization); throw new AssertionError("stale warehouse choice was accepted"); }
            catch(IllegalStateException expected){checks++;}
            check(!warehouse.privateMode() && cookie.equals(warehouse.preferences().sessionCookie),"switch back changed original credentials");
        } finally { MC.server=server; }
        reconnect(warehouse);awaitReady(warehouse);
        check(original.equals(warehouse.defaultOwner()) && MC.connection.commands.isEmpty(),"default warehouse or login changed");
    }
    private static void checkSharedQueue(HubWarehouse hub) throws Exception {
        var body=JsonParser.parseString("{\"requestId\":\"shared-order-01\"}").getAsJsonObject();
        var task=JsonParser.parseString("""
            {"username":"FixturePlayer","targetUsername":"FixturePlayer","botName":"Muyuoa",
             "requestId":"shared-order-01","phase":"queued","type":"withdraw-deposit"}
            """).getAsJsonObject();
        var reply=new com.google.gson.JsonObject();
        reply.add("ownActive",task);reply.add("active",task);
        set(hub,"loggedIn",true);
        var track=HubWarehouse.class.getDeclaredMethod("trackDelivery",body.getClass(),reply.getClass());track.setAccessible(true);
        var update=HubWarehouse.class.getDeclaredMethod("updateDelivery",reply.getClass());update.setAccessible(true);
        track.invoke(hub,body,reply);
        check((long)get(hub,"deliveryUntil")>System.currentTimeMillis()+120000,"order lost invitation before leaving queue");
        task.addProperty("phase","tpa");update.invoke(hub,reply);
        var tpa=new TeleportRequests.Request("Muyuoa",TeleportRequests.Direction.COME,"tsl tpa accept fixture");
        check(hub.expectsDelivery(tpa) && (long)get(hub,"deliveryUntil")<=System.currentTimeMillis()+120000,"dispatch timer did not narrow");
        task.addProperty("requestId","unrelated");
        check(!hub.expectsDelivery(tpa),"other order accepted");
        task.addProperty("requestId","shared-order-01");hub.acceptedDelivery();
        check(!hub.expectsDelivery(tpa),"first invitation replayed");
        task.add("progress",JsonParser.parseString("{\"leg\":\"return\"}"));update.invoke(hub,reply);
        check(hub.expectsDelivery(tpa),"verified return invitation ignored");
        hub.acceptedDelivery();
        check(!hub.expectsDelivery(tpa),"third invitation accepted");
        reply.add("ownActive",com.google.gson.JsonNull.INSTANCE);update.invoke(hub,reply);
        check(hub.activeTaskMessage().isEmpty(),"completed order held the warehouse switch");
    }
    public static void main(String[] args) throws Exception {
        endpoint = args[0];
        Path directory = Files.createTempDirectory("warehouse-login-fixture-");
        endpointMigration(directory);
        gridSettings(directory);
        mode("normal"); HubWarehouse warehouse = make(directory);
        MC.connection = new Minecraft.Connection(); warehouse.tick();
        check(!warehouse.connected(), "Connection appearing before the player must not initialize early");
        MC.player = new Minecraft.Player(); MC.level = new Object();
        awaitReady(warehouse);
        check(MC.connection.commands.size() == 1, "Joining without a session automatically sends one login challenge");
        check(!warehouse.preferences().sessionCookie.isEmpty(), "Only a verified session is saved");
        refreshFailures(warehouse, directory);
        damagedCache(warehouse, directory);
        compactQueries(warehouse);
        cacheSwitching(warehouse);
        check(!new HubCloudSettings(directory.resolve("warehouse.json")).get("a".repeat(24) + "/fixtureplayer").sessionCookie.isEmpty(), "Session survives a settings reload");
        var stored = new HubCloudSettings(directory.resolve("warehouse.json"));
        check(stored.get("b".repeat(24) + "/fixtureplayer").sessionCookie.isEmpty(), "Another game server has no session");
        check(stored.get("a".repeat(24) + "/anotherplayer").sessionCookie.isEmpty(), "Another player has no session");
        if (Files.getFileStore(directory).supportsFileAttributeView("posix"))
            check(Files.getPosixFilePermissions(directory.resolve("warehouse.json")).equals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")), "Session file is private");
        mode("slow-me"); warehouse = make(directory); reconnect(warehouse);
        HubWarehouse preview = warehouse;
        await(warehouse, () -> preview.canBrowse() && !preview.loggedIn());
        check(!warehouse.liveStock() && warehouse.busy(), "Saved stock is visible while authentication is still pending");
        try { warehouse.setCartAmount("fixture-item", 1); throw new AssertionError("Cached preview cannot place an order"); }
        catch (IllegalStateException expected) { checks++; }
        awaitReady(warehouse);
        check(MC.connection.commands.isEmpty(), "A saved session restores without sending a chat command");
        check(!requests().contains("login/challenge"), "Restoring a session skips both challenge requests");
        var profileMethod = HubWarehouse.class.getDeclaredMethod("profilePath"); profileMethod.setAccessible(true);
        Files.delete((Path)profileMethod.invoke(warehouse));
        mode("slow-inventory"); warehouse = make(directory); reconnect(warehouse);
        HubWarehouse oldCache = warehouse;
        await(warehouse, () -> oldCache.loggedIn() && !oldCache.items().isEmpty() && !oldCache.liveStock());
        check(!warehouse.busy() && (boolean)get(warehouse, "busy"), "Background stock refresh does not lock cached stock actions");
        warehouse.setCartAmount("fixture-item", 1);
        long actionStarted = System.nanoTime();
        warehouse.preview("");
        await(warehouse, () -> !oldCache.busy());
        check(warehouse.lastPlanJson() != null && !warehouse.liveStock(), "Cached stock can be previewed without a completed inventory download");
        check((System.nanoTime() - actionStarted) / 1_000_000 < 1500, "Order preview interrupts a slow stock refresh");
        warehouse.withdraw("", false); await(warehouse, () -> !oldCache.busy());
        check(warehouse.cart().isEmpty() && requests().contains("POST /api/action/withdraw"), "Cached stock can be withdrawn");
        warehouse.setCartAmount("fixture-item", 1); warehouse.withdraw("", true);
        await(warehouse, () -> !oldCache.busy());
        check(warehouse.cart().isEmpty() && requests().contains("POST /api/action/withdraw-deposit"), "Withdraw and deposit also accepts cached stock");
        mode("insufficient"); warehouse.setCartAmount("fixture-item", 1000); warehouse.withdraw("", false);
        await(warehouse, () -> !oldCache.busy());
        check(warehouse.status().contains("库存不足") && !warehouse.cart().isEmpty(), "Server stock rejection remains visible and preserves the cart");
        check(requests().split("POST /api/action/withdraw", -1).length == 2, "A rejected withdrawal is not automatically resubmitted");
        mode("normal"); warehouse.refresh(); awaitReady(warehouse);
        check(warehouse.liveStock(), "A later refresh can still replace cached stock");
        delegatePickup(warehouse, directory);
        String originalCookie = ((HubCloudApi)get(warehouse, "api")).session();
        var bridgeApi = new HubCloudApi(endpoint, java.time.Duration.ofSeconds(30), java.net.URI.create(endpoint + "/bridge/restock"));
        bridgeApi.session(originalCookie); set(warehouse, "api", bridgeApi);
        warehouse.preferences().endpoint = HubCloudApi.DEFAULT_ENDPOINT;
        String restockId = java.util.UUID.randomUUID().toString();
        warehouse.remindRestock("minecraft:stone", "Stone", "fixture-item", null, "item", restockId);
        await(warehouse, () -> oldCache.restockSent(restockId));
        check(bridgeApi.session().equals(originalCookie), "A reminder response cannot replace the warehouse session cookie");
        check(requests().contains("bridgeRequests") && !requests().contains("\"amount\":null"), "Reminder quantity can be omitted");
        String quantityRestock = java.util.UUID.randomUUID().toString();
        warehouse.remindRestock("minecraft:stone", "Stone", "fixture-item", 64L, "craft", quantityRestock);
        await(warehouse, () -> oldCache.restockSent(quantityRestock));
        check(requests().contains("\"amount\":64"), "Craft reminders preserve the requested missing quantity");
        try { warehouse.remindRestock("minecraft:stone", "Stone", "", 0L, "shortage", java.util.UUID.randomUUID().toString());
            throw new AssertionError("Zero quantities must be rejected"); }
        catch (IllegalArgumentException expected) { checks++; }
        warehouse.preferences().endpoint = endpoint;
        mode("expired"); reconnect(warehouse); awaitReady(warehouse);
        check(MC.connection.commands.size() == 1, "Expired sessions automatically complete a fresh challenge");
        mode("wrong-user"); reconnect(warehouse); awaitReady(warehouse);
        check(MC.connection.commands.size() == 1, "A session for another account is discarded and reverified");
        HubWarehouse current = warehouse;
        mode("unauthorized"); reconnect(warehouse); await(warehouse, () -> !current.busy());
        check(!warehouse.loggedIn() && (boolean)get(warehouse, "autoLoginPending"), "HTTP 401 clears authentication and schedules login");
        check((long)get(warehouse, "nextLoginAttempt") - System.currentTimeMillis() <= 250, "An expired credential skips network failure backoff");
        set(warehouse, "nextLoginAttempt", 0L); awaitReady(warehouse);
        check(MC.connection.commands.size() == 1, "HTTP 401 recovery verifies identity with a new challenge");
        mode("expired"); warehouse.watch(true); set(warehouse, "nextPoll", 0L); warehouse.tick();
        await(warehouse, () -> !current.busy() && !current.refreshingInventory());
        check(!warehouse.loggedIn() && (boolean)get(warehouse, "autoLoginPending"), "A logged-out me response during polling schedules login");
        set(warehouse, "nextLoginAttempt", 0L); awaitReady(warehouse);
        check(warehouse.loggedIn(), "Polling can recover a revoked session");
        mode("normal"); warehouse.logout();
        await(warehouse, () -> !current.busy());
        check(!warehouse.loggedIn() && warehouse.preferences().sessionCookie.isEmpty(), "Logout clears the saved session");
        warehouse.tick(); check(!warehouse.busy(), "Logout suppresses auto login for this connection");
        mode("pending"); set(warehouse, "nextPoll", System.currentTimeMillis() + 60_000); warehouse.login();
        await(warehouse, warehouse::challengePending);
        long firstDelay = (long)get(warehouse, "nextPoll") - System.currentTimeMillis();
        check(firstDelay >= 0 && firstDelay <= 250, "Starting login replaces the old 60 second timer");
        await(warehouse, () -> requestsUnchecked().contains("GET /api/login/challenge"));
        await(warehouse, () -> !current.busy());
        long delay = (long)get(warehouse, "nextPoll") - System.currentTimeMillis();
        check(delay > 0 && delay <= 1000, "Pending login uses its own one second poll interval");
        mode("normal"); set(warehouse, "nextPoll", 0L); awaitReady(warehouse);
        mode("logout-expired"); warehouse.logout(); await(warehouse, () -> !current.busy());
        check(!warehouse.loggedIn() && !(boolean)get(warehouse, "autoLoginPending"), "An expired logout response does not log the user in again");
        mode("failure"); warehouse.login();
        for (int attempt = 1; attempt <= 4; attempt++) {
            await(warehouse, () -> !current.busy());
            check((int)get(warehouse, "loginFailures") == attempt, "Login failure is counted");
            if (attempt < 4) {
                check((boolean)get(warehouse, "autoLoginPending"), "Transient login failure schedules a retry");
                set(warehouse, "nextLoginAttempt", 0L); warehouse.tick();
            }
        }
        check(!(boolean)get(warehouse, "autoLoginPending"), "Automatic login stops after three retries");
        mode("normal"); warehouse.login();
        long deadline = System.currentTimeMillis() + 8000;
        while (MC.callbacks.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5);
        check(!MC.callbacks.isEmpty(), "A completed old request is waiting for its callback");
        MC.connection = null; warehouse.tick(); MC.drain();
        check(!warehouse.loggedIn() && !warehouse.connected(), "A disconnected connection ignores the old login callback");
        MC.server = null; MC.connection = new Minecraft.Connection(); warehouse.tick();
        check(!warehouse.busy(), "Single player does not start automatic cloud login");
        warehouse.preferences().sessionCookie = "cs_sid=fixture";
        warehouse.configure(endpoint + "/other", "");
        check(warehouse.preferences().sessionCookie.isEmpty() && ((HubCloudApi)get(warehouse, "api")).session().isEmpty(), "Changing the endpoint discards the old session before any request");
        try {
            new HubCloudApi(endpoint).session("cs_sid=fixture\r\nInjected: value");
            throw new AssertionError("Cookie header injection must be rejected");
        } catch (IllegalArgumentException expected) { checks++; }
        var api = new HubCloudApi(endpoint);
        check(api.request("/api/compressed", null).get("value").getAsString().equals("compressed inventory"), "Gzip HTTP responses are decoded");
        try { api.request("/api/oversized", null); throw new AssertionError("Oversized decompressed data must fail"); }
        catch (java.io.IOException expected) { check(expected.getMessage().contains("响应过大"), "Decoded gzip payload retains the size limit"); }
        long started = System.nanoTime();
        try { new HubCloudApi(endpoint, java.time.Duration.ofMillis(400)).request("/api/slow-body", null); throw new AssertionError("Slow bodies must time out"); }
        catch (java.io.IOException expected) { check((System.nanoTime() - started) / 1_000_000 < 1500, "The deadline covers the body after headers arrive"); }
        officialHttpLogin(args[1]);
        System.out.println("Passed " + checks + " warehouse login checks using local HTTPS and isolated official-HTTP proxy fixture, without a game client");
    }
    private static String requestsUnchecked() {
        try { return requests(); } catch (Exception error) { throw new RuntimeException(error); }
    }
    private static void refreshFailures(HubWarehouse w, Path directory) throws Exception {
        mode("stock"); w.refresh(); awaitReady(w);
        var path = HubWarehouse.class.getDeclaredMethod("snapshotPath", String.class); path.setAccessible(true);
        Path snapshot = (Path)path.invoke(w, w.owner());
        var worker = (java.util.concurrent.ExecutorService)get(w, "worker");
        worker.submit(() -> {}).get();
        String good = Files.readString(snapshot);
        long timestamp = (long)get(w, "stockAt");
        String key = w.items().getFirst().key();
        w.cart(w.items().getFirst(), 37);
        int commands = MC.connection.commands.size(), orders = orderBodies().size();
        var original = (HubCloudApi)get(w, "api");
        var quick = new HubCloudApi(endpoint, java.time.Duration.ofMillis(600));
        quick.session(original.session()); set(w, "api", quick);
        mode("slow-inventory"); w.refresh();
        await(w, () -> !w.busy() && !w.refreshingInventory());
        check(w.botPickup() && w.status().contains("超时") && Files.readString(snapshot).equals(good)
                && w.items().getFirst().amount() == 104, "Timeout replaced stock or blocked the bot: " + w.status() + ", bot=" + w.botPickup());
        set(w, "api", original);
        for (String failure : new String[]{"missing", "wrong-owner", "partial", "bad-count", "bad-delta",
                                           "bad-unchanged", "inventory-down", "bad-profile", "site-down"}) {
            mode(failure); w.refresh();
            await(w, () -> !w.busy() && !w.refreshingInventory());
            worker.submit(() -> {}).get();
            check(w.loggedIn() && !w.liveStock() && w.items().size() == 1 && w.items().getFirst().amount() == 104
                    && w.cart().get(key) == 37L && timestamp == (long)get(w, "stockAt")
                    && Files.readString(snapshot).equals(good), "Bad refresh changed inventory, cart or time: " + failure);
        }
        check(MC.connection.commands.size() == commands && orderBodies().size() == orders, "Refresh submitted an order");
        check(w.botPickup() && w.canPickUp(), "Manual withdrawal is unavailable while the website is down");
        w.withdrawFor("Pickup_02");
        check(MC.connection.commands.size() == commands + 1 && MC.connection.commands.getLast().equals(
                "msg FixtureBot !个人 取 *a1b2c3*37*-@Pickup_02") && w.cart().isEmpty() && orderBodies().size() == orders,
                "Website failure did not route a single confirmed delegate order through the bot");
        var offline = make(directory); reconnect(offline);
        await(offline, () -> !offline.busy() && offline.canBrowse());
        check(!offline.loggedIn() && offline.items().getFirst().amount() == 104, "Offline cache must not grant a web session");
        offline.cart(offline.items().getFirst(), 5); offline.withdraw("", false);
        check(MC.connection.commands.equals(java.util.List.of("msg FixtureBot !个人 取 *a1b2c3*5*")),
                "Reconnecting during an outage should still allow one in-game withdrawal");
        try { offline.deposit(); throw new AssertionError("Offline preview granted web access"); }
        catch (IllegalStateException expected) { checks++; }
        var dirt = new HubWarehouse.Item("item:minecraft:dirt", "minecraft:dirt", "Dirt", "", 0, 0, null);
        offline.cart(dirt, 1);
        offline.cart(offline.itemByKey(dirt.key()), 4);
        check(offline.cart().size() == 1 && offline.cart().get(dirt.key()) == 4L, "Editing an ID-based item duplicated the order");
        offline.cart(offline.items().getFirst(), 2); offline.withdraw("", false);
        check(MC.connection.commands.getLast().equals("msg FixtureBot !个人 取 *minecraft:dirt*4*-*a1b2c3*2*"),
                "An item absent from stale stock must use its own ID, not a source box key");
        for (int i=0; i<15; i++) offline.setCartAmount("item:minecraft:test_"+i, 64);
        try { offline.withdraw("", false); throw new AssertionError("Overlong chat order was submitted"); }
        catch (IllegalStateException expected) {
            check(MC.connection.commands.size() == 2 && offline.cart().size() == 15, "Truncated or lost a long order");
        }
        mode("stock"); reconnect(w); awaitReady(w);
        mode("forbidden"); w.refresh(); await(w, () -> !w.refreshingInventory());
        check(!w.botPickup() && !w.liveStock() && w.items().getFirst().amount() == 104,
                "Access denial was mistaken for website downtime");
        mode("delta"); w.refresh(); awaitReady(w);
        check(w.items().getFirst().amount() == 12 && !w.botPickup(), "Valid delta failed to restore web inventory");
        mode("stock");
        w.selectOwner("vault:demo"); awaitReady(w);
        w.setCartAmount(key, 12); mode("inventory-down"); w.refresh();
        await(w, () -> !w.busy() && !w.refreshingInventory());
        w.withdraw("", false);
        check(MC.connection.commands.equals(java.util.List.of("msg FixtureBot !demo 取 *a1b2c3*12*")),
                "Custom warehouse was silently replaced by the default");
        w.selectOwner("fixture-owner"); mode("stock"); w.refresh(); awaitReady(w);
        w.setCartAmount(key, 7); mode("lost-receipt"); w.withdraw("", false);
        await(w, () -> !w.busy() && !w.refreshingInventory());
        check(MC.connection.commands.size() == 1 && w.cart().get(key) == 7L && orderBodies().size() == orders + 1 && w.status().contains("勿重复下单"),
                "Uncertain HTTP submission was retried or lost its cart");
        mode("empty"); w.refresh(); awaitReady(w);
        check(w.items().isEmpty() && w.cart().get(key) == 7L, "Valid empty stock should replace inventory but preserve cart");
        try { w.cart(dirt, 3); throw new AssertionError("Confirmed empty stock accepted a new unavailable item"); }
        catch (IllegalArgumentException expected) { checks++; }
        mode("site-down"); w.refresh(); await(w, () -> !w.refreshingInventory());
        check(w.items().isEmpty() && w.canPickUp(), "Verified empty inventory should remain empty on later failures");
        w.cart(dirt, 4);
        mode("empty"); w.refresh(); awaitReady(w);
        w.cart(w.itemByKey(dirt.key()), 6);
        check(w.cart().get(dirt.key()) == 6L, "Refreshing made the existing ID-based order uneditable");
        w.removeCart(dirt.key());
        mode("stock"); w.refresh(); awaitReady(w);
        mode("slow-me"); w.refresh();
        check(w.canPickUp(), "A slow profile refresh blocks a confirmed withdrawal");
        w.withdraw("", false); await(w, () -> !w.busy());
        check(w.cart().isEmpty() && orderBodies().size() == orders + 2 && MC.connection.commands.size() == 1,
                "A slow profile refresh lost or duplicated the foreground order");
        w.clearCart(); w.watch(false);
    }
    private static void damagedCache(HubWarehouse current, Path directory) throws Exception {
        var path = HubWarehouse.class.getDeclaredMethod("snapshotPath", String.class);
        path.setAccessible(true);
        Path profile = (Path)path.invoke(current, "profile"), inventory = (Path)path.invoke(current, current.owner());
        ((java.util.concurrent.ExecutorService)get(current, "worker")).submit(() -> {}).get();
        String account = Files.readString(profile), stock = Files.readString(inventory);
        Object server = MC.server;
        var original = MC.connection;
        try {
            MC.server = null; // Exercise disk preview alone, before background authentication can replace it.
            var saved = JsonParser.parseString(account).getAsJsonObject();
            saved.getAsJsonArray("owners").add(com.google.gson.JsonNull.INSTANCE);
            saved.getAsJsonArray("owners").add("not an owner");
            Files.writeString(profile, saved.toString());
            for (String badFlag : new String[]{"null", "{}", "[]"}) {
                var data = JsonParser.parseString(stock).getAsJsonObject();
                data.getAsJsonArray("items").get(0).getAsJsonObject().add("detailsPending", JsonParser.parseString(badFlag));
                Files.writeString(inventory, data.toString());
                var cache = make(directory); reconnect(cache);
                var worker = (java.util.concurrent.ExecutorService)get(cache, "worker");
                try {
                    worker.submit(() -> {}).get(); MC.drain();
                    check(!cache.loggedIn() && !cache.canPickUp() && !cache.liveStock(), "Disk preview granted permissions");
                    check(cache.items().size() == 1 && cache.items().getFirst().amount() == 104, "Invalid optional details lost valid stock");
                    check(cache.ownerLabel().equals("Fixture") && cache.ownerOptions().size() == 2, "Malformed owner entries reached UI");
                } finally { worker.shutdownNow(); }
            }
        } finally {
            MC.server = server; MC.connection = original;
            Files.writeString(profile, account); Files.writeString(inventory, stock);
        }
    }
    private static void compactQueries(HubWarehouse warehouse)throws Exception {
        mode("compact");warehouse.refresh();awaitReady(warehouse);
        check(warehouse.items().getFirst().loose()==32&&warehouse.items().getFirst().boxed()==128,"Compact stock lost loose/boxed quantities: "+warehouse.items()+" status="+warehouse.status()+" requests="+requests());
        warehouse.ensureDetails(warehouse.items().getFirst());warehouse.ensureDetails(warehouse.items().getFirst());
        await(warehouse,()->!warehouse.items().getFirst().source().get("detailsPending").getAsBoolean());
        check(requests().split("POST /api/inventory/details",-1).length==2,"Hover did not coalesce duplicate detail requests");
        warehouse.refresh();awaitReady(warehouse);
        check(requests().contains("since=r1")&&warehouse.items().getFirst().amount()==160,"Unchanged revision lost existing stock");
        check(!warehouse.items().getFirst().source().get("detailsPending").getAsBoolean(),"Quantity refresh discarded verified details");
        var api=(HubCloudApi)get(warehouse,"api");var body=new com.google.gson.JsonObject();body.addProperty("ownerUuid","fixture-owner");var items=new com.google.gson.JsonArray();var row=new com.google.gson.JsonObject();row.addProperty("item","minecraft:stone");row.addProperty("amount",12);items.add(row);body.add("items",items);
        check(api.request("/api/inventory/query",body).get("stockOnly").getAsBoolean(),"Targeted material query was not used");
        var old=com.google.gson.JsonParser.parseString("{\"format\":2,\"ownerUuid\":\"owner\",\"revision\":\"r1\",\"items\":[{\"itemKey\":\"a\"},{\"itemKey\":\"b\"}]}").getAsJsonObject();
        var delta=com.google.gson.JsonParser.parseString("{\"ownerUuid\":\"owner\",\"revision\":\"r2\",\"baseRevision\":\"r1\",\"delta\":true,\"items\":[{\"itemKey\":\"c\"}],\"removed\":[\"b\"]}").getAsJsonObject();
        var merged=HubWarehouse.mergeStockDelta(old,delta);
        check(merged.getAsJsonArray("items").size()==2&&merged.getAsJsonArray("items").get(0)==old.getAsJsonArray("items").get(0),"Incremental update lost stable rows or retained removed items");
        check(merged.get("revision").getAsString().equals("r2")&&!merged.has("delta"),"Incremental response was not materialized for persistent cache");
        try{HubWarehouse.mergeStockDelta(merged,delta);throw new AssertionError("Wrong-base delta was accepted");}catch(java.io.IOException expected){}
        mode("normal");check(api.request("/api/inventory/query",body).get("ok").getAsBoolean(),"Old server route did not fall back safely");
        warehouse.refresh();awaitReady(warehouse);
    }
    @SuppressWarnings("unchecked")
    private static void cacheSwitching(HubWarehouse warehouse)throws Exception {
        var cache=(java.util.Map<String,Object>)get(warehouse,"cache");
        var other=com.google.gson.JsonParser.parseString("{\"items\":[{\"itemKey\":\"other-item\",\"itemId\":\"minecraft:dirt\",\"available\":11}],\"tslHubSnapshotAt\":1234567890000}").getAsJsonObject();var stockType=Class.forName("dev.cloudflight.HubWarehouse$Stock");var stockConstructor=stockType.getDeclaredConstructors()[0];stockConstructor.setAccessible(true);cache.put("fixture-other",stockConstructor.newInstance(other,HubWarehouse.flatten(other)));
        String before=requests();warehouse.selectOwner("fixture-other");MC.drain();
        check(warehouse.items().size()==1&&warehouse.items().getFirst().id().equals("minecraft:dirt")&&!warehouse.liveStock(),"Warm owner switch did not use the correct cached inventory");
        check(requests().equals(before)&&!warehouse.refreshingInventory(),"Warm owner switch sent an unnecessary HTTP request");
        check(!warehouse.stockStatus().contains("时间未知"),"Snapshot timestamp is not visible");
        warehouse.selectOwner("fixture-owner");check(requests().equals(before)&&warehouse.items().getFirst().id().equals("minecraft:stone"),"Switching back lost a warm cache or mixed owners");
        var pathMethod=HubWarehouse.class.getDeclaredMethod("snapshotPath",String.class);pathMethod.setAccessible(true);
        Path invalid=(Path)pathMethod.invoke(warehouse,"fixture-invalid");Files.createDirectories(invalid.getParent());Files.writeString(invalid,"invalid JSON");
        warehouse.selectOwner("fixture-invalid");awaitReady(warehouse);check(requests().contains("owner=fixture-invalid"),"Corrupt cold cache prevented a network fallback");
        Path legacy=(Path)pathMethod.invoke(warehouse,"fixture-legacy");var old=other.deepCopy();old.remove("tslHubSnapshotAt");Files.writeString(legacy,old.toString());
        before=requests();warehouse.selectOwner("fixture-legacy");await(warehouse,()->!warehouse.items().isEmpty());
        check(requests().equals(before)&&!warehouse.stockStatus().contains("时间未知"),"Disk cache was queried again or lost its modification timestamp");
        warehouse.selectOwner("fixture-owner");warehouse.refresh();awaitReady(warehouse);check(warehouse.liveStock(),"Explicit refresh did not replace cached stock");
    }
}
