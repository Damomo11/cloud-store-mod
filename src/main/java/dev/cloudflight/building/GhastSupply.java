package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import dev.cloudflight.ui.warehouse.WarehouseItemInfo;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Serialized Hub operations. No delivery is requested until the bound mount's back is stable. */
public final class GhastSupply {
    private final HubWarehouse cloud=FlightClient.instance().warehouse();
    private final String owner=cloud.owner();
    private final Map<Item,Long> demand;
    private final Map<Item,Long> expected=new LinkedHashMap<>();
    private Map<String,Long> order=new LinkedHashMap<>();
    private Map<Item,Long> before;
    private JsonObject stock;
    private boolean waiting,ready,preflight=true,delivery,submitted;
    private String stage="stock",error="",fatal="";
    private String receiptBot="";
    private String taskPhase="",taskMessage="";
    private long receivedCount;
    private long retryUntil;
    private String retryReason="";
    private long next,started,changed,receivedAt;
    private int craftRevision,partialBatches,serial;
    private String craftItem="";
    private String craftReceiptHead="";
    private long craftBefore;
    private int craftRetries;
    private long recoveryStarted;
    private String recoveryReceipt="";

    public GhastSupply(Map<Item,Long> demand,boolean preflight) {
        this.demand=new LinkedHashMap<>(demand);this.preflight=preflight;
        if(preflight)stage="checkTasks";
    }
    public boolean ready(){return ready;}
    public boolean delivery(){return delivery;}
    public String stage(){return stage;}
    public String step(){return stage+(System.currentTimeMillis()<retryUntil?"|retry":stage.equals("receive")?"|"+(receivedAt!=0?"close":taskPhase):"");}
    public String status() {
        long delay=retryUntil-System.currentTimeMillis();
        if(delay>0)return "上次请求失败 · "+Math.ceilDiv(delay,1000)+" 秒后"+(submitted?"核对原单":"重试查询")+" · "+retryReason;
        String label=switch(stage) {
            case "checkTasks" -> "等待前一云仓任务结束";
            case "stock" -> "查询云仓库存";
            case "check" -> "核对随身材料与云仓库存";
            case "craft" -> "等待机器人合成";
            case "craftStock" -> "确认合成成品已入库";
            case "craftReconcile" -> "核对上一笔合成，等待安全重试";
            case "allocate" -> "按收货空间分配散料与整盒";
            case "quote" -> "再次核对本批库存";
            case "submit" -> "保存并提交本批取货单";
            case "receive" -> receivedAt!=0?"实物已收齐，等待原单结束":taskMessage.isEmpty()?"等待机器人送货":taskMessage;
            case "uncertain" -> "保留原单核对，尚未重新取货";
            default -> "核对补货状态";
        };
        if(stage.equals("craft") && !craftItem.isEmpty())label+=" · "+new ItemStack(item(craftItem)).getHoverName().getString();
        if(stage.equals("receive")) {
            if(!receiptBot.isEmpty())label+=" · "+receiptBot;
            label+=" · 已收 "+receivedCount+"/"+expected.values().stream().mapToLong(Long::longValue).sum();
        }
        return label+(waiting?" · 等待云仓响应":"");
    }
    public boolean pending(){return submitted;}
    public Map<String,Long> pendingOrder(){return Map.copyOf(order);}
    public JsonObject checkpoint() {
        var json=new Gson().toJsonTree(Map.of("owner",owner,"order",order,"expected",ids(expected),"baseline",before==null?Map.of():ids(before),
            "submitted",submitted,"started",started,"stage",stage,"receiptBot",receiptBot,"partialBatches",partialBatches,"fatal",fatal)).getAsJsonObject();
        return json;
    }
    public static GhastSupply recover(JsonObject saved) {
        var supply=new GhastSupply(Map.of(),false);
        if(!supply.owner.equals(HubCloudApi.text(saved,"owner","")))throw new IllegalStateException("未决订单的仓库与当前选择不一致");
        saved.getAsJsonObject("order").entrySet().forEach(e->supply.order.put(e.getKey(),e.getValue().getAsLong()));
        saved.getAsJsonObject("expected").entrySet().forEach(e->supply.expected.put(item(e.getKey()),e.getValue().getAsLong()));
        supply.before=new LinkedHashMap<>();
        saved.getAsJsonObject("baseline").entrySet().forEach(e->supply.before.put(item(e.getKey()),e.getValue().getAsLong()));
        supply.started=HubCloudApi.number(saved,"started",System.currentTimeMillis());
        supply.receiptBot=HubCloudApi.text(saved,"receiptBot","");
        if(saved.has("partialBatches")) {
            try{supply.partialBatches=saved.get("partialBatches").getAsBigDecimal().intValueExact();}
            catch(RuntimeException invalid){throw new IllegalStateException("原单无实收次数记录无效",invalid);}
            if(supply.partialBatches<0 || supply.partialBatches>3)throw new IllegalStateException("原单无实收次数超出范围");
        }
        if(saved.has("fatal")) {
            if(!saved.get("fatal").isJsonPrimitive() || !saved.getAsJsonPrimitive("fatal").isString())throw new IllegalStateException("原单失败回执记录无效");
            supply.fatal=saved.get("fatal").getAsString();
        }
        supply.submitted=supply.delivery=true;
        supply.stage=HubCloudApi.text(saved,"stage","uncertain").equals("receive")?"receive":"uncertain";
        return supply;
    }
    public void message(String raw) {
        if(!submitted || !receiptBot.matches("[A-Za-z0-9_]{3,16}"))return;
        var pattern=java.util.regex.Pattern.compile("^(?:\\[\\d{2}:\\d{2}:\\d{2}\\]\\s*)?\\["+
            java.util.regex.Pattern.quote(receiptBot)+"\\s*➥\\s*"+java.util.regex.Pattern.quote(cloud.selfName())+"\\]\\s+(操作失败：.+)$",
            java.util.regex.Pattern.CASE_INSENSITIVE);
        var match=pattern.matcher(raw);if(!match.matches())return;
        fatal=match.group(1);
        GhastBuilder.record("delivery_failed",Map.of("bot",receiptBot,"reason",fatal,"requestedAt",started,"order",order));
    }
    private void request(String route,JsonObject body,java.util.function.Consumer<JsonObject> result) {
        if(waiting)return;
        if(route.startsWith("/api/inventory?")) {
            body=GhastStock.request(demand,cloud);
            if(body.getAsJsonArray("items").isEmpty()) {
                var empty=new JsonObject();empty.add("items",new JsonArray());result.accept(empty);return;
            }
            route="/api/action/withdraw/plan";
        }
        waiting=true;retryUntil=0;retryReason="";
        cloud.buildingRequest(route,body,r -> {
            waiting=false;
            cloud.watch(false);
            try {
                if(r.has("active") && r.get("active").isJsonObject()) {
                    var active=r.getAsJsonObject("active");
                    if(cloud.selfName().equalsIgnoreCase(HubCloudApi.text(active,"targetUsername",HubCloudApi.text(active,"username","")))) {
                        receiptBot=HubCloudApi.text(active,"botName","");
                        taskPhase=HubCloudApi.text(active,"phase","");taskMessage=HubCloudApi.text(active,"message","");
                    }
                }
                if(stage.equals("stock") || stage.equals("craftStock")) {
                    GhastBuilder.record("stock_quote",Map.of("plan",r));
                    r=GhastStock.snapshot(r,cloud);
                }
                result.accept(r);
            }catch(RuntimeException problem){fatal=FlightClient.message(problem);}
        },failure -> { waiting=false;error=failure; });
    }
    private String stockRoute(){return "/api/inventory?owner="+URLEncoder.encode(owner,StandardCharsets.UTF_8);}
    private JsonObject body() {
        JsonObject b=new JsonObject();b.addProperty("ownerUuid",owner);b.addProperty("targetUsername",cloud.selfName());
        var items=new JsonArray();order.forEach((key,n)->{var row=new JsonObject();row.addProperty("itemKey",key);row.addProperty("amount",n);items.add(row);});b.add("items",items);return b;
    }
    public void tick() {
        if(ready)return;
        long now=System.currentTimeMillis();
        if(!fatal.isEmpty())throw new IllegalStateException(fatal);
        if(partialBatches>=3)throw new IllegalStateException("连续三次无实物到账，需要先核对原单，尚未重新取货");
        if(!cloud.loggedIn() || !owner.equals(cloud.owner()) || !owner.equals(cloud.defaultOwner()))throw new IllegalStateException("云仓登录或默认仓库已变化");
        if(!GhastBuilder.onBack())throw new IllegalStateException("补货必须站在本任务乐魂背顶");
        if(waiting || now<next || cloud.busy())return;
        if(!error.isEmpty()) {
            String reason=error;error="";
            GhastBuilder.record("cloud_error",Map.of("stage",stage,"reason",reason,"submitted",submitted));
            if(submitted){stage="uncertain";next=now+15000;}
            else if(stage.equals("craft"))throw new IllegalStateException("无法合成 "+craftItem+" · "+reason);
            else {next=now+5000;if(!stage.equals("checkTasks") && !stage.equals("craftReconcile"))stage="stock";}
            retryUntil=next;retryReason=reason.length()>64?reason.substring(0,64)+"…":reason;
            GhastBuilder.warning(status());
            return;
        }
        switch(stage) {
            case "checkTasks" -> request("/api/me",null,r -> {
                if(r.has("active") && r.get("active").isJsonObject()) {
                    GhastBuilder.record("preflight_waiting_task",Map.of("active",r.get("active")));
                    next=System.currentTimeMillis()+3000;
                }else stage="stock";
            });
            case "stock" -> request(stockRoute(),null,r -> {
                stock=r;stage="check";GhastBuilder.record("stock_read",Map.of("itemTypes",HubCloudApi.array(r,"items").size(),"owner",owner));
            });
            case "check" -> checkStock();
            case "craft" -> {
                String status=cloud.status();
                if(cloud.craftPending().isEmpty() && status.startsWith("云仓请求失败") && cloud.replies().hashCode()==craftRevision) {
                    GhastBuilder.record("craft_validation_retry",Map.of("item",craftItem,"reason",status));
                    stage="stock";next=now+5000;return;
                }
                if(cloud.replies().hashCode()!=craftRevision)for(String reply:cloud.replies()) {
                    if(reply.equals(craftReceiptHead))break;
                    if(reply.startsWith("无法合成") || reply.startsWith("仓库内原料不足") || reply.startsWith("合成功能未启用") || reply.startsWith("操作失败")) {
                        craftFailure(reply);return;
                    }
                }
                if(status.startsWith("无法合成")||status.startsWith("仓库内原料不足")||status.startsWith("合成功能未启用")||status.startsWith("操作失败")) {
                    craftFailure(status);return;
                }
                if(!cloud.craftPending().isEmpty()) { next=now+1000;return; }
                // Receipt is followed by a fresh inventory query. Never infer completion from a chat message alone.
                stage="craftStock";
            }
            case "craftStock" -> request(stockRoute(),null,r -> {
                stock=r;
                long amount=stockCounts().getOrDefault(item(craftItem),0L);
                GhastBuilder.record("craft_stock_confirmed",Map.of("item",craftItem,"before",craftBefore,"after",amount));
                if(amount<=craftBefore)throw new IllegalStateException("合成后成品尚未入账 "+craftItem);
                craftRetries=0;
                stage="check";
            });
            case "craftReconcile" -> {
                if(now-recoveryStarted>300000)throw new IllegalStateException("原合成任务五分钟内未结清，已停止重试 · "+craftItem);
                request("/api/me",null,r -> {
                    if(r.has("active") && r.get("active").isJsonObject()){next=System.currentTimeMillis()+3000;return;}
                    craftRetries++;
                    GhastBuilder.record("craft_retry_reconciled",Map.of("item",craftItem,"retry",craftRetries,"reply",recoveryReceipt));
                    stage="stock";next=System.currentTimeMillis()+1000;
                });
            }
            case "allocate" -> allocate();
            case "quote" -> request("/api/action/withdraw/plan",body(),r -> {
                GhastBuilder.record("withdraw_quote",Map.of("batch",serial,"order",order,"plan",r));
                if(!HubCloudApi.array(r,"shortages").isEmpty() || !HubCloudApi.array(r,"shortage").isEmpty())
                    throw new IllegalStateException("云仓在补货前出现缺货 "+r.get("shortage"));
                stage="submit";
            });
            case "submit" -> {
                receivedCount=0;receiptBot="";taskPhase=taskMessage="";
                before=GhastInventory.counts(true);started=changed=now;submitted=true;delivery=true;
                GhastBuilder.record("withdraw_intent",Map.of("batch",serial,"order",order,"expected",ids(expected),"baseline",ids(before)));
                GhastBuilder.persistIntent();
                request("/api/action/withdraw",body(),r -> {
                    GhastBuilder.record("withdraw_accepted",Map.of("batch",serial,"response",r));stage="receive";next=System.currentTimeMillis()+1000;
                });
            }
            case "receive" -> receive(now);
            case "uncertain" -> {
                var actual=GhastInventory.counts(true);
                if(expected.entrySet().stream().allMatch(e->actual.getOrDefault(e.getKey(),0L)>=before.getOrDefault(e.getKey(),0L)+e.getValue())) {
                    stage="receive";return;
                }
                request("/api/me",null,r -> {
                    if(r.has("active") && r.get("active").isJsonObject())stage="receive";
                    else fatal="订单响应不明确，保留原单等待核对，尚未补发";
                });
            }
            default -> throw new IllegalStateException("未知补货阶段 "+stage);
        }
    }
    private void craftFailure(String receipt) {
        GhastBuilder.record("craft_rejected",Map.of("item",craftItem,"reply",receipt,"retries",craftRetries));
        if(!GhastRecovery.retryCraft(receipt,craftRetries))throw new IllegalStateException("材料不足或无法合成 · "+receipt);
        recoveryReceipt=receipt;recoveryStarted=System.currentTimeMillis();stage="craftReconcile";next=recoveryStarted+3000;
        GhastBuilder.record("craft_recovery_wait",Map.of("item",craftItem,"reply",receipt));
    }
    private void checkStock() {
        if(!cloud.craftPending().isEmpty()){next=System.currentTimeMillis()+1000;return;}
        var have=GhastInventory.counts(true);var available=stockCounts();
        if(!GhastQuote.current(HubCloudApi.array(stock,"quotedRequests"),ids(demand),ids(have))) {
            GhastBuilder.record("stock_quote_expired",Map.of("quotedRequests",HubCloudApi.array(stock,"quotedRequests"),
                "demand",ids(demand),"inventory",ids(have)));
            stage="stock";next=System.currentTimeMillis()+500;return;
        }
        for(var e:demand.entrySet()) {
            long missing=e.getValue()-have.getOrDefault(e.getKey(),0L)-available.getOrDefault(e.getKey(),0L);
            if(missing<=0)continue;
            craftItem=BuiltInRegistries.ITEM.getKey(e.getKey()).toString();craftBefore=available.getOrDefault(e.getKey(),0L);
            GhastBuilder.record("craft_intent",Map.of("item",craftItem,"amount",missing,"required",e.getValue(),"stock",craftBefore));
            craftRevision=cloud.replies().hashCode();
            craftReceiptHead=cloud.replies().isEmpty()?"":cloud.replies().getFirst();
            cloud.craft(craftItem,missing);stage="craft";next=System.currentTimeMillis()+1000;return;
        }
        GhastBuilder.record("materials_sufficient",Map.of("required",ids(demand),"available",ids(available)));
        if(preflight)ready=true;
        else stage="allocate";
    }
    private Map<Item,Long> stockCounts() {
        Map<Item,Long> result=new LinkedHashMap<>();
        for(var el:HubCloudApi.array(stock,"items")) {
            var row=el.getAsJsonObject();long n=HubCloudApi.number(row,"available",HubCloudApi.number(row,"amount",0));
            var id=item(HubCloudApi.text(row,"itemId","minecraft:air"));
            if(!GhastInventory.box(new ItemStack(id)) && plain(row))result.merge(id,n,Long::sum);
            for(var child:HubCloudApi.array(row,"shulkerContents")) {
                var inner=child.getAsJsonObject();var type=item(HubCloudApi.text(inner,"itemId","minecraft:air"));
                if(plain(inner))result.merge(type,Math.multiplyExact(n,HubCloudApi.number(inner,"amount",0)),Long::sum);
            }
        }
        return result;
    }
    private void allocate() {
        var have=GhastInventory.counts(true);
        Map<Item,Long> need=new LinkedHashMap<>();
        demand.forEach((type,n)->{long gap=n-have.getOrDefault(type,0L);if(gap>0)need.put(type,gap);});
        if(need.isEmpty()){ready=true;return;}
        int free=GhastInventory.emptySlots()-3;
        if(free<=0)throw new IllegalStateException("收货空间不足，需要整理余料或空盒");
        expected.clear();order.clear();serial++;
        // Exact whole-box fingerprints make packaging deterministic and avoid loose pickup overflow.
        var rows=HubCloudApi.array(stock,"items");
        for(var el:rows) {
            var row=el.getAsJsonObject();var type=item(HubCloudApi.text(row,"itemId","minecraft:air"));
            if(!GhastInventory.box(new ItemStack(type)))continue;
            long count=HubCloudApi.number(row,"available",HubCloudApi.number(row,"amount",0));
            Map<Item,Long> contents=new LinkedHashMap<>();
            for(var child:HubCloudApi.array(row,"shulkerContents")) {
                var x=child.getAsJsonObject();long n=HubCloudApi.number(x,"amount",0);
                if(n>0 && plain(x))contents.merge(item(HubCloudApi.text(x,"itemId","minecraft:air")),n,Long::sum);
            }
            if(contents.isEmpty())continue;
            long useful=0,total=0;
            for(var c:contents.entrySet()){total+=c.getValue();useful+=Math.min(c.getValue(),need.getOrDefault(c.getKey(),0L));}
            if(useful<Math.min(256,total) || useful*4<total*3)continue;
            int boxes=(int)Math.min(Math.min(count,free),1);
            if(contents.size()==1) {
                var c=contents.entrySet().iterator().next();
                boxes=(int)Math.min(Math.min(count,free),need.getOrDefault(c.getKey(),0L)/c.getValue());
            }
            if(boxes<1)continue;
            order.merge(HubCloudApi.text(row,"itemKey",""),(long)boxes,Long::sum);free-=boxes;
            for(var c:contents.entrySet()){long n=c.getValue()*boxes;expected.merge(c.getKey(),n,Long::sum);need.computeIfPresent(c.getKey(),(k,v)->Math.max(0,v-n));}
        }
        // Small finishing items are allocated before the remaining bulk loose stacks.
        var sorted=new ArrayList<>(need.entrySet());sorted.sort(Map.Entry.comparingByValue());
        for(var e:sorted) {
            if(e.getValue()<=0 || free<=0)continue;
            var candidates=new ArrayList<JsonObject>();
            for(var el:rows) {
                var row=el.getAsJsonObject();
                if(item(HubCloudApi.text(row,"itemId","minecraft:air"))==e.getKey() && plain(row))candidates.add(row);
            }
            long gap=e.getValue();
            for(var row:candidates) {
                long available=HubCloudApi.number(row,"available",HubCloudApi.number(row,"amount",0));
                int max=new ItemStack(e.getKey()).getMaxStackSize();
                long take=Math.min(gap,Math.min(available,(long)free*max));
                if(take<=0)continue;
                order.merge(HubCloudApi.text(row,"itemKey",""),take,Long::sum);expected.merge(e.getKey(),take,Long::sum);
                free-=(int)Math.ceilDiv(take,(long)max);gap-=take;
                if(gap==0 || free==0)break;
            }
        }
        if(order.isEmpty())throw new IllegalStateException("本批建材无法从散料或可用原盒分配 "+ids(need));
        GhastBuilder.record("batch_planned",Map.of("batch",serial,"order",order,"contents",ids(expected),"freeAfter",free));
        stage="quote";
    }
    private void receive(long now) {
        var actual=GhastInventory.counts(true);
        receivedCount=expected.entrySet().stream().mapToLong(e->Math.min(e.getValue(),Math.max(0,
            actual.getOrDefault(e.getKey(),0L)-before.getOrDefault(e.getKey(),0L)))).sum();
        if(!actual.equals(before))changed=now;
        boolean complete=expected.entrySet().stream().allMatch(e->actual.getOrDefault(e.getKey(),0L)>=before.getOrDefault(e.getKey(),0L)+e.getValue());
        if(complete && receivedAt==0){receivedAt=now;GhastBuilder.record("delivery_materials_observed",Map.of("expected",ids(expected),"actual",ids(actual),"elapsedMs",now-started));}
        if(complete && now-receivedAt<1000){next=receivedAt+1000;return;}
        if(complete && now-receivedAt>=1000) {
            request("/api/me",null,r -> {
                if(!r.has("active") || r.get("active").isJsonNull()) {
                    submitted=delivery=false;ready=true;
                    GhastBuilder.record("delivery_verified",Map.of("batch",serial,"requestedAt",started,"elapsedMs",System.currentTimeMillis()-started,"inventory",GhastInventory.snapshot()));
                } else next=System.currentTimeMillis()+3000;
            });return;
        }
        if(now-started>15000)request("/api/me",null,r -> {
            boolean idle=!r.has("active") || r.get("active").isJsonNull();
            if(idle && now-started>30000) {
                actual.clear();actual.putAll(GhastInventory.counts(true));
                var diff=new LinkedHashMap<Item,Long>();expected.forEach((type,n)->diff.put(type,Math.max(0,before.getOrDefault(type,0L)+n-actual.getOrDefault(type,0L))));
                boolean missing=false;
                for(long count:diff.values())if(count>0){missing=true;break;}
                if(!missing) {
                    submitted=delivery=false;ready=true;
                    GhastBuilder.record("delivery_verified",Map.of("batch",serial,"requestedAt",started,"elapsedMs",System.currentTimeMillis()-started,"inventory",GhastInventory.snapshot()));
                    return;
                }
                GhastBuilder.record("partial_delivery_closed",Map.of("batch",serial,"missing",ids(diff),"actual",ids(actual)));
                boolean progressed=expected.keySet().stream().anyMatch(i->actual.getOrDefault(i,0L)>before.getOrDefault(i,0L));
                partialBatches=progressed?0:partialBatches+1;
                if(partialBatches>=3)throw new IllegalStateException("连续三次无实物到账，需要核对云仓流水 "+ids(diff));
                submitted=delivery=false;stage="stock";receivedAt=0;
            } else {next=System.currentTimeMillis()+15000;if(now-started>300000)error="机器人交货超过五分钟";}
        });
    }
    private static Item item(String id){return BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id));}
    private static boolean plain(JsonObject row) {
        if(!HubCloudApi.array(row,"shulkerContents").isEmpty())return false;
        String id=HubCloudApi.text(row,"itemId","minecraft:air"),key=HubCloudApi.text(row,"itemKey","");
        var type=item(id);
        var view=new HubWarehouse.Item(key,id,"","",0,0,row);
        return ItemStack.isSameItemSameComponents(new ItemStack(type),WarehouseItemInfo.get(view).icon());
    }
    public static Map<String,Long> ids(Map<Item,Long> counts) {
        var ids=new LinkedHashMap<String,Long>();counts.forEach((i,n)->ids.put(BuiltInRegistries.ITEM.getKey(i).toString(),n));return ids;
    }
}
