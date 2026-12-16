package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.BuildCraftDependencies;
import dev.cloudflight.building.BuildMaterialPlan;
import dev.cloudflight.building.BuildMaterialPlan.Material;
import java.util.*;
import java.util.regex.Pattern;

/** One confirmed cart, one command in flight. Only read requests may be retried. */
public final class HubCartCraft {
    public record Line(String id, String name, long wanted, long available, long amount, String note) {}
    private enum Phase { LOADING, PREVIEW, PLAN, WAIT, DONE }
    private static final long STALL_MS = 300_000;
    private static final Pattern PRODUCED = Pattern.compile("本单实际新增\\s*(\\d+)");
    private final HubWarehouse cloud;
    private final String owner;
    private final Map<String,Long> snapshot;
    private final BuildCraftDependencies dependencies = new BuildCraftDependencies();
    private final Map<String,String> skipped = new LinkedHashMap<>();
    private final Set<String> completed = new HashSet<>();
    private List<Material> rows = List.of();
    private final Set<String> variants = new HashSet<>();
    private Phase phase = Phase.LOADING;
    private boolean full, sent;
    private Line current;
    private long sequence, next, deadline;
    private int failures, stockChecks;
    private String progress = "", status = "正在核对取货清单";
    private HubCraftReply.Notice receipt;

    HubCartCraft(HubWarehouse cloud) {
        this.cloud = cloud;
        owner = cloud.owner();
        snapshot = new LinkedHashMap<>(cloud.cart());
    }

    public boolean active() { return phase == Phase.PLAN || phase == Phase.WAIT; }
    public boolean preview() { return phase == Phase.PREVIEW; }
    public boolean done() { return phase == Phase.DONE; }
    public boolean full() { return full; }
    public String status() { return status; }
    public int completed() { return completed.size(); }
    boolean matches() { return owner.equals(cloud.owner()) && snapshot.equals(cloud.cart()); }
    boolean sending(Line line) { return phase == Phase.WAIT && current == line && matches(); }
    void markSent() { sent = true; }
    boolean acceptsReply() { return sent && current != null; }
    public List<Line> lines() { return rows.stream().map(this::line).toList(); }
    public void mode(boolean all) { if (preview()) full = all; }

    private Line line(Material row) {
        String id = row.itemId();
        long n = full ? row.required() : row.missing();
        String note = skipped.getOrDefault(id,"");
        if (current != null && current.id().equals(id)) note = (sent ? "核对中 ×" : "提交前复核 ×") + current.amount();
        else if (completed.contains(id)) note = row.missing() > 0 ? "已处理，仍缺 " + row.missing() : "已核实";
        else if (note.isEmpty()) {
            if (n == 0) note = "库存足够";
            else if (variants.contains(id)) note = "特殊属性或不同规格";
            else if (n > 1_000_000) note = "超过单项 100 万件";
            else if (row.missing() > 0 && !row.craftable(owner)) note = BuildMaterialPlan.description(row, owner);
            else if (done()) note = "未提交";
        }
        return new Line(id,row.name(),row.required(),row.warehouse(),note.isEmpty() ? n : 0,note);
    }

    public void start() {
        if (!preview() || cloud.cartCraft() != this || !matches()) throw new IllegalStateException("取货清单已变化，请重新预览");
        cloud.requireCartCraft();
        if (lines().stream().noneMatch(l -> l.amount() > 0)) throw new IllegalStateException("当前模式没有可提交的物品");
        phase = Phase.PLAN;
        deadline = System.currentTimeMillis() + STALL_MS;
        status = "正在复核库存与配方";
    }

    public void stop() {
        if (!done()) finish(acceptsReply() ? "已停止后续合成，已发送的任务仍由机器人处理" : "已停止清单合成");
    }

    private void finish(String reason) {
        boolean notify = active();
        phase = Phase.DONE;
        status = reason;
        if (current != null) skipped.put(current.id(), sent ? "结果待核对" : "未提交");
        current = null;
        cloud.cartCraftFinished(this, notify);
    }

    void tick(long now) {
        if (done() || preview()) return;
        if (!matches() || !cloud.loggedIn() || !owner.equals(cloud.defaultOwner())) {
            finish("清单、账号或默认仓库已变化，已停止后续合成"); return;
        }
        if (active() && now >= deadline) {
            finish("五分钟未确认进展，请核对原任务，未重复下单"); return;
        }
        if (current != null && receipt == null) {
            var notice = cloud.lastCraftNotice();
            if (notice.sequence() > sequence && current.id().equals(notice.item()) && owner.equals(notice.owner())) {
                receipt = notice;
                if (notice.kind().error() && !HubCraftReply.itemFailure(notice.message())) {
                    finish(notice.message()); return;
                }
                next = 0;
                status = "正在核对回仓 · " + current.name();
            }
        }
        if (now < next || cloud.busy()) return;
        try { cloud.readCartCraft(this, phase == Phase.WAIT); }
        catch (RuntimeException error) { finish(FlightClient.message(error)); }
    }

