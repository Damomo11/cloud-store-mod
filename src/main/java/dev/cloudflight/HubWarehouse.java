package dev.cloudflight;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;

/** All public state belongs to the client thread. Only HTTP/file reads run on the worker. */
public final class HubWarehouse {
    private static final long IDLE_POLL_MS = 60_000;
    private static final long TASK_POLL_MS = 15_000;
    private static final long INVENTORY_POLL_MS = 60_000;
    private static final Pattern PLAYER_ID_INPUT = Pattern.compile("[A-Za-z0-9_]{0,16}");
    private static final Pattern PICKUP_KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+\\|([a-fA-F0-9]{6})[a-fA-F0-9]*");
    public record Item(String key, String id, String name, String detail, long loose, long boxed, JsonObject source) {
        public long amount() { return Math.addExact(loose, boxed); }
        public String shortKey() { return key.substring(Math.max(0, key.length() - 6)); }
        public boolean virtual() { return source == null || !source.has("itemKey"); }
    }
    public record OwnerOption(String uuid, String label, boolean isDefault, boolean platform) {}
    private static final OwnerOption BUILD_STORE = new OwnerOption("", "建造仓库", false, true);
    private List<OwnerOption> publicChoices = List.of();
    private String requestedPublicOwner = "";
    private record Stock(JsonObject json, List<Item> items) {}
    private final FlightClient app;
    private final HubCloudSettings settings;
    private final Path cacheDirectory;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "muyu-cloud"); t.setDaemon(true); return t; });
    private Future<?> requestTask;
    private HubCloudApi api;
    private final HubBuildStore buildStore = new HubBuildStore();
    private String privateCraftId = "";
    public HubBuildStore buildStore() { return buildStore; }
    public boolean privateMode() { return !scope.isEmpty() && preferences().useBuildStore; }
    public boolean opAccess() { return admin || buildStore.paired(); }
    public boolean canSwitchWarehouse() {
        return connected() && (privateMode() || buildStore.paired() ||
            (loggedIn && HubCloudApi.officialEndpoint(preferences().endpoint) && api != null && !api.session().isEmpty()));
    }
    private String stockEndpoint() { return privateMode() ? HubCloudApi.BUILD_ENDPOINT : preferences().endpoint; }
    public void switchWarehouse() throws Exception { switchWarehouse(""); }
    private void switchWarehouse(String targetOwner) throws Exception {
        requireFreeCart();
        if (!canSwitchWarehouse()) throw new IllegalStateException("请先登录官方云仓");
        if (dev.cloudflight.building.GhastBuilder.warehouseBusy())
            throw new IllegalStateException("请先结束施工与自动续建，并在原仓核对未完成的订单");
        if (buildOwnedRequests || !craftPending.isEmpty() || ownActiveTask() || areaVisits != null || !pendingDeposit.isEmpty() || waitingForPickupTask || !cart.isEmpty()
            || (busy() && !signingIn) || System.currentTimeMillis() < deliveryUntil)
            throw new IllegalStateException("请先结束建造、交接和待处理订单并清空取货清单");
        var previous = privateMode() ? List.<OwnerOption>of() : publicOptions(me,defaultOwner);
        var selected = preferences();
        String originalCookie = selected.sessionCookie;
        if (!privateMode() && !buildStore.paired()) selected.sessionCookie = api.session();
        selected.useBuildStore = !selected.useBuildStore;
        try { settings.save(); } catch (IOException failure) {
            selected.useBuildStore = !selected.useBuildStore; selected.sessionCookie = originalCookie; throw failure;
        }
        // Tear down the previous generation before any further calls are accepted.
        connection = null; tick();
        if (privateMode()) publicChoices = previous;
        else if (connected()) requestedPublicOwner = targetOwner;
    }
    private Object connection;
    private String scope = "", self = "", owner = "", defaultOwner = "", bot = "";
    private int generation, revision;
    private long nextPoll, challengeDeadline, lastInventoryRequest, nextLoginAttempt,stockAt;
    private boolean autoLoginPending, signingIn;
    private int loginFailures;
    private String sessionWarning = "";
    private boolean inventoryDirty;
    private long deliveryUntil;
    private String deliveryOrder = "";
    private ReturnVisit returnVisit;
    private WarehouseArea.Visits areaVisits;
    private BooleanSupplier areaInRange;
    private TeleportRequests.Request checkedAreaRequest;
    private String pendingDeposit = "";
    private boolean waitingForPickupTask;
    private long quotaUsed = -1, quotaTotal = -1;
    private boolean busy, loggedIn, admin, challenge, watch;
    private boolean liveStock, inventoryRequest, readUnavailable;
    private boolean buildOwnedRequests;
    private String status = "请登录云仓", detail = "", craftPending = "", craftBot = "", lastInfoKind = "";
    private String sentRestockId = "", fleetRecipient = "", pickupBot = "";
    private long fleetReplyUntil;
    private long craftReceiptSequence;
    private String lastCraftReceipt = "";
    private String craftItem="",craftOwner="",craftProblem="";
    private String craftName="";
    private long craftAmount;
    private HubCraftReply.Notice craftNotice=new HubCraftReply.Notice(0,"","","",HubCraftReply.Kind.OTHER,"");
    private JsonObject me = new JsonObject();
    private JsonObject lastPlan, lastInfoJson;
    private List<Item> items = List.of();
    private final Map<String, Stock> cache = new HashMap<>();
    private final ExecutorService detailWorker = Executors.newSingleThreadExecutor(r -> { var t=new Thread(r,"tsl-item-details");t.setDaemon(true);return t; });
    private final Set<String> loadingDetails = new HashSet<>();
    private final Map<String,Long> detailRetry = new HashMap<>();
    private final Map<String,JsonObject> itemDetails = new LinkedHashMap<>();
    private Future<?> detailTask;
    private final LinkedHashMap<String, Long> cart = new LinkedHashMap<>();
    private HubCartCraft cartCraft;
    private final ArrayDeque<String> replies = new ArrayDeque<>();
    HubWarehouse(FlightClient app, Path directory) {
        this.app = app; settings = new HubCloudSettings(directory.resolve("warehouse.json")); cacheDirectory = directory.resolve("warehouse-cache");
    }
    void tick() {
        Minecraft mc = Minecraft.getInstance();
        Object current = mc.getConnection();
        if (current != connection) {
            publicChoices = List.of(); requestedPublicOwner = "";
            cartCraft = null;
            if (requestTask != null) requestTask.cancel(true);
            if(detailTask!=null)detailTask.cancel(true);loadingDetails.clear();detailRetry.clear();
            fleetRecipient = pickupBot = ""; fleetReplyUntil = 0;
            connection = current; generation++; busy = inventoryRequest = false; loggedIn = admin = challenge = watch = false;
            clearAreaVisits();
            pendingDeposit = "";
            buildOwnedRequests=false;
            inventoryDirty = readUnavailable = waitingForPickupTask = false; nextPoll = lastInventoryRequest = stockAt = 0;
            items = List.of(); cache.clear(); cart.clear(); me = new JsonObject(); lastPlan = null; lastInfoJson = null; lastInfoKind = "";
            owner = defaultOwner = bot = craftPending = craftBot = ""; deliveryUntil = 0; deliveryOrder = ""; returnVisit = null; quotaUsed = -1; quotaTotal = -1; liveStock = false;
            craftItem=craftOwner=craftProblem="";craftNotice=new HubCraftReply.Notice(craftReceiptSequence,"","","",HubCraftReply.Kind.OTHER,"");
            status = "请登录云仓"; detail = ""; replies.clear(); revision++;
            buildStore.close(); privateCraftId = "";
            api = null; scope = self = ""; autoLoginPending = signingIn = false; loginFailures = 0; sessionWarning = "";
        }
        // The connection can appear before the player. Initialize as soon as both are ready.
        if (current != null && mc.player != null && mc.level != null && api == null && scope.isEmpty()) {
            self = mc.player.getName().getString(); scope = app.serverScope() + "/" + self.toLowerCase(Locale.ROOT);
            if (mc.getCurrentServer() != null) buildStore.open(app.serverScope(), mc.player.getUUID());
            if (privateMode() && buildStore.paired()) {
                api = buildStore.client();
            } else if (privateMode() && !HubCloudApi.officialEndpoint(preferences().endpoint)) {
                status = "建造仓库需要官方云仓登录，请先选择个人或组织仓库"; revision++; return;
            } else if (privateMode() && !preferences().sessionCookie.isEmpty()) {
                api = HubCloudApi.sharedWarehouse(preferences().endpoint, preferences().sessionCookie);
            } else {
                api = new HubCloudApi(preferences().endpoint); api.session(preferences().sessionCookie);
            }
            autoLoginPending = mc.getCurrentServer() != null; nextLoginAttempt = 0;
            loadPreview();
        }
        if (api != null && !busy && !loggedIn && !challenge && autoLoginPending && System.currentTimeMillis() >= nextLoginAttempt) {
            autoLoginPending = false; beginLogin(); return;
        }
        if (loggedIn && areaVisits != null && !busy() && !areaInRange.getAsBoolean()) {
            stopArea();
            app.notifyUser("已离开选区外 20 格的等候范围，正在停止搬运");
            return;
        }
        if (cartCraft != null && !cartCraft.preview() && !cartCraft.done()) {
            if (!busy) cartCraft.tick(System.currentTimeMillis());
            return;
        }
        if (api == null || busy || (!watch && !challenge && !inventoryDirty && pendingDeposit.isEmpty() && areaVisits == null && craftPending.isEmpty() && System.currentTimeMillis() > deliveryUntil
                && (returnVisit == null || System.currentTimeMillis() > returnVisit.until())) || System.currentTimeMillis() < nextPoll) return;
        nextPoll = System.currentTimeMillis() + pollInterval();
        if (challenge) {
            if (System.currentTimeMillis() >= challengeDeadline) { challenge = signingIn = false; status = "登录确认已超时，请重新登录"; revision++; return; }
            call(client -> client.request("/api/login/challenge", null), result -> {
                String state = HubCloudApi.text(result, "status", "none");
                if (state.equals("approved")) { challenge = false; challengeReady(); }
                else if (!state.equals("pending")) { challenge = signingIn = false; status = "登录确认已结束，请重新登录"; }
            });
        } else if (loggedIn) poll();
    }
    public HubCloudSettings.Server preferences() { if (scope.isEmpty()) throw new IllegalStateException("请先进入服务器"); return settings.get(scope); }
    public boolean connected() { return !scope.isEmpty(); }
    public String delegateRecipient() { return connected() ? preferences().delegateRecipient : ""; }
    public void setDelegateRecipient(String value) throws IOException {
        if (!validPlayerIdInput(value)) throw new IllegalArgumentException("代取 ID 只能输入字母、数字或下划线");
        var profile = preferences();
        String previous = profile.delegateRecipient;
        if (previous.equals(value)) return;
        profile.delegateRecipient = value;
        try { settings.save(); } catch (IOException error) { profile.delegateRecipient = previous; throw error; }
    }
    public int tileSize() {
        if (scope.isEmpty()) return 48;
        int sz = preferences().tileSize;
        return (sz < 32 || sz > 64) ? 48 : sz;
    }
    public void setTileSize(int size) {
        if (scope.isEmpty()) return;
        int clamped = Math.max(32, Math.min(64, size));
        HubCloudSettings.Server p = preferences();
        int old = p.tileSize;
        if (old == clamped) return;
        p.tileSize = clamped;
        try { settings.save(); } catch (Exception error) { p.tileSize = old; }
        revision++;
    }
    public void configure(String endpoint, String botName) throws Exception {
        if (privateMode()) throw new IllegalStateException("请先选择个人或组织仓库，再修改云仓设置");
        requireFreeCart();
        cancelInventoryRequest();
        if (busy) throw new IllegalStateException("请等待当前云仓请求结束");
        var address = HubCloudApi.endpoint(endpoint);
        if (!botName.isBlank()) player(botName);
        String normalized = address.toString().replaceAll("/+$", "");
        HubCloudSettings.Server p = preferences();
        String oldEndpoint = p.endpoint, oldBot = p.bot, oldSession = p.sessionCookie;
        p.endpoint = normalized; p.bot = botName.strip();
        if (!oldEndpoint.equals(normalized)) p.sessionCookie = "";
        try { settings.save(); } catch (Exception error) { p.endpoint = oldEndpoint; p.bot = oldBot; p.sessionCookie = oldSession; throw error; }
        if (!oldEndpoint.equals(normalized)) {
            publicChoices = List.of(); requestedPublicOwner = "";
            generation++; busy = loggedIn = admin = challenge = false; cache.clear(); items = List.of(); cart.clear(); cartCraft = null;
            readUnavailable = liveStock = false; stockAt = 0; pickupBot = "";
            me = new JsonObject(); lastPlan = null; lastInfoJson = null; lastInfoKind = ""; quotaUsed = -1; quotaTotal = -1;
            owner = defaultOwner = craftPending = craftBot = "";resetCraftObservation();api = new HubCloudApi(normalized);
            autoLoginPending = true; signingIn = false; loginFailures = 0; nextLoginAttempt = 0;
            status = "地址已保存，准备自动登录";
        } else status = "云仓设置已保存";
        revision++;
    }
    public void watch(boolean value) { watch = value; }
    public int revision() { return revision; }
    public boolean busy() { return busy && !inventoryRequest; }
    public boolean loggedIn() { return loggedIn; }
    record RecordsSession(String player,String scope,String endpoint,String cookie){}
    RecordsSession recordsSession(){
        var mc=Minecraft.getInstance();
        if(!loggedIn||api==null||mc.player==null||mc.level==null||mc.getConnection()!=connection)return null;
        String cookie = privateMode() ? preferences().sessionCookie : api.session();
        if (cookie.isEmpty()) return null;
        if(!HubCloudApi.officialEndpoint(preferences().endpoint))return null;
        return new RecordsSession(self,app.serverScope()+"/"+mc.player.getUUID(),preferences().endpoint,cookie);
    }
    public boolean canBrowse() { return loggedIn || !items.isEmpty() || botPickup(); }
    public boolean challengePending() { return challenge; }
    public boolean liveStock() { return liveStock; }
    public boolean refreshingInventory(){return inventoryRequest;}
    public String stockStatus(){return (liveStock?"上次同步 ":"缓存 ")+(stockAt<=0?"时间未知":java.time.Instant.ofEpochMilli(stockAt).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")))+(inventoryRequest?" · 后台更新中":"");}
    public boolean admin() { return admin; }
    public String owner() { return owner; }
    public String defaultOwner() { return defaultOwner; }
    public String selfName() { return self; }
    public String effectiveBot() { return !privateMode() && !scope.isEmpty() && !preferences().bot.isEmpty() ? preferences().bot : bot; }
    public long quotaUsed() { return quotaUsed; }
    public long quotaTotal() { return quotaTotal; }
    public String status() { return settings.warning().isEmpty() ? status + sessionWarning : settings.warning(); }
    public String detail() { return detail; }
    public String craftPending() { return craftPending.isEmpty() && cartCraftActive() ? "清单合成中" : craftPending; }
    public long craftReceiptSequence() { return craftReceiptSequence; }
    public String lastCraftReceipt() { return lastCraftReceipt; }
    public String craftProblem(){return craftProblem;}
    public HubCraftReply.Notice lastCraftNotice(){return craftNotice;}
    /** Resume observing a durable building intent without submitting or retrying any command. */
    public void watchCraftReceipt(String item,String warehouse,long amount,String problem){
        watchCraftReceipt(item, warehouse, amount, problem, "");
    }
    public void watchCraftReceipt(String item,String warehouse,long amount,String problem,String requestId){
        if (cartCraftActive()) return;
        if(!loggedIn||!craftPending.isEmpty()&&(!craftItem.equals(item)||!craftOwner.equals(warehouse)))return;
        boolean changed=craftPending.isEmpty()||!problem.isEmpty()&&!craftProblem.equals(problem);
        if (privateMode()) {
            if (!owner.equals(warehouse) || requestId.isEmpty() || (!privateCraftId.isEmpty() && !requestId.equals(privateCraftId))) return;
            privateCraftId = requestId;
        }
        if(craftPending.isEmpty())craftName="";
        craftItem=item;craftOwner=warehouse;craftAmount=amount;craftPending=item+" ×"+amount;if(!problem.isEmpty())craftProblem=problem;
        if(ownActiveTask()){var active=me.getAsJsonObject("active");String assigned=HubCloudApi.text(active,"botName","");if(HubCloudApi.text(active,"type","").equals("craft")&&assigned.matches("[A-Za-z0-9_]{3,16}"))craftBot=assigned;}
        if(changed){watch=true;nextPoll=0;revision++;}
    }
    public boolean restockSent(String requestId) { return requestId.equals(sentRestockId); }
    public JsonObject lastPlanJson() { return lastPlan; }
    public JsonObject lastInfoJson() { return lastInfoJson; }
    public String lastInfoKind() { return lastInfoKind; }
    public String activeTaskMessage() {
        return me.has("active") && me.get("active").isJsonObject()
            ? HubCloudApi.text(me.getAsJsonObject("active"), "message", "机器人任务进行中") : "";
    }
    /** Stable business progress only; polling times and retry countdowns are not progress. */
    public String constructionTaskProgress() {
        if(!ownActiveTask())return "";
        var active=me.getAsJsonObject("active");var progress=new JsonObject();
        for(String key:List.of("type","phase","batchIndex","operationId","stepIndex","nextTrigger"))
            if(active.has(key)&&active.get(key).isJsonPrimitive())progress.add(key,active.get(key));
        if(active.has("progress")&&active.get("progress").isJsonObject()) {
            var detail=active.getAsJsonObject("progress");
            for(String key:List.of("stepIndex","nextTrigger"))if(detail.has(key)&&detail.get(key).isJsonPrimitive())progress.add(key,detail.get(key));
        }
        return progress.toString();
    }
    public List<Item> items() { return items; }
    public Item itemByKey(String key) {
        if(key.startsWith("item:")) {
            String id=key.substring(5);
            for(Item item:items)if(item.id().equals(id))return new Item(key,id,item.name(),item.detail(),item.loose(),item.boxed(),item.source());
            return new Item(key,id,id,"",0,0,null);
        }

        for (Item item : items) if (item.key().equals(key)) return item;
        return null;
    }
    public Map<String, Long> cart() { return Collections.unmodifiableMap(cart); }
    public List<String> replies() { return List.copyOf(replies); }
    public JsonArray owners() { return HubCloudApi.array(me, "owners"); }
    private static List<OwnerOption> publicOptions(JsonObject profile,String defaultUuid) {
        List<OwnerOption> list = new ArrayList<>();
        for (JsonElement row : HubCloudApi.array(profile,"owners")) {
            if (!row.isJsonObject()) continue;
            JsonObject obj = row.getAsJsonObject();
            String uuid = HubCloudApi.text(obj, "ownerUuid", "");
            if (!uuid.isBlank()) list.add(new OwnerOption(uuid, HubCloudApi.text(obj, "label", uuid), uuid.equals(defaultUuid),false));
        }
        return List.copyOf(list);
    }
    public List<OwnerOption> ownerOptions() {
        // The platform warehouse has its own service. Never expose its internal owner
        // as a second choice or send a placeholder UUID to either endpoint.
        var list = new ArrayList<OwnerOption>();
        if (canSwitchWarehouse()) list.add(BUILD_STORE);
        if (!privateMode()) list.addAll(publicOptions(me,defaultOwner));
        else if (!publicChoices.isEmpty()) list.addAll(publicChoices);
        else list.add(new OwnerOption("", "个人与组织仓库", false, false));
        return List.copyOf(list);
    }
    public void chooseWarehouse(OwnerOption option) throws Exception {
        if (!ownerOptions().contains(option)) throw new IllegalStateException("仓库列表已更新，请重新选择");
        if (option.platform()!=privateMode()) switchWarehouse(option.uuid());
        else if (!option.platform()) selectOwner(option.uuid());
    }
    public String ownerLabel() {
        if (privateMode()) return BUILD_STORE.label();
        for (JsonElement row : owners()) if (owner.equals(HubCloudApi.text(row.getAsJsonObject(), "ownerUuid", ""))) return HubCloudApi.text(row.getAsJsonObject(), "label", owner);
        return "选择仓库";
    }
    public void login() {
        if (api == null || Minecraft.getInstance().getConnection() != connection) throw new IllegalStateException("请先连接服务器");
        if (busy()) throw new IllegalStateException("正在等待云仓响应");
        autoLoginPending = false; loginFailures = 0; beginLogin();
    }
    public void retryBuildingLogin(){
        if(api!=null&&!loggedIn&&!busy&&!challenge&&!signingIn&&System.currentTimeMillis()>=nextLoginAttempt)login();
    }
    private void beginLogin() {
        signingIn = true;
        if (privateMode()) {
            if (!buildStore.paired() && (!api.shared() || api.session().isEmpty())) {
                if (!HubCloudApi.officialEndpoint(preferences().endpoint)) throw new IllegalStateException("请先登录官方云仓");
                api = new HubCloudApi(preferences().endpoint);
                createChallenge();
                return;
            }
            status = "连接建造仓库…";
            loginRequest("/api/me", null, result -> { acceptMe(result); nextPoll = System.currentTimeMillis() + pollInterval(); inventory(); });
            return;
        }
        status = api.session().isEmpty() ? "正在自动登录云仓…" : "正在恢复云仓登录…";
        if (api.session().isEmpty()) { createChallenge(); return; }
        loginRequest("/api/me", null, result -> {
            if (result.has("loggedIn") && result.get("loggedIn").getAsBoolean() &&
                    self.equalsIgnoreCase(HubCloudApi.text(result.getAsJsonObject("user"), "username", ""))) {
                acceptMe(result); nextPoll = System.currentTimeMillis() + pollInterval(); inventory();
            } else { forgetSession(); createChallenge(); }
        });
    }
    // Only the initial login may change endpoints. Never replay a transaction or forward a session.
    private void loginRequest(String route, JsonObject body, Consumer<JsonObject> success) {
        call(client -> {
            try { return Optional.of(client.request(route, body)); }
            catch (HubCloudApi.Unreachable failure) {
                if (!client.usesOfficialDomain()) throw failure;
                var probe = new HubCloudApi(HubCloudApi.DEFAULT_ENDPOINT, java.time.Duration.ofSeconds(5));
                JsonObject state;
                try { state = probe.request("/api/me", null); }
                catch (IOException unavailable) {
                    // A rejection from the anonymous probe cannot expire the domain's saved session.
                    failure.addSuppressed(unavailable);
                    throw failure;
                }
                if (!new JsonPrimitive(false).equals(state.get("loggedIn"))) throw failure;
                return Optional.<JsonObject>empty();
            }
        }, response -> {
            if (response.isPresent()) { success.accept(response.get()); return; }
            try {
                configure(HubCloudApi.DEFAULT_ENDPOINT, preferences().bot);
                status = "官方域名连接失败，已切换云仓直连，正在重新验证游戏身份";
            } catch (Exception error) {
                signingIn = false;
                status = "云仓直连设置保存失败：" + FlightClient.message(error);
            }
        });
    }
    private void challengeReady() {
        if (privateMode() && !buildStore.paired()) {
            api = HubCloudApi.sharedWarehouse(preferences().endpoint, api.session());
            beginLogin();
        } else refresh();
    }
    private void createChallenge() {
        loginRequest("/api/login/challenge", new JsonObject(), result -> {
            if (result.has("loggedIn") && result.get("loggedIn").getAsBoolean()) { challengeReady(); return; }
            String command = HubCloudApi.text(result, "command", "");
            if (!command.matches("/msg [A-Za-z0-9_]{3,16} 登录 [0-9]{6}")) throw new IllegalArgumentException("服务器返回的登录指令格式错误");
            challenge = true; challengeDeadline = HubCloudApi.number(result, "expiresAt", System.currentTimeMillis() + 120000);
            nextPoll = System.currentTimeMillis() + 250;
            Minecraft.getInstance().getConnection().sendCommand(command.substring(1));
            status = "登录确认已发送，等待云仓验证游戏身份";
        });
    }
    public void logout() {
        requireFreeCart();
        if (areaRunning()) throw new IllegalStateException("请先停止选区存货，再退出登录");
        call(client -> {
            try { return client.request("/api/logout", new JsonObject()); }
            catch (HubCloudApi.Rejected error) { if (!error.unauthorized) throw error; return new JsonObject(); }
        }, result -> {
            forgetSession(); autoLoginPending = signingIn = false;
            publicChoices = List.of(); requestedPublicOwner = "";
            pendingDeposit = "";
            clearAreaVisits();
            readUnavailable = liveStock = false; stockAt = 0; pickupBot = "";
            generation++; api = privateMode() && buildStore.paired() ? buildStore.client() : new HubCloudApi(preferences().endpoint); loggedIn = admin = challenge = false;
            items = List.of(); cache.clear(); cart.clear(); cartCraft = null; me = new JsonObject(); lastPlan = null; lastInfoJson = null; lastInfoKind = "";
            quotaUsed = -1; quotaTotal = -1; owner = defaultOwner = craftPending = craftBot = "";
            resetCraftObservation();
            status = "已退出云仓登录";
        });
    }
    private void acceptMe(JsonObject result) {
        if (privateMode() && !buildStore.paired() && !api.shared())
            throw new IllegalStateException("等待云仓身份验证后连接共享仓");
        boolean firstLogin = !loggedIn;
        loggedIn = result.has("loggedIn") && result.get("loggedIn").getAsBoolean();
        if (!loggedIn) {
            readUnavailable = false;
            admin = false; items = List.of(); cart.clear(); liveStock = false; challenge = signingIn = false;
            forgetSession(); autoLoginPending = true; nextLoginAttempt = System.currentTimeMillis() + 1000;
            throw new IllegalStateException("云仓会话已失效，正在重新登录");
        }
        JsonObject user = result.getAsJsonObject("user");
        if (!self.equalsIgnoreCase(HubCloudApi.text(user, "username", ""))) {
            readUnavailable = false;
            loggedIn = false; admin = false; signingIn = challenge = false; forgetSession();
            throw new IllegalStateException("云仓账户与当前游戏角色不一致，请重新登录");
        }
        signingIn = challenge = autoLoginPending = false; loginFailures = 0;
        saveSession(api.session());
        status = privateMode() ? "建造仓库 · " + (HubCloudApi.flag(result,"ready") ? "已启用" : HubCloudApi.text(result,"reason","待命")) : "云仓已登录";
        me = result; waitingForPickupTask = false; admin = !privateMode() && HubCloudApi.flag(user, "isAdmin");
        if (privateMode()) { acceptPrivateCraft(result); updateDelivery(result); observeDeposit(result); }
        if (!craftPending.isEmpty() && ownActiveTask()) {
            JsonObject active = me.getAsJsonObject("active");
            String assigned = HubCloudApi.text(active, "botName", "");
            if (HubCloudApi.text(active, "type", "").equals("craft") && assigned.matches("[A-Za-z0-9_]{3,16}")) craftBot = assigned;
        }
        bot = HubCloudApi.text(result, "botName", ""); defaultOwner = HubCloudApi.text(result, "defaultOwnerUuid", "");
        if (!privateMode() && !requestedPublicOwner.isEmpty()) {
            String requested = requestedPublicOwner;
            requestedPublicOwner = "";
            // A cached name only drives the picker. Confirm access on the public endpoint first.
            if (publicOptions(result,defaultOwner).stream().anyMatch(o -> o.uuid().equals(requested))) {
                if (!owner.equals(requested)) {
                    owner = requested; items = List.of(); liveStock = false; stockAt = 0; quotaUsed = quotaTotal = -1;
                }
            } else status = "所选仓库已不可用，请重新选择";
        }
        boolean accessible = false;
        for (JsonElement row : owners()) if (owner.equals(HubCloudApi.text(row.getAsJsonObject(), "ownerUuid", ""))) accessible = true;
        if (!accessible) {
            items = List.of(); liveStock = false; stockAt = 0; quotaUsed = quotaTotal = -1;
            owner = defaultOwner; cart.clear();
            if (owner.isEmpty() && !owners().isEmpty()) owner = HubCloudApi.text(owners().get(0).getAsJsonObject(), "ownerUuid", "");
            if (cache.containsKey(owner)) applyStock(cache.get(owner), false);
        }
        if (firstLogin) {
            Path profile = profilePath(); String data = result.toString(); int token = generation;
            worker.execute(() -> { try { HubCloudSettings.write(profile, data); } catch (IOException error) {
                Minecraft.getInstance().execute(() -> { if (token == generation) { sessionWarning = " · 登录信息缓存保存失败"; revision++; } });
            } });
        }
        if (result.has("active") && result.get("active").isJsonObject()) status = HubCloudApi.text(result.getAsJsonObject("active"), "message", "机器人任务进行中");
    }
    public void refresh() {
        nextPoll = System.currentTimeMillis() + pollInterval();
        call(client -> client.request("/api/me", null), result -> { acceptMe(result); inventory(); });
        inventoryRequest = loggedIn;
    }
    private boolean ownActiveTask() {
        if (!me.has("active") || !me.get("active").isJsonObject()) return false;
        JsonObject active = me.getAsJsonObject("active");
        return self.equalsIgnoreCase(HubCloudApi.text(active, "username", "")) ||
            self.equalsIgnoreCase(HubCloudApi.text(active, "targetUsername", ""));
    }
    private long pollInterval() {
        if (challenge) return 1000;
        if (privateMode() && (ownActiveTask() || areaVisits != null || !pendingDeposit.isEmpty() || !craftPending.isEmpty() || System.currentTimeMillis() < deliveryUntil)) return 1500;
        return ownActiveTask() || !craftPending.isEmpty() || System.currentTimeMillis() < deliveryUntil ? TASK_POLL_MS : IDLE_POLL_MS;
    }
    private void poll() {
        call(client -> client.request("/api/me", null), result -> {
            boolean hadTask = ownActiveTask();
            acceptMe(result);
            nextPoll = System.currentTimeMillis() + pollInterval();
            if(buildOwnedRequests) {
                inventoryDirty=false;
                return;
            }
            boolean craftingRefresh = !craftPending.isEmpty() && System.currentTimeMillis() - lastInventoryRequest >= INVENTORY_POLL_MS;
            if ((hadTask && !ownActiveTask()) || inventoryDirty || craftingRefresh || readUnavailable) inventory();
        });
        inventoryRequest = true;
    }
    public void selectOwner(String ownerUuid) {
        requireFreeCart();
        if (busy() || ownerUuid == null || ownerUuid.isBlank() || ownerUuid.equals(owner)) return;
        cancelInventoryRequest();
        owner = ownerUuid; cart.clear(); cartCraft = null; detail = ""; lastPlan = null; liveStock = false;
        quotaUsed = -1; quotaTotal = -1;
        if(cache.containsKey(owner)){applyStock(cache.get(owner),false);status="已复用仓库缓存；刷新可更新库存";revision++;}
        else{items=List.of();stockAt=0;revision++;loadCachedStock(owner,snapshotPath(owner),true);}
    }
    public void nextOwner() {
        if (busy() || owners().isEmpty()) return;
        int index = 0;
        for (int i = 0; i < owners().size(); i++) if (owner.equals(HubCloudApi.text(owners().get(i).getAsJsonObject(), "ownerUuid", ""))) index = (i + 1) % owners().size();
        selectOwner(HubCloudApi.text(owners().get(index).getAsJsonObject(), "ownerUuid", ""));
    }
    public void makeDefault() {
        requireFreeCart();
        requireLogin(); JsonObject body = new JsonObject(); body.addProperty("ownerUuid", owner);
        call(client -> client.request("/api/default-owner", body), result -> { defaultOwner = HubCloudApi.text(result, "defaultOwnerUuid", ""); status = "已设置游戏命令使用的默认仓库"; });
    }
    private void inventory() {
        if (owner.isEmpty()) { status = "当前账户没有可访问的仓库"; return; }
        lastInventoryRequest = System.currentTimeMillis(); inventoryDirty = false;
        String selected = owner; Path snapshot = snapshotPath(selected);
        Stock previous = cache.get(selected);
        if (previous == null) loadCachedStock(selected, snapshot);
        call(client -> {
            String since = previous == null ? "" : HubCloudApi.text(previous.json(), "revision", "");
            JsonObject response = client.request("/api/inventory?owner=" + HubCloudApi.query(selected)
                    + "&view=summary" + (since.isEmpty() ? "" : "&since=" + HubCloudApi.query(since)), null);
            Stock stock = readStock(selected, response, previous);
            stock.json().addProperty("tslHubSnapshotAt", System.currentTimeMillis());
            return stock;
        }, stock -> {
            if (!owner.equals(selected)) return;
            applyStock(stock, true);
            cache.put(selected, stock);
            readUnavailable = false;
            status = "库存已刷新 · " + items.size() + " 种物品";
            // Persist only after the client has accepted this generation and warehouse.
            worker.execute(() -> {
                try { HubCloudSettings.write(snapshot, stock.json().toString()); }
                catch (IOException error) {
                    Minecraft.getInstance().execute(() -> {
                        if (owner.equals(selected) && cache.get(selected) == stock) {
                            status = "库存已刷新，缓存保存失败"; revision++;
                        }
                    });
                }
            });
        });
        inventoryRequest = true;
    }
    private void applyStock(Stock stock, boolean live) {
        items = stock.items().stream().map(this::withDetails).toList(); liveStock = live;
        JsonObject result = stock.json();
        stockAt=HubCloudApi.number(result,"tslHubSnapshotAt",0);
        if (result.has("quota") && result.get("quota").isJsonObject()) {
            quotaUsed = HubCloudApi.number(result.getAsJsonObject("quota"), "usedSlots", -1);
            quotaTotal = HubCloudApi.number(result.getAsJsonObject("quota"), "quotaSlots", -1);
            detail = "仓库容量 " + quotaUsed + "/" + quotaTotal + " 格";
        } else { quotaUsed = -1; quotaTotal = -1; }
    }
    private String detailKey(Item item){return scope+"|"+preferences().endpoint+"|"+owner+"|"+item.key()+"|"+HubCloudApi.text(item.source(),"detailsVersion","");}
    private Item withDetails(Item item){
        if (!HubCloudApi.flag(item.source(), "detailsPending")) return item;
        JsonObject full=itemDetails.get(detailKey(item));
        if(full==null||item.source()==null)return item;
        var source=item.source().deepCopy();
        for(String field:List.of("metaJson","nbtJson","shulkerContents","detailsVersion"))if(full.has(field))source.add(field,full.get(field));
        source.addProperty("detailsPending",false);
        source.remove("detailsError");
        return new Item(item.key(),item.id(),item.name(),item.detail(),item.loose(),item.boxed(),source);
    }
    /** Hover/details are independent of the player's cart and foreground requests. */
    public void ensureDetails(Item item){
        if (!loggedIn || api == null || item == null || !HubCloudApi.flag(item.source(), "detailsPending")) return;
        String key=detailKey(item);long now=System.currentTimeMillis();
        if(!loadingDetails.isEmpty()||detailRetry.getOrDefault(key,0L)>now)return;
        if(itemDetails.containsKey(key))return;
        int token=generation;String requestKey=token+"|"+key;loadingDetails.add(requestKey);String selected=owner;HubCloudApi client=api;
        String version=HubCloudApi.text(item.source(),"detailsVersion","");Path file=snapshotPath("detail:"+selected+":"+item.key()+":"+version);
        detailTask=detailWorker.submit(()->{
            JsonObject full=readSnapshot(file);String failure=null;
            try{
                if(full==null){
                    var body=new JsonObject();body.addProperty("ownerUuid",selected);var keys=new JsonArray();keys.add(item.key());body.add("itemKeys",keys);
                    JsonObject response=client.request("/api/inventory/details",body);
                    for(var value:HubCloudApi.array(response,"items"))if(value.isJsonObject()&&item.key().equals(HubCloudApi.text(value.getAsJsonObject(),"itemKey","")))full=value.getAsJsonObject();
                    if(full!=null&&version.equals(HubCloudApi.text(full,"detailsVersion","")))try{HubCloudSettings.write(file,full.toString());}catch(IOException ignored){}
                }
                if(full==null||!item.key().equals(HubCloudApi.text(full,"itemKey",""))||!version.equals(HubCloudApi.text(full,"detailsVersion","")))throw new IOException("物品详情已变化，请刷新库存");
            }catch(Exception e){failure=FlightClient.message(e);}
            JsonObject reply=full;String error=failure;
            Minecraft.getInstance().execute(()->{
                loadingDetails.remove(requestKey);
                if(token!=generation||!selected.equals(owner)||Minecraft.getInstance().getConnection()!=connection)return;
                if(error!=null){
                    if(detailRetry.size()>4096)detailRetry.clear();detailRetry.put(key,System.currentTimeMillis()+60000);
                    items=items.stream().map(current->{if(!current.key().equals(item.key()))return current;var source=current.source().deepCopy();source.addProperty("detailsError","详情加载失败，稍后重试 · "+error);return new Item(current.key(),current.id(),current.name(),current.detail(),current.loose(),current.boxed(),source);}).toList();revision++;return;
                }
                if(itemDetails.size()>=4096)itemDetails.remove(itemDetails.keySet().iterator().next());itemDetails.put(key,reply);
                items=items.stream().map(this::withDetails).toList();revision++;
            });
        });
    }
    private static JsonObject readSnapshot(Path path) {
        try {
            if (!Files.isRegularFile(path) || Files.size(path) > 12_000_000) return null;
            return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        } catch (IOException | RuntimeException error) { return null; }
    }
    private void loadCachedStock(String selected, Path snapshot) {loadCachedStock(selected,snapshot,false);}
    private void loadCachedStock(String selected, Path snapshot,boolean fetchMissing) {
        int token = generation;
        worker.execute(() -> {
            JsonObject stored = readSnapshot(snapshot);
            if(stored==null){if(fetchMissing)fetchMissingStock(selected,token);return;}
            if(!stored.has("tslHubSnapshotAt"))try{stored.addProperty("tslHubSnapshotAt",Files.getLastModifiedTime(snapshot).toMillis());}catch(IOException ignored){}
            Stock stock;
            try { stock = readStock(selected, stored, null); } catch (IOException error) { if(fetchMissing)fetchMissingStock(selected,token);return; }
            Minecraft.getInstance().execute(() -> {
                if (token != generation || Minecraft.getInstance().getConnection() != connection || !owner.equals(selected) || cache.containsKey(selected)) return;
                cache.put(selected, stock); applyStock(stock, false); revision++;
                status = fetchMissing?"已复用历史库存；刷新可更新库存":"已显示历史库存，正在后台刷新…";
            });
        });
    }
    private void fetchMissingStock(String selected,int token){Minecraft.getInstance().execute(()->{if(token==generation&&Minecraft.getInstance().getConnection()==connection&&owner.equals(selected)&&loggedIn&&!busy)inventory();});}
    private void loadPreview() {
        Path profile = profilePath(); String expectedSelf = self;
        String cacheScope = scope, endpoint = stockEndpoint();
        int token = generation;
        if (privateMode()) {
            Path publicProfile = snapshotPath(cacheScope,preferences().endpoint,"profile");
            worker.execute(() -> {
                JsonObject saved = readSnapshot(publicProfile);
                if (saved == null || !saved.has("user") || !saved.get("user").isJsonObject() ||
                        !expectedSelf.equalsIgnoreCase(HubCloudApi.text(saved.getAsJsonObject("user"),"username",""))) return;
                var choices = publicOptions(saved,HubCloudApi.text(saved,"defaultOwnerUuid",""));
                Minecraft.getInstance().execute(() -> {
                    if (token==generation && privateMode() && publicChoices.isEmpty()) publicChoices=choices;
                });
            });
        }
        worker.execute(() -> {
            JsonObject saved = readSnapshot(profile);
            if (saved == null || !saved.has("user") || !saved.get("user").isJsonObject() ||
                    !expectedSelf.equalsIgnoreCase(HubCloudApi.text(saved.getAsJsonObject("user"), "username", ""))) return;
            JsonArray validOwners = new JsonArray();
            for (JsonElement row : HubCloudApi.array(saved, "owners")) {
                if (row.isJsonObject() && !HubCloudApi.text(row.getAsJsonObject(), "ownerUuid", "").isBlank()) validOwners.add(row);
            }
            if (validOwners.isEmpty()) return;
            saved.add("owners", validOwners);
            String selected = HubCloudApi.text(saved, "defaultOwnerUuid", "");
            if (selected.isEmpty()) selected = HubCloudApi.text(validOwners.get(0).getAsJsonObject(), "ownerUuid", "");
            boolean allowed = false;
            for (JsonElement row : validOwners)
                if (selected.equals(HubCloudApi.text(row.getAsJsonObject(), "ownerUuid", ""))) allowed = true;
            if (!allowed) return;
            JsonObject data = readSnapshot(snapshotPath(cacheScope, endpoint, selected));
            Stock stored = null;
            if (data != null) {
                try { stored = readStock(selected, data, null); }
                catch (IOException invalid) { /* The account can still identify its warehouse without quantities. */ }
            }
            Stock stock = stored;
            String selectedOwner = selected;
            Minecraft.getInstance().execute(() -> {
                if (token != generation || Minecraft.getInstance().getConnection() != connection || loggedIn || !owner.isEmpty()) return;
                // This is a local history preview, never proof of authentication or permission.
                me = saved; owner = selectedOwner; defaultOwner = HubCloudApi.text(saved, "defaultOwnerUuid", "");
                if (stock != null) {
                    cache.put(owner, stock); applyStock(stock, false);
                    status = "已显示历史库存，正在验证云仓登录…";
                }
                revision++;
            });
        });
    }
    private Path profilePath() { return snapshotPath("profile"); }
    private Path snapshotPath(String owner) { return snapshotPath(scope, stockEndpoint(), owner); }
    private Path snapshotPath(String serverScope, String endpoint, String selected) {
        try {
            byte[] key = (serverScope + "\n" + endpoint + "\n" + selected).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String name = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(key));
            return cacheDirectory.resolve(name + ".json");
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static Stock readStock(String selected, JsonObject response, Stock previous) throws IOException {
        try {
            if (response.has("ok") && !HubCloudApi.flag(response, "ok")) throw new IOException("库存响应未成功");
            boolean delta = HubCloudApi.flag(response, "delta"), unchanged = HubCloudApi.flag(response, "unchanged");
            if ((response.has("delta") && !delta) || (response.has("unchanged") && !unchanged)
                    || (!delta && (response.has("removed") || response.has("baseRevision"))))
                throw new IOException("库存增量标记异常");
            if ((response.has("ownerUuid") || delta || unchanged || HubCloudApi.number(response,"format",1) == 2)
                    && !selected.equals(HubCloudApi.text(response, "ownerUuid", "")))
                throw new IOException("库存响应与所选仓库不一致");
            if (unchanged) {
                String revision = HubCloudApi.text(response, "revision", "");
                if (delta || response.has("items") || previous == null || revision.isBlank()
                        || !revision.equals(HubCloudApi.text(previous.json(), "revision", "")))
                    throw new IOException("库存版本与本地快照不一致");
                return new Stock(previous.json().deepCopy(), previous.items());
            }
            if (delta) response = mergeStockDelta(previous == null ? null : previous.json(), response);
            List<Item> rows = flatten(response);
            if (response.has("stats")) {
                JsonObject stats = response.getAsJsonObject("stats");
                if (stats.has("totalAmount") && stats.has("reservedAmount")) {
                    long available = count(stats, "totalAmount") - count(stats, "reservedAmount");
                    // The website counts boxes once in balances, not again for each contained item.
                    if (available != rows.stream().mapToLong(Item::loose).reduce(0, Math::addExact))
                        throw new IOException("库存总数与物品明细不一致");
                }
            }
            return new Stock(response, rows);
        } catch (RuntimeException invalid) {
            throw new IOException("库存明细不完整或数量无效", invalid);
        }
    }
    private static long count(JsonObject row, String field) {
        long amount = HubCloudApi.number(row, field, -1);
        if (amount < 0 || !row.getAsJsonPrimitive(field).isNumber()) throw new IllegalArgumentException("库存数量无效");
        return amount;
    }
    static List<Item> flatten(JsonObject response) {
        Map<String, Item> result = new LinkedHashMap<>();
        long format = response.has("format") ? count(response, "format") : 1;
        if (format != 1 && format != 2) throw new IllegalArgumentException("未知库存格式");
        Set<String> keys = new HashSet<>();
        for (JsonElement value : HubCloudApi.requiredArray(response, "items")) {
            JsonObject row = value.getAsJsonObject();
            if (!keys.add(HubCloudApi.text(row,"itemKey",""))) throw new IllegalArgumentException("重复库存条目");
            if (format == 2) {
                addItem(result, row, count(row, "loose"), count(row, "boxed")); continue;
            }
            long available = count(row, row.has("available") ? "available" : "amount");
            addItem(result, row, available, 0);
            if (!row.has("shulkerContents")) continue;
            for (JsonElement contained : HubCloudApi.requiredArray(row, "shulkerContents")) {
                JsonObject child = contained.getAsJsonObject();
                addItem(result, child, 0, Math.multiplyExact(available, count(child, "amount")));
            }
        }
        return List.copyOf(result.values());
    }
    static JsonObject mergeStockDelta(JsonObject previous,JsonObject delta)throws IOException {
        if(previous==null || HubCloudApi.text(delta,"revision","").isBlank() || HubCloudApi.text(delta,"baseRevision","").isBlank()
                || !HubCloudApi.text(previous,"revision","").equals(HubCloudApi.text(delta,"baseRevision","")))throw new IOException("库存增量与本地版本不一致，请刷新库存");
        if(!HubCloudApi.text(previous,"ownerUuid","").equals(HubCloudApi.text(delta,"ownerUuid","")))throw new IOException("库存增量仓库不一致");
        var rows=new LinkedHashMap<String,JsonElement>();for(var value:HubCloudApi.array(previous,"items")){var row=value.getAsJsonObject();rows.put(HubCloudApi.text(row,"itemKey",""),row);}
        var changed = new HashSet<String>();
        for (var value : HubCloudApi.requiredArray(delta, "removed")) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || rows.remove(value.getAsString()) == null)
                throw new IOException("库存增量删除项无效");
            changed.add(value.getAsString());
        }
        for (var value : HubCloudApi.requiredArray(delta, "items")) {
            var row = value.getAsJsonObject(); String key = HubCloudApi.text(row,"itemKey","");
            if (!changed.add(key)) throw new IOException("库存增量条目冲突");
            rows.put(key, row);
        }
        var result=new JsonObject();for(var entry:previous.entrySet())result.add(entry.getKey(),entry.getValue());
        for(var entry:delta.entrySet())if(!Set.of("items","removed","delta","baseRevision").contains(entry.getKey()))result.add(entry.getKey(),entry.getValue());
        var items=new JsonArray();rows.values().forEach(items::add);result.add("items",items);return result;
    }
    private static void addItem(Map<String, Item> result, JsonObject row, long loose, long boxed) {
        String key = HubCloudApi.text(row, "itemKey", ""), id = HubCloudApi.text(row, "itemId", "");
        if (key.isBlank() || id.isBlank() || !row.getAsJsonPrimitive("itemKey").isString()
                || !row.getAsJsonPrimitive("itemId").isString()) throw new IllegalArgumentException("库存条目缺少物品标识");
        if (loose == 0 && boxed == 0) return;
        Item old = result.get(key);
        String name = HubCloudApi.text(row, "displayName", id);
        String detail = HubCloudApi.text(row, "baseDisplayName", "") + " " + HubCloudApi.text(row, "shortCode", "") + " " + HubCloudApi.array(row, "personalAliases") + " " + HubCloudApi.array(row, "globalAliases");
        var item = new Item(key, id, name, detail, Math.addExact(loose, old == null ? 0 : old.loose()),
            Math.addExact(boxed, old == null ? 0 : old.boxed()), row);
        if (item.amount() > 0) result.put(key, item);
    }
    public boolean favorite(Item item) { return !scope.isEmpty() && (preferences().favorites.contains(item.key()) || preferences().favorites.contains(item.id())); }
    public void favoriteToggle(Item item) throws Exception {
        String favKey = item.virtual() ? item.id() : item.key();
        if (!favorite(item) && preferences().favorites.size() >= 4096) throw new IllegalStateException("收藏最多 4096 项");
        boolean removed = preferences().favorites.remove(item.key()) | preferences().favorites.remove(item.id());
        if (!removed) preferences().favorites.add(favKey);
        try { settings.save(); } catch (Exception error) {
            if (removed) preferences().favorites.add(favKey); else preferences().favorites.remove(favKey); throw error;
        }
        revision++;
    }
    public void cart(Item item, long count) {
        String key = item.virtual() ? "item:" + item.id() : item.key();
        if (item.virtual() && !botPickup() && !cart.containsKey(key)) throw new IllegalArgumentException("该物品当前仓库库存为 0，可加入清单待合成");
        setCartAmount(key, count);
    }
    public void addCraftTarget(String id, long count) {
        requireLogin();
        if (!id.matches("minecraft:[a-z0-9_./-]+") || id.length() > 128) throw new IllegalArgumentException("云仓不支持此物品 ID");
        setCartAmount("item:" + id, count);
    }
    public void setCartAmount(String key, long count) {
        requirePickupAccess();
        if (count < 0 || count > 1_000_000_000L) throw new IllegalArgumentException("数量应在 0～10 亿件之间");
        if (!cart.containsKey(key) && cart.size() >= 128) throw new IllegalStateException("每单最多 128 种物品");
        if (count == 0) cart.remove(key); else cart.put(key, count);
        cartCraft = null; lastPlan = null;
        revision++;
    }
    public void clearCart() { requireFreeCart(); cart.clear(); cartCraft = null; lastPlan = null; revision++; }
    public void removeCart(String key) { requireFreeCart(); cart.remove(key); cartCraft = null; lastPlan = null; revision++; }
    private JsonObject order(String target) {
        requireLogin();
        if (cart.isEmpty()) throw new IllegalStateException("请先添加物品");
        if (privateMode() && !target.isBlank() && !self.equalsIgnoreCase(target)) throw new IllegalArgumentException("建造仓库仅支持本人领取");
        if (!target.isBlank()) player(target);
        JsonObject body = new JsonObject(); body.addProperty("ownerUuid", owner); body.addProperty("targetUsername", target.strip());
        JsonArray rows = new JsonArray();
        for (var entry : cart.entrySet()) { JsonObject row = new JsonObject(); if(entry.getKey().startsWith("item:")) row.addProperty("item",entry.getKey().substring(5)); else row.addProperty("itemKey", entry.getKey()); row.addProperty("amount", entry.getValue()); rows.add(row); }
        body.add("items", rows); return body;
    }
    // A cached profile can address a private in-game request. Only the bot authorizes it.
    public boolean botPickup() {
        if (privateMode()) return false;
        if (!readUnavailable || owner.isEmpty() || !connected()
                || (!loggedIn && preferences().sessionCookie.isEmpty())) return false;
        var mc = Minecraft.getInstance();
        return mc.getConnection() == connection && mc.player != null && mc.level != null && mc.getCurrentServer() != null
                && self.equalsIgnoreCase(mc.player.getName().getString()) && HubCloudApi.flag(me,"loggedIn")
                && self.equalsIgnoreCase(HubCloudApi.text(me.getAsJsonObject("user"),"username",""));
    }
    public boolean canPickUp() {
        return !cartCraftActive() && ((loggedIn && !busy()) || (botPickup() && (!busy() || signingIn)));
    }
    private void requirePickupAccess() {
        requireFreeCart();
        if (!botPickup()) { requireLogin(); return; }
        if (!canPickUp()) throw new IllegalStateException("请等待当前云仓操作结束");
        if (app.flying() || app.repairing()) throw new IllegalStateException("请先结束飞行或装备修复，再提交云仓操作");
    }
    private String pickupRecipient() {
        if (!preferences().bot.isEmpty()) return preferences().bot;
        String fallback = HubCloudApi.text(me, "botName", "");
        for (var row : HubCloudApi.array(me, "bots")) {
            if (!row.isJsonObject()) continue;
            String name = HubCloudApi.text(row.getAsJsonObject(), "name", "");
            if (!validPlayerId(name)) continue;
            if (Minecraft.getInstance().getConnection().getPlayerInfo(name) != null) return name;
            if (HubCloudApi.flag(row.getAsJsonObject(), "online")) fallback = name;
        }
        return fallback;
    }
    private String pickupCommand(String target) {
        if (cart.isEmpty()) throw new IllegalStateException("请先添加物品");
        if (!target.isBlank()) player(target);
        String warehouse = "";
        for (var value : owners()) {
            var row = value.getAsJsonObject();
            if (!owner.equals(HubCloudApi.text(row,"ownerUuid",""))) continue;
            String type = HubCloudApi.text(row, "type", "");
            if (type.equals("personal") && owner.equals(HubCloudApi.text(me.getAsJsonObject("user"),"uuid","")))
                warehouse = "个人";
            if (type.equals("custom") && owner.matches("vault:[\\p{L}0-9_-]{1,15}") && !owner.equals("vault:个人"))
                warehouse = owner.substring(6);
        }
        if (warehouse.isEmpty()) throw new IllegalStateException("无法确定私聊取货的仓库，请刷新后再试");
        var parts = new StringJoiner("-", "!" + warehouse + " 取 ", target.isBlank() ? "" : "-@" + target);
        for (var entry : cart.entrySet()) {
            String key = entry.getKey(), token;
            if (key.matches("item:minecraft:[a-z0-9_]+")) token = key.substring(5);
            else {
                var fingerprint = PICKUP_KEY.matcher(key);
                if (!fingerprint.matches())
                    throw new IllegalStateException("无法确认物品短码，清单已保留，请刷新后再试");
                token = fingerprint.group(1);
            }
            parts.add("*" + token + "*" + entry.getValue() + "*");
        }
        String command = parts.toString();
        if (command.length() > 180) throw new IllegalStateException("私聊取货清单过长，请分批取货，尚未发送");
        return command;
    }
    public void withdraw(String target, boolean thenDeposit) {
        requireFreeCart();
        // Choose exactly one transport before sending. Never replay an ambiguous HTTP order.
        if (!thenDeposit && botPickup()) {
            requirePickupAccess();
            String command = pickupCommand(target);
            String recipient = pickupRecipient();
            sendBotCommand(recipient, command);
            pickupBot = recipient;
            cart.clear(); cartCraft = null; lastPlan = null; watch = inventoryDirty = true;
            status += " · 如未自动接应，请核对机器人 ID 后手动接受传送";
            if (target.isBlank() || self.equalsIgnoreCase(target)) {
                // A task from before the outage is not an assignment for this order.
                waitingForPickupTask = true;
                deliveryUntil = System.currentTimeMillis() + 120000;
            }
            return;
        }
        JsonObject body = order(target);
        if (thenDeposit && !target.isBlank() && !self.equalsIgnoreCase(target)) throw new IllegalArgumentException("取后存货仅支持本人领取");
        if (privateMode()) body.addProperty("requestId", UUID.randomUUID().toString());
        call(client -> {
            try { return client.request(thenDeposit ? "/api/action/withdraw-deposit" : "/api/action/withdraw", body); }
            catch (IOException failure) {
                if (failure instanceof HubCloudApi.Rejected rejection && rejection.status < 500) throw failure;
                throw new IOException("取货回执未确认，请先核对机器人消息，勿重复下单 · " + FlightClient.message(failure), failure);
            }
        }, result -> {
            status = HubCloudApi.text(result, "message", "任务已受理"); cart.clear(); cartCraft = null; lastPlan = null; watch = true;
            nextPoll=0;
            if (target.isBlank() || self.equalsIgnoreCase(target)) trackDelivery(body,result);
            else if (result.has("active")) me.add("active", result.get("active"));
        });
    }
    public void withdrawFor(String recipient) {
        String target = recipient.strip();
        if (target.isEmpty()) throw new IllegalArgumentException("请输入代取玩家 ID");
        withdraw(target, false);
    }
    public void preview(String target) {
        requireFreeCart();
        JsonObject body = order(target);
        call(client -> client.request("/api/action/withdraw/plan", body), result -> {
            lastPlan = result;
            detail = new GsonBuilder().setPrettyPrinting().create().toJson(result);
            status = "取货预览已生成，尚未提交订单";
        });
    }
    public void deposit() {
        requireFreeCart();
        requireLogin(); JsonObject body = new JsonObject(); body.addProperty("ownerUuid", owner);
        if (privateMode()) body.addProperty("requestId", UUID.randomUUID().toString());
        call(client -> client.request("/api/action/deposit", body), result -> {
            status = HubCloudApi.text(result, "message", "存货已提交"); watch = true;nextPoll=0;
            trackDelivery(body,result);
        });
    }

    public boolean areaRunning() {
        if (!privateMode()) return false;
        if (areaVisits != null) return true;
        if (!ownActiveTask()) return false;
        var active = me.getAsJsonObject("active");
        return "area-deposit".equals(HubCloudApi.text(active,"type","")) && !"needs_review".equals(HubCloudApi.text(active,"phase",""));
    }

    private void requireAreaStart() throws Exception {
        requireLogin();
        requireFreeCart();
        if (!privateMode() || HubCloudApi.number(me,"areaDepositVersion",0) < 1)
            throw new IllegalStateException("请切换至支持选区存货的建造仓库并刷新");
        if (areaRunning() || ownActiveTask() || buildOwnedRequests || dev.cloudflight.building.GhastBuilder.warehouseBusy())
            throw new IllegalStateException("请先结束当前施工或仓库任务");
    }

    public void previewArea(WarehouseArea area, Consumer<WarehouseArea.Approval> ready, Consumer<String> failure) throws Exception {
        requireAreaStart();
        String request = UUID.randomUUID().toString();
        var body = area.body(owner,request);
        call(client -> client.request("/api/action/area-deposit/preview",body), result -> {
            String token = HubCloudApi.text(result,"confirmation","");
            if (token.isEmpty() || !body.get("area").equals(result.get("area"))) {
                failure.accept("服务端未核对选区，请重新选择");
                return;
            }
            ready.accept(new WarehouseArea.Approval(area,request,token));
        }, failure);
    }

    public void confirmArea(WarehouseArea.Approval approval, WarehouseArea current, BooleanSupplier inRange) throws Exception {
        requireAreaStart();
        if (!approval.area().equals(current)) throw new IllegalStateException("投影选区已变化，请重新选取并确认");
        if (!inRange.getAsBoolean()) throw new IllegalStateException("请站在选区外，离最近边界不超过 20 格");
        var body = current.body(owner,approval.requestId());
        body.addProperty("confirmation",approval.token());
        call(client -> client.request("/api/action/area-deposit",body), result -> {
            if (result.has("ownActive")) me.add("active",result.get("ownActive"));
            status = HubCloudApi.text(result,"message","选区存货已提交");
            nextPoll = 0;
        }, error -> { nextPoll = 0; watch = true; });
        // Arm only this locally confirmed order, including the interval while
        // the HTTP response is in flight. Never resubmit on a network error.
        areaVisits = new WarehouseArea.Visits(approval,self,bot);
        areaInRange = inRange;
        pendingDeposit = approval.requestId();
        nextPoll = 0;
        revision++;
    }

    public void stopArea() {
        if (!loggedIn || !areaRunning()) throw new IllegalStateException("没有进行中的选区存货任务");
        String id = areaVisits != null ? areaVisits.approval.requestId() : HubCloudApi.text(me.getAsJsonObject("active"),"requestId","");
        var body = new JsonObject();
        body.addProperty("ownerUuid",owner);
        body.addProperty("requestId",id);
        call(client -> client.request("/api/action/area-deposit/stop",body), result -> {
            if (result.has("ownActive")) me.add("active",result.get("ownActive"));
            status = HubCloudApi.text(result,"message","已请求停止选区存货");
            nextPoll = 0;
        }, error -> { nextPoll = 0; watch = true; });
        clearAreaVisits();
        pendingDeposit = id;
        revision++;
    }

    private void clearAreaVisits() {
        areaVisits = null;
        areaInRange = null;
        checkedAreaRequest = null;
    }

    boolean holdAreaRequest(TeleportRequests.Request request) {
        if (!loggedIn || !areaRunning() || request.direction() != TeleportRequests.Direction.COME
                || !bot.equalsIgnoreCase(request.player())) return false;
        if (areaVisits != null && areaInRange.getAsBoolean()) {
            areaVisits.hold(request,System.currentTimeMillis());
            nextPoll = 0;
        }
        return true;
    }

    TeleportRequests.Request takeAreaRequest() {
        var request = checkedAreaRequest;
        checkedAreaRequest = null;
        return request != null && loggedIn && areaVisits != null && areaInRange.getAsBoolean() ? request : null;
    }

    private void observeDeposit(JsonObject result) {
        var active = ownActiveTask() ? result.getAsJsonObject("active") : null;
        if (areaVisits != null) {
            if (active == null || !areaVisits.approval.requestId().equals(HubCloudApi.text(active,"requestId",""))
                    || "needs_review".equals(HubCloudApi.text(active,"phase","")) || HubCloudApi.flag(active,"stopping")) clearAreaVisits();
            else checkedAreaRequest = areaVisits.take(active,System.currentTimeMillis());
        }
        if (pendingDeposit.isEmpty()) return;
        var last = result.get("lastDeposit");
        if (last != null && last.isJsonObject() && pendingDeposit.equals(HubCloudApi.text(last.getAsJsonObject(),"requestId",""))) {
            String message = HubCloudApi.text(last.getAsJsonObject(),"message","");
            if (!message.isBlank()) {
                replies.addFirst(message);
                while (replies.size() > 40) replies.removeLast();
                status = message;
                app.notifyUser(message);
            }
            pendingDeposit = "";
        } else if (active == null || !pendingDeposit.equals(HubCloudApi.text(active,"requestId",""))) pendingDeposit = "";
    }
    public void information(String kind) {
        requireLogin();
        String route = switch (kind) {
            case "流水" -> "/api/transactions?owner=" + HubCloudApi.query(owner) + "&page=1&pageSize=20";
            case "在线玩家" -> "/api/online-players";
            case "组织仓库" -> "/api/my/organizations";
            case "订阅" -> "/api/subscriptions";
            case "机器人" -> { requireAdmin(); yield "/api/admin/bots/status"; }
            default -> throw new IllegalArgumentException("未知查询");
        };
        call(client -> client.request(route, null), result -> {
            lastInfoKind = kind;
            lastInfoJson = result;
            detail = new GsonBuilder().setPrettyPrinting().create().toJson(result);
            status = kind + "已刷新";
        });
    }
    public void importMaterials(Map<String,Long> materials) {
        requireFreeCart();
        requireLogin();
        if (materials.size()>128) throw new IllegalArgumentException("每次最多导入 128 种材料，请分拆原理图");
        var next=new LinkedHashMap<String,Long>();var rows=new JsonArray();
        for(var entry:materials.entrySet()) {
            String id=entry.getKey();long amount=entry.getValue();
            if(!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || amount<1 || amount>1_000_000_000L)
                throw new IllegalArgumentException("原理图材料 ID 或数量无效");
            next.put("item:"+id,amount);
            var row=new JsonObject();row.addProperty("item",id);row.addProperty("amount",amount);rows.add(row);
        }
        if(next.isEmpty()) {status="背包及盒内材料已足够，无需取货";revision++;return;}
        var body=new JsonObject();body.addProperty("ownerUuid",owner);body.addProperty("targetUsername",self);body.add("items",rows);
        call(client->client.request("/api/action/withdraw/plan",body),result->{
            cart.clear();cart.putAll(next);cartCraft=null;lastPlan=result;
            detail=new GsonBuilder().setPrettyPrinting().create().toJson(result);
            status="已本地导入 "+next.size()+" 种材料，确认清单后再取货";
        });
    }
    public void importSchematic(Path path) {
        try { importMaterials(dev.cloudflight.schematic.SchematicMaterials.read(path,true)); }
        catch(Exception error){throw new IllegalArgumentException("本地投影导入失败："+FlightClient.message(error),error);}
    }
    public void alias(Item item, String name) {
        requireLogin();
        if (item.virtual()) throw new IllegalArgumentException("数量为 0 的物品暂无法保存云端别名");
        if (name.isBlank() || name.length() > 64) throw new IllegalArgumentException("别名需要 1～64 个字");
        JsonObject body = new JsonObject(); body.addProperty("itemKey", item.key()); body.addProperty("displayName", name.strip());
        call(client -> client.request("/api/item-alias/save", body), result -> { status = HubCloudApi.text(result, "message", "别名已保存"); inventory(); });
    }
    public HubCartCraft cartCraft() { return cartCraft != null && cartCraft.matches() ? cartCraft : null; }
    public boolean cartCraftActive() { return cartCraft != null && cartCraft.active(); }
    private void requireFreeCart() {
        if (cartCraftActive()) throw new IllegalStateException("清单正在合成，请先停止后续合成");
    }
    void requireCartCraft() {
        requireLogin();
        if (cart.isEmpty()) throw new IllegalStateException("请先把物品加入取货清单");
        if (owner.isBlank() || !owner.equals(defaultOwner)) throw new IllegalStateException("请先切换到合成使用的默认仓库");
        if (buildOwnedRequests || !craftPending.isEmpty()) throw new IllegalStateException("请先核对原合成或施工补给任务");
        if (busy()) throw new IllegalStateException("正在等待云仓响应");
    }
    public HubCartCraft prepareCartCraft() {
        requireFreeCart();
        requireCartCraft();
        lastPlan = null;
        cartCraft = new HubCartCraft(this);
        revision++;
        return cartCraft;
    }
    void readCartCraft(HubCartCraft job, boolean task) {
        requireLogin();
        if (job != cartCraft || buildOwnedRequests) throw new IllegalStateException("清单已变更或施工正在使用云仓");
        JsonObject body = task ? null : order("");
        call(client -> client.request(task ? "/api/me" : "/api/action/withdraw/plan",body), result -> {
            if (job != cartCraft || job.done()) return;
            try {
                if (task) acceptMe(result);
                job.receive(result,task);
            } catch (RuntimeException invalid) { job.readFailed(FlightClient.message(invalid)); }
        }, job::readFailed);
    }
    void cartQuote(JsonObject quote) { lastPlan = quote; }
    void cartCraftFinished(HubCartCraft job, boolean notify) {
        if (job != cartCraft) return;
        revision++;
        if (!notify) return;
        status = job.status();
        inventoryDirty = true;
        nextPoll = 0;
        app.notifyUser("云仓 · " + status);
    }
    void craftCartLine(HubCartCraft job, HubCartCraft.Line line) {
        requireCartCraft();
        beginCraft(line.id(),line.amount(),line.name(),job,line,UUID.randomUUID().toString());
    }
    public void craft(String item, long amount) {
        craft(item,amount,"");
    }
    public void craft(String item, long amount, String displayName) {
        craft(item,amount,displayName,UUID.randomUUID().toString());
    }
    public void craft(String item,long amount,String displayName,String requestId) {
        requireFreeCart();
        beginCraft(item,amount,displayName,null,null,requestId);
    }
    private void beginCraft(String item, long amount, String displayName, HubCartCraft job, HubCartCraft.Line line, String requestId) {
        requireLogin();
        if (!owner.equals(defaultOwner)) throw new IllegalStateException("合成使用默认仓库，请先把所选仓库设为默认");
        if (!craftPending.isEmpty()) throw new IllegalStateException("已有合成回执待核对，请查看状态或手动结束等待");
        if (amount < 1 || amount > 1_000_000 || item.isBlank() || item.length() > 128 || item.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("请输入物品名称和 1～1000000 件的数量");
        String selected = owner;
        if(busy)throw new IllegalStateException("正在等待云仓响应");
        privateCraftId = privateMode() ? UUID.fromString(requestId).toString() : "";
        craftItem=item.strip();craftOwner=selected;craftAmount=amount;craftName=displayName;craftProblem="";craftBot="";craftPending=craftItem+" ×"+amount;revision++;
        call(client -> client.request("/api/me", null), result -> {
            try{
                acceptMe(result);
                if (!selected.equals(owner) || !selected.equals(defaultOwner)) throw new IllegalStateException("默认仓库已变化，请核对后重新提交合成");
                if (job != null) {
                    if (cartCraft != job || !job.sending(line)) {
                        reconcileCraftWait(item,selected);
                        return;
                    }
                    if (buildOwnedRequests) throw new IllegalStateException("施工补给正在使用云仓，未提交本项");
                    if (!HubCloudApi.hasTaskState(result) || !result.get("active").isJsonNull())
                        throw new IllegalStateException("机器人已有本人任务，未提交本项");
                    requireLogin();
                    job.markSent();
                }
            }catch(RuntimeException error){craftNotSubmitted(item.strip(),selected,FlightClient.message(error));return;}
            if (privateMode()) {
                var body = new JsonObject(); body.addProperty("requestId", privateCraftId);
                body.addProperty("item", item.strip()); body.addProperty("amount", amount); body.addProperty("ownerUuid", selected);
                call(client -> client.request("/api/action/craft", body), reply -> {
                    watch = true; nextPoll = 0;
                    if (reply.has("active")) me.add("active", reply.get("active"));
                    status = HubCloudApi.text(reply,"message","共享仓合成已排队");
                }, reason -> {
                    watch = true; nextPoll = 0;
                    recordCraftResult(HubCraftReply.Kind.RECOVERY,"合成提交结果待核对 · " + reason,item.strip(),selected);
                });
                return;
            }
            try{command("!合成 " + item.strip() + " " + amount, false);watch=true;nextPoll=0;}
            catch(RuntimeException error){String reason="合成指令发送结果不明确："+FlightClient.message(error)+"；请先核对原任务";recordCraftResult(HubCraftReply.Kind.RECOVERY,reason,item.strip(),selected);app.notifyUser(reason);}
        },reason->craftNotSubmitted(item.strip(),selected,reason));
    }
    private void acceptPrivateCraft(JsonObject result) {
        if (privateCraftId.isEmpty() || craftPending.isEmpty() || !result.has("lastCraft") || !result.get("lastCraft").isJsonObject()) return;
        var row = result.getAsJsonObject("lastCraft");
        if (!privateCraftId.equals(HubCloudApi.text(row,"requestId","")) ||
                !craftItem.equals(HubCloudApi.text(row,"item","")) || craftAmount != HubCloudApi.number(row,"amount",-1)) return;
        HubCraftReply.Kind kind = switch (HubCloudApi.text(row,"status","")) {
            case "delivered" -> HubCraftReply.Kind.SUCCESS;
            case "needs_review" -> HubCraftReply.Kind.RECOVERY;
            case "no_delivery" -> HubCraftReply.Kind.FAILED;
            default -> null;
        };
        if (kind == null) return;
        String report = HubCloudApi.text(row,"reason","请核对共享仓原单");
        if (kind == HubCraftReply.Kind.RECOVERY && report.equals(craftProblem)) return;
        recordCraftResult(kind, report, craftItem, craftOwner);
    }
    private void craftNotSubmitted(String item,String owner,String reason){String text="合成未提交："+reason;recordCraftResult(HubCraftReply.Kind.FAILED,text,item,owner);replies.addFirst(text);while(replies.size()>40)replies.removeLast();app.notifyUser(text);}
    private void recordCraftResult(HubCraftReply.Kind kind,String reply,String item,String warehouse){
        craftReceiptSequence++;lastCraftReceipt=reply;craftNotice=new HubCraftReply.Notice(craftReceiptSequence,java.time.Instant.now().toString(),item,warehouse,kind,reply);craftProblem=kind.error()?reply:"";
        if(kind!=HubCraftReply.Kind.RECOVERY)privateCraftId=craftPending=craftBot="";
        inventoryDirty=true;nextPoll=0;
    }
    public void remindRestock(String itemId, String name, String itemKey, Long amount, String source, String requestId) {
        remindRestock(itemId,name,itemKey,amount,source,requestId,null);
    }
    public void remindRestock(String itemId,String name,String itemKey,Long amount,String source,String requestId,Runnable onSent) {
        requireLogin();
        if (!HubCloudApi.officialEndpoint(preferences().endpoint))
            throw new IllegalStateException("当前云仓服务尚未接入 QQ 补货提醒");
        if (!itemId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || itemId.length() > 180)
            throw new IllegalArgumentException("物品 ID 格式错误");
        if (amount != null && (amount < 1 || amount > 1_000_000_000L))
            throw new IllegalArgumentException("数量可留空，或填写 1～10 亿件");
        if (privateMode()) throw new IllegalStateException("建造仓库暂不支持 QQ 补货提醒");
        if (!Set.of("item", "craft", "shortage").contains(source)) throw new IllegalArgumentException("提醒来源格式错误");
        UUID.fromString(requestId);
        if (owner.isEmpty()) throw new IllegalStateException("请先选择仓库");
        JsonObject body = new JsonObject();
        body.addProperty("requestId", requestId); body.addProperty("ownerUuid", owner);
        body.addProperty("itemId", itemId); body.addProperty("displayName", name);
        body.addProperty("itemKey", itemKey); body.addProperty("context", source);
        if (amount != null) body.addProperty("amount", amount);
        call(client -> client.remindRestock(body), result -> {
            sentRestockId = requestId;
            status = HubCloudApi.text(result, "message", "补货提醒已发送至 QQ 群 1036983671");
            if(onSent!=null)onSent.run();
        });
    }
    public void endCraftWait() {
        if (cartCraftActive()) cartCraft.stop();
        clearCraftWait();
    }
    private void clearCraftWait() { privateCraftId = craftPending = craftBot = craftItem = craftOwner = craftProblem = ""; status = "已结束本地回执等待，请核对云仓实际订单"; revision++; }
    public void reconcileCraftWait(String item,String warehouse) { if(item.equals(craftItem)&&warehouse.equals(craftOwner))clearCraftWait(); }
    private void resetCraftObservation(){craftItem=craftOwner=craftProblem="";craftNotice=new HubCraftReply.Notice(craftReceiptSequence,"","","",HubCraftReply.Kind.OTHER,"");}
    private void trackDelivery(JsonObject body, JsonObject result) {
        if (result.has("active")) me.add("active",result.get("active"));
        deliveryUntil = System.currentTimeMillis()+120000;
        if (!privateMode()) return;
        returnVisit = null;
        deliveryOrder = HubCloudApi.text(body,"requestId","");
        if (result.has("withdrawal") && result.get("withdrawal").isJsonObject()
                && Set.of("deposit","withdraw-deposit").contains(HubCloudApi.text(result.getAsJsonObject("withdrawal"),"kind","")))
            pendingDeposit = deliveryOrder;
        // Waiting behind other users can exceed the ordinary two-minute invitation window.
        if (ownActiveTask() && "queued".equals(HubCloudApi.text(me.getAsJsonObject("active"),"phase","")))
            deliveryUntil = System.currentTimeMillis()+1800000;
        updateDelivery(result);
    }
    private void updateDelivery(JsonObject result) {
        if (deliveryOrder.isEmpty() || !result.has("ownActive")) return;
        var row = result.get("ownActive");
        me.add("active",row);
        if (!row.isJsonObject() || !deliveryOrder.equals(HubCloudApi.text(row.getAsJsonObject(),"requestId",""))) {
            deliveryUntil = 0; deliveryOrder = ""; returnVisit = null;
            return;
        }
        if (!"queued".equals(HubCloudApi.text(row.getAsJsonObject(),"phase","")))
            deliveryUntil = Math.min(deliveryUntil,System.currentTimeMillis()+120000);
    }
    // The construction robot leaves the drop site before collecting leftovers.
    // A second invitation needs fresh evidence of the same order's return leg.
    record ReturnVisit(String order, String courier, String player, long until) {
        private static boolean returning(JsonObject active) {
            var progress = active.get("progress");
            return progress != null && progress.isJsonObject() && "return".equals(HubCloudApi.text(progress.getAsJsonObject(),"leg",""));
        }
        static ReturnVisit afterDelivery(JsonObject active, String self, long until) {
            String id = HubCloudApi.text(active,"requestId","");
            String name = HubCloudApi.text(active,"botName","");
            if (until<=0 || id.isBlank() || name.isBlank() || self.isBlank()
                    || !"withdraw-deposit".equals(HubCloudApi.text(active,"type",""))
                    || !self.equalsIgnoreCase(HubCloudApi.text(active,"username",""))
                    || !self.equalsIgnoreCase(HubCloudApi.text(active,"targetUsername","")) || returning(active)) return null;
            return new ReturnVisit(id,name,self,until);
        }
        boolean matches(JsonObject active,long now) {
            return now<=until && order.equals(HubCloudApi.text(active,"requestId",""))
                && courier.equalsIgnoreCase(HubCloudApi.text(active,"botName",""))
                && player.equalsIgnoreCase(HubCloudApi.text(active,"username",""))
                && player.equalsIgnoreCase(HubCloudApi.text(active,"targetUsername",""))
                && "withdraw-deposit".equals(HubCloudApi.text(active,"type",""))
                && "tpa".equals(HubCloudApi.text(active,"phase","")) && returning(active);
        }
    }
    boolean expectsDelivery(TeleportRequests.Request request) {
        if (!loggedIn || waitingForPickupTask || request.direction() != TeleportRequests.Direction.COME ||
                !me.has("active") || !me.get("active").isJsonObject()) return false;
        JsonObject active = me.getAsJsonObject("active");
        long now=System.currentTimeMillis();
        if (privateMode() && (!deliveryOrder.equals(HubCloudApi.text(active,"requestId","")) || deliveryOrder.isEmpty()
                || !self.equalsIgnoreCase(HubCloudApi.text(active,"username","")))) return false;
        if (now>deliveryUntil && !(returnVisit!=null && privateMode() && returnVisit.matches(active,now))) return false;
        return request.player().equalsIgnoreCase(HubCloudApi.text(active,"botName","")) &&
            self.equalsIgnoreCase(HubCloudApi.text(active,"targetUsername",HubCloudApi.text(active,"username","")));
    }
    void acceptedDelivery() {
        returnVisit = privateMode() ? ReturnVisit.afterDelivery(me.getAsJsonObject("active"),self,
            Math.min(deliveryUntil,System.currentTimeMillis()+120000)) : null;
        deliveryUntil = 0;
    }
    public String describeJson(Item item) {
        if (item.source() == null) return "{}";
        String pretty = new GsonBuilder().setPrettyPrinting().create().toJson(item.source());
        detail = pretty; revision++;
        return pretty;
    }
    public void setFleetEnabled(String id, boolean enabled) {
        requireLogin(); requireAdmin();
        var body = new JsonObject();
        body.addProperty("id", id);
        body.addProperty("enabled", enabled);
        call(client -> {
            client.request("/api/admin/bots/enabled", body);
            return client.request("/api/admin/bots/status", null);
        }, result -> { lastInfoKind = "机器人"; lastInfoJson = result; status = "机器人状态已更新"; });
    }
    public void fleetCommand(String recipient, String command) {
        requireLogin(); requireAdmin();
        sendBotCommand(recipient, command);
        fleetRecipient = recipient;
        fleetReplyUntil = System.currentTimeMillis() + 30_000;
    }
    public void command(String command, boolean privileged) {
        requireLogin(); if (privileged) requireAdmin();
        sendBotCommand(preferences().bot.isEmpty() ? bot : preferences().bot, command);
    }
    private void sendBotCommand(String recipient, String command) {
        if (privateMode()) throw new IllegalStateException("建造仓库不支持聊天指令");
        player(recipient);
        if (!command.startsWith("!") || command.length() > 180 || command.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("机器人指令格式错误或过长");
        Minecraft.getInstance().getConnection().sendCommand("msg " + recipient + " " + command);
        status = "已发给 " + recipient + "，等待机器人回执"; revision++;
    }
    void message(String raw) {
        if (privateMode()) return;
        if ((!loggedIn && pickupBot.isEmpty()) || Minecraft.getInstance().getConnection() != connection) return;
        String recipient = preferences().bot.isEmpty() ? bot : preferences().bot;
        String reply=loggedIn ? HubCraftReply.trustedMessage(raw,self,List.of(recipient,craftPending.isEmpty()?"":craftBot)) : "";
        boolean orderSender = !reply.isEmpty();
        if (!orderSender && !pickupBot.isEmpty()) reply = HubCraftReply.trustedMessage(raw,self,List.of(pickupBot));
        if(!orderSender && admin && System.currentTimeMillis()<fleetReplyUntil)
            reply=HubCraftReply.trustedMessage(raw,self,List.of(fleetRecipient));
        if(reply.isEmpty())return;
        replies.addFirst(reply); while (replies.size() > 40) replies.removeLast();
        status = reply;
        var kind=HubCraftReply.kind(reply);
        if (orderSender && !craftPending.isEmpty() && (!cartCraftActive() || cartCraft.acceptsReply())
                && kind!=HubCraftReply.Kind.OTHER && HubCraftReply.matchesOrder(reply,craftItem,craftName,craftAmount)) {
            recordCraftResult(kind,reply,craftItem,craftOwner);
        }
        revision++; app.notifyUser("云仓 · " + reply);
    }
    private void requireLogin() {
        if (!loggedIn || Minecraft.getInstance().getConnection() != connection) throw new IllegalStateException("请先登录当前服务器的云仓");
        if (app.flying() || app.repairing()) throw new IllegalStateException("请先结束飞行或装备修复，再提交云仓操作");
    }
    private void requireAdmin() { if (!admin) throw new IllegalStateException("此操作需要云仓管理员权限"); }
    public static boolean validPlayerIdInput(String value) { return value != null && PLAYER_ID_INPUT.matcher(value).matches(); }
    public static boolean validPlayerId(String value) { return validPlayerIdInput(value) && value.length() >= 3; }
    public static void player(String value) { if (!validPlayerId(value)) throw new IllegalArgumentException("玩家或机器人 ID 需要 3–16 位字母、数字或下划线"); }
    private void saveSession(String cookie) {
        if (privateMode() && buildStore.paired()) return;
        HubCloudSettings.Server p = preferences();
        if (p.sessionCookie.equals(cookie)) return;
        String previous = p.sessionCookie; p.sessionCookie = cookie;
        try { settings.save(); sessionWarning = ""; }
        catch (IOException error) { p.sessionCookie = previous; sessionWarning = " · 登录会话保存失败，下次进服需重新验证"; }
    }
    private void forgetSession() { api.session(""); saveSession(""); }
    private void cancelInventoryRequest() {
        if (!busy || !inventoryRequest) return;
        generation++; requestTask.cancel(true);
        busy = inventoryRequest = false; inventoryDirty = true;
        nextPoll = System.currentTimeMillis() + pollInterval();
    }
    @FunctionalInterface private interface Request<T> { T run(HubCloudApi client) throws Exception; }
    private <T> void call(Request<T> request, Consumer<T> success) {
        call(request, success, ignored -> {});
    }
    private <T> void call(Request<T> request, Consumer<T> success, Consumer<String> failureCallback) {
        if (api == null || Minecraft.getInstance().getConnection() != connection) throw new IllegalStateException("请先连接服务器");
        cancelInventoryRequest();
        if (busy) throw new IllegalStateException("正在等待云仓响应");
        busy = true; int token = generation; HubCloudApi client = api;
        requestTask = worker.submit(() -> {
            T result = null; Exception problem = null;
            try { result = request.run(client); } catch (Exception failure) { problem = failure; }
            T reply = result; Exception error = problem;
            Minecraft.getInstance().execute(() -> {
                if (token != generation || Minecraft.getInstance().getConnection() != connection) return;
                boolean reading = inventoryRequest || signingIn;
                busy = inventoryRequest = false;
                try {
                    if (error == null) success.accept(reply);
                    else {
                        String failure = FlightClient.message(error);
                        boolean expired = error instanceof HubCloudApi.Rejected denied && denied.unauthorized;
                        if (reading) {
                            liveStock = false;
                            readUnavailable = error instanceof IOException && (!(error instanceof HubCloudApi.Rejected rejected) || rejected.status >= 500);
                        }
                        if (expired) {
                            readUnavailable = false;
                            loggedIn = admin = challenge = false; cart.clear(); craftPending = ""; liveStock = false; forgetSession();
                            resetCraftObservation();
                            if (!signingIn) loginFailures = 0;
                            signingIn = true;
                        }
                        if (signingIn) {
                            if (++loginFailures <= 3) {
                                long retry = System.currentTimeMillis() + (expired ? 250 : 5000L * loginFailures);
                                if (challenge) nextPoll = retry;
                                else { autoLoginPending = true; nextLoginAttempt = retry; }
                            } else { signingIn = challenge = autoLoginPending = false; }
                        } else nextPoll = Math.max(nextPoll, System.currentTimeMillis() + IDLE_POLL_MS);
                        status = (reading && botPickup() ? "刷新失败，库存以机器人为准，可私聊取货 · " : "云仓请求失败：") + failure;
                        failureCallback.accept(failure);
                    }
                }
                catch (RuntimeException invalid) { signingIn = challenge = false; status = FlightClient.message(invalid); }
                revision++;
            });
        });
    }

    /** Authenticated requests owned by the builder. The player's shopping cart is independent. */
    public void buildingRequest(String route, JsonObject body, Consumer<JsonObject> success, Consumer<String> failure) {
        requireLogin();
        if(!route.equals("/api/bots/ready"))buildOwnedRequests=true;
        if (!Set.of("/api/me","/api/bots/ready","/api/inventory/query","/api/action/withdraw/plan","/api/action/withdraw/status","/api/action/withdraw","/api/action/withdraw-deposit","/api/action/deposit").contains(route)
                && !route.equals("/api/inventory?owner="+HubCloudApi.query(owner))
                && !(body==null&&route.equals(HubCloudApi.withdrawalReturns(owner,selfName()))))
            throw new IllegalArgumentException("不支持的建造云仓操作");
        String selected=owner;
        call(client -> client.request(route,body), result -> {
            if(!owner.equals(selected)) { failure.accept("任务期间仓库发生变化"); return; }
            if(route.equals("/api/me")){
                if(!HubCloudApi.hasTaskState(result)){failure.accept("云仓未返回有效的本人任务状态，请核对云仓连接");return;}
                acceptMe(result);
            }
            if(privateMode() && route.equals("/api/action/withdraw/status")) updateDelivery(result);
            if(route.equals("/api/action/withdraw")||route.equals("/api/action/withdraw-deposit")||route.equals("/api/action/deposit")) {
                watch=true;nextPoll=0;trackDelivery(body,result);
            }
            success.accept(result);
        },failure);
    }
    public void buildingStopped() { buildOwnedRequests=false; }
}