    void readFailed(String reason) {
        if (done()) return;
        if (active() && ++failures <= 3 && cloud.loggedIn()) {
            next = System.currentTimeMillis() + 2000L * failures;
            status = "只读核对重试 " + failures + "/3 · " + reason;
        } else finish("无法核对清单 · " + reason);
    }

    void receive(JsonObject response, boolean task) {
        if (done()) return;
        try {
            if (!matches() || !cloud.loggedIn() || !owner.equals(cloud.defaultOwner()))
                throw new IllegalStateException("取货清单或默认仓库已变化");
            if (!HubCloudApi.hasTaskState(response)) throw new IllegalStateException("无法确认本人任务状态");
            failures = 0;
            if (response.get("active").isJsonObject() && active()) {
                JsonObject active = response.getAsJsonObject("active");
                String observed = cloud.constructionTaskProgress();
                if (current != null && HubCloudApi.text(active,"type","").equals("craft")
                        && current.id().equals(HubCloudApi.text(active,"itemId",current.id()))) {
                    observed += "/" + HubCloudApi.number(active,"confirmedBatches",-1) + "/" + HubCloudApi.number(active,"stored",-1);
                    if (!observed.equals(progress)) {
                        progress = observed;
                        deadline = System.currentTimeMillis() + STALL_MS;
                    }
                }
                status = "等待本人任务结束 · " + HubCloudApi.text(active,"message","机器人忙碌");
                next = System.currentTimeMillis() + 3000;
                return;
            }
            if (task) { phase = Phase.PLAN; return; }
            parse(response);
            cloud.cartQuote(response);
            if (phase == Phase.LOADING) {
                phase = Phase.PREVIEW;
                status = "确认后逐项合成，成品回默认仓，保留原清单";
                return;
            }
            if (current != null && !verify()) return;
            dispatch();
        } catch (RuntimeException e) {
            finish("清单合成已停止 · " + FlightClient.message(e));
        }
    }

    private void parse(JsonObject quote) {
        if (!quote.has("owner") || !owner.equals(HubCloudApi.text(quote.getAsJsonObject("owner"),"uuid","")))
            throw new IllegalArgumentException("报价仓库不匹配");
        JsonArray requests = HubCloudApi.requiredArray(quote,"requests");
        if (requests.size() != snapshot.size()) throw new IllegalArgumentException("报价项目数不匹配");
        var demand = new LinkedHashMap<String,Long>();
        var names = new HashMap<String,String>();
        int i = 0;
        for (var entry : snapshot.entrySet()) {
            var request = requests.get(i++).getAsJsonObject();
            String key = entry.getKey(), id = HubCloudApi.text(request,"itemId","");
            boolean byId = key.startsWith("item:");
            var known = cloud.itemByKey(key);
            if (!id.matches("minecraft:[a-z0-9_./-]+") || id.length() > 128
                    || (known != null && !id.equals(known.id()))
                    || (byId ? !key.equals("item:" + id) : !key.equals(HubCloudApi.text(request,"itemKey","")))
                    || HubCloudApi.number(request,"amount",-1) != entry.getValue())
                throw new IllegalArgumentException("清单物品或数量与报价不一致");
            if (request.has("itemKey") && !plain(request)) variants.add(id);
            demand.merge(id,entry.getValue(),Math::addExact);
            names.put(id,HubCloudApi.text(request,"displayName",id));
        }
        var allocated = new HashMap<String,Long>();
        for (var entry : HubCloudApi.requiredArray(quote,"allocated")) {
            var row = entry.getAsJsonObject();
            String id = HubCloudApi.text(row,"itemId","");
            long n = HubCloudApi.number(row,"amount",-1);
            if (n < 1 || n > demand.getOrDefault(id,0L) || allocated.put(id,n) != null)
                throw new IllegalArgumentException("报价可取数量无效");
        }
        var missing = new HashMap<String,Long>();
        for (var entry : HubCloudApi.requiredArray(quote,"shortages")) {
            var row = entry.getAsJsonObject();
            String id = HubCloudApi.text(row,"itemId","");
            long amount = HubCloudApi.number(row,"missing",-1);
            long stock = allocated.getOrDefault(id,0L);
            if (!demand.containsKey(id) || amount < 1 || missing.put(id,amount) != null
                    || HubCloudApi.number(row,"allocated",-1) != stock
                    || HubCloudApi.number(row,"requested",-1) != demand.get(id)
                    || demand.get(id) - stock != amount)
                throw new IllegalArgumentException("报价缺口无效");
        }
        var planned = new HashSet<String>();
        for (var entry : HubCloudApi.requiredArray(quote,"craft")) {
            var row = entry.getAsJsonObject();
            String id = HubCloudApi.text(row,"itemId","");
            if (!planned.add(id) || !missing.containsKey(id) || HubCloudApi.number(row,"amount",-1) != missing.get(id))
                throw new IllegalArgumentException("配方数量与缺口不一致");
        }
        var parsed = BuildMaterialPlan.parse(demand,Map.of(),quote);
        var verified = new ArrayList<Material>();
        for (var row : parsed) {
            if (row.missing() != missing.getOrDefault(row.itemId(),0L))
                throw new IllegalArgumentException("报价库存与缺口不一致");
            verified.add(new Material(row.itemId(),names.get(row.itemId()),row.required(),0,row.warehouse(),row.missing(),
                    row.craftStatus(),row.reason(),row.craftOwner(),row.ingredients()));
        }
        dependencies.observe(quote,demand.keySet());
        rows = List.copyOf(verified);
    }

    // A generic !合成 command cannot reproduce a named, enchanted or filled item.
    private static boolean plain(JsonObject request) {
        String nbt = HubCloudApi.text(request,"nbtJson","").strip();
        if (!nbt.equals("null") && !nbt.equals("{}")) return false;
        try {
            var meta = JsonParser.parseString(HubCloudApi.text(request,"metaJson","")).getAsJsonObject();
            for (var e : meta.entrySet()) {
                if (!Set.of("metadata","components","removeComponents","removedComponents").contains(e.getKey())) return false;
                var v = e.getValue();
                if (v.isJsonNull() || v.isJsonArray() && v.getAsJsonArray().isEmpty()) continue;
                if (e.getKey().equals("metadata") && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()
                        && v.getAsBigDecimal().signum() == 0) continue;
                return false;
            }
            return true;
        } catch (RuntimeException invalid) { return false; }
    }

    private boolean verify() {
        Material row = rows.stream().filter(r -> r.itemId().equals(current.id())).findFirst().orElseThrow();
        if (receipt != null && receipt.kind().error()) {
            skipped.put(current.id(),receipt.message());
        } else if (receipt == null && (full || row.missing() > 0)) {
            phase = Phase.WAIT;
            next = System.currentTimeMillis() + 3000;
            status = "等待回执 · " + current.name();
            return false;
        } else if (row.missing() > 0 && stockChecks < 3) {
            // The bot's private completion message can arrive before the updated stock is visible.
            phase = Phase.WAIT;
            next = System.currentTimeMillis() + (1000L << stockChecks++);
            status = "回执已到，正在刷新回仓数量 · " + current.name();
            return false;
        } else if (row.missing() > 0 || full && !confirmedProduction()) {
            skipped.put(current.id(),row.missing() > 0 ? "回仓后仍缺 " + row.missing() : "未确认新增数量");
        } else completed.add(current.id());
        cloud.reconcileCraftWait(current.id(),owner);
        current = null;
        return true;
    }

    private boolean confirmedProduction() {
        if (receipt == null || receipt.message().startsWith("仓库里已有足够")) return false;
        var match = PRODUCED.matcher(receipt.message());
        return match.find() && Long.parseLong(match.group(1)) >= current.amount();
    }

    private void dispatch() {
        List<Material> candidates = rows.stream().filter(r -> line(r).amount() > 0).toList();
        Material chosen = dependencies.next(candidates,owner,"");
        if (chosen == null && full && !candidates.isEmpty()) chosen = candidates.getFirst();
        if (chosen == null) {
            long unresolved = lines().stream().filter(l -> full ? !completed.contains(l.id()) : l.available() < l.wanted()).count();
            finish("清单合成结束 · 已核实 " + completed.size() + " 种 · " + (full ? "未确认新增 " : "未补齐 ") + unresolved + " 种");
            return;
        }
        current = line(chosen);
        sent = false;
        stockChecks = 0;
        receipt = null;
        sequence = cloud.craftReceiptSequence();
        phase = Phase.WAIT;
        progress = "";
        next = System.currentTimeMillis() + 2000;
        deadline = System.currentTimeMillis() + STALL_MS;
        status = "正在合成 " + current.name() + " ×" + current.amount();
        cloud.craftCartLine(this,current);
    }
}
