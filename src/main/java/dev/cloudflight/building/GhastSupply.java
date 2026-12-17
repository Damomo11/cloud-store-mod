package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Serialized Hub operations. No delivery is requested until the bound mount's back is stable. */
public final class GhastSupply {
    private static final long EXECUTION_LIMIT=300_000, QUEUE_LIMIT=1_800_000;
    private final HubWarehouse cloud=FlightClient.instance().warehouse();
    private final String owner=cloud.owner();
    private final Map<Item,Long> demand;
    private final Map<Item,Long> expected=new LinkedHashMap<>();
    private Map<String,Long> order=new LinkedHashMap<>();
    private Map<Item,Long> before;
    private Map<Item,Long> receiptBefore;
    private JsonObject stock;
    private long quotedAt;
    private String loggedOrder="",loggedState="";
    private boolean waiting,ready,preflight=true,delivery,submitted;
    private String stage="stock",error="",fatal="";
    private String receiptBot="",requestId="";
    private boolean trackedRequest;
    private int replayCount;
    private boolean statusNeedsReview;
    private String returnAt="";
    private boolean returnConfirmed;
    private long reviewStarted,fullPickupAt;
    private boolean explicitlyQueued;
    private long executionStarted;
    private Map<Item,Long> requiredNow;
    Set<Item> unavailableBatch;
    private final Map<Item,Long> serverDelivered=new LinkedHashMap<>();
    private boolean hasServerReceipt;
    void essential(Map<Item,Long> required){requiredNow=Map.copyOf(required);}

    private String taskPhase="",taskMessage="";
    private long receivedCount;
    private long retryUntil;
    private String retryReason="";
    private String retryLabel="";
    private int queryRetries,stockRetries;
    private long next,started,receivedAt,firstItemAt,deliveryReceiptAt;
    private final GhastDeliveryWindow deliveryWindow=new GhastDeliveryWindow();
    private Map<Item,Long> lastReceived=Map.of();
    private boolean inventoryComplete,fullWakeIssued;
    private HubDeliveryReply.Kind deliveryKind=HubDeliveryReply.Kind.OTHER;
    private String deliveryMessage="";
    private static final String ZERO_LIMIT="连续三次无实物到账，需要核对云仓流水";
    private boolean observedOrder,zeroReview;
    boolean reserveHand;
    boolean stopAfterReview(){return zeroReview;}
    private int partialBatches,serial,submissions;
    int submissions(){return submissions;}
    private String craftItem="";
    private String craftRequestId="";
    private long craftSequence,craftStockStarted;
    private long craftBefore;
    private int craftRetries;
    private long recoveryStarted;
    private String recoveryReceipt="";
    private int emptyBoxTarget;
    private boolean originalOnly,looseOnly;
    private boolean legacyPartialConfirmed;
    BuildReturns returns;
    BuildReturnTransfer transfer;
    String returnIssue="";
    boolean returnOnly(){return transfer!=null&&transfer.standalone;}
    private boolean noReturnSent(){return transfer==null||!returnOnly()&&transfer.sent.isEmpty()&&returnIssue.isEmpty();}
    static GhastSupply deposit(BuildReturns ledger,Map<Item,Long> items){
        var supply=direct(Map.of(),false);supply.returns=ledger;
        supply.transfer=new BuildReturnTransfer(items,true);supply.stage="returnCheck";return supply;
    }

    public GhastSupply(Map<Item,Long> demand,boolean preflight) {
        this.demand=new LinkedHashMap<>(demand);this.preflight=preflight;
        if(preflight)stage="checkTasks";
    }
    boolean preflight(){return preflight && !pending();}
    public static GhastSupply direct(Map<Item,Long> demand,boolean preflight){
        var supply=new GhastSupply(demand,preflight);supply.looseOnly=true;return supply;
    }
    private Map<Item,Long> carried(){return GhastInventory.counts(!looseOnly);}
    public static GhastSupply emptyBoxes(int amount){
        if(amount<1||amount>4)throw new IllegalArgumentException("每次最多预备4个空盒");
        var supply=new GhastSupply(Map.of(),false);supply.emptyBoxTarget=amount;supply.stage="emptyStock";return supply;
    }
    public boolean ready(){return ready;}
    public boolean delivery(){return delivery;}
    public String stage(){return stage;}
    public String step(){return stage+(BuildTime.now()<retryUntil?"|retry":stage.equals("receive")?"|"+(receivedAt!=0?"close":taskPhase):"");}
    public String activity(){return switch(stage){
        case "craft","craftStock" -> "craft";
        case "craftReconcile","uncertain","returnHistory","requote","replay" -> "reconcile";
        case "receive" -> "delivery";
        case "checkTasks" -> "queue";
        default -> "supply";
    };}
    public String activityProgress(){
        return new Gson().toJson(List.of(stage,craftItem,craftRequestId,cloud.constructionTaskProgress(),
            taskPhase,receivedCount,deliveryKind.name(),hasServerReceipt,craftBefore));
    }
    public String status() {
        if(transfer!=null&&submitted&&!hasServerReceipt&&!statusNeedsReview)return transfer.activity();
        long delay=retryUntil-BuildTime.now();
        if(delay>0)return (retryLabel.isEmpty()?"上次请求失败":retryLabel)+" · "+Math.ceilDiv(delay,1000)+" 秒后"+(submitted?"核对原单":"重试查询")+" · "+retryReason;
        String label=switch(stage) {
            case "returnCheck" -> "核对机器人回存能力与本人任务";
            case "checkTasks" -> "等待前一云仓任务结束";
            case "stock" -> "查询云仓库存";
            case "emptyStock" -> "查询可用普通空盒";
            case "check" -> "核对随身材料与云仓库存";
            case "craft" -> cloud.activeTaskMessage().isEmpty()?"等待机器人合成":cloud.activeTaskMessage();
            case "craftStock" -> "确认合成成品已入库";
            case "craftReconcile" -> "核对上一笔合成，等待安全重试";
            case "allocate" -> looseOnly?"按路线与实际空位分配散装材料":"按收货空间分配散料与整盒";
            case "quote" -> "再次核对本批库存";
            case "submit" -> "保存并提交本批取货单";
            case "requote","replay" -> "核对原单重提前的实收状态";
            case "receive" -> failedWithdrawalForReview()?"机器人取货失败，核对任务结束状态与实际到账":!inventoryComplete && confirmedPastPickup()?"历史记录已核实全数到账，等待原单结束":receivedAt!=0?"实物已收齐，等待原单结束":deliveryKind==HubDeliveryReply.Kind.SENT?"机器人已发送，等待实物入包":deliveryKind==HubDeliveryReply.Kind.PARTIAL?"机器人报告部分交付，核对实物":deliveryKind==HubDeliveryReply.Kind.UNAVAILABLE?"机器人报告未取到，核对原单":deliveryWindow.idleAt()>0?"机器人任务已结束，等待实物核对":taskMessage.isEmpty()?"等待机器人送货":taskMessage;
            case "returnHistory" -> "确认本批材料已退回云仓";
            case "uncertain" -> returnConfirmed?"材料已回库，等待背包稳定":statusNeedsReview?"等待云仓确认上次补货，未重复取货":"自动检查上次补货";
            default -> "核对补货状态";
        };
        if(explicitlyQueued && submitted && (stage.equals("uncertain")||stage.equals("receive")))label="云仓排队等待中…";
        if(stage.equals("craft") && !craftItem.isEmpty())label+=" · "+new ItemStack(item(craftItem)).getHoverName().getString();
        if(stage.equals("receive")) {
            if(!receiptBot.isEmpty())label+=" · "+receiptBot;
            long total=expected.values().stream().mapToLong(Long::longValue).sum();
            label+=" · 已收 "+(confirmedPastPickup()?total:receivedCount)+"/"+total;
        }
        return label+(waiting?" · 等待云仓响应":"");
    }
    public boolean pending(){return submitted;}
    public Map<String,Long> pendingOrder(){return Map.copyOf(order);}
    public JsonObject checkpoint() {
        var json=new Gson().toJsonTree(Map.of("owner",owner,"order",order,"expected",ids(expected),"baseline",before==null?Map.of():ids(before),
            "submitted",submitted,"started",started,"stage",stage,"receiptBot",receiptBot,"partialBatches",partialBatches,"fatal",fatal)).getAsJsonObject();
        if(fullPickupAt>0)json.addProperty("fullPickupAt",fullPickupAt);
        json.addProperty("deliveryKind",deliveryKind.name());json.addProperty("deliveryMessage",deliveryMessage);json.addProperty("deliveryReceiptAt",deliveryReceiptAt);json.addProperty("firstItemAt",firstItemAt);
        json.addProperty("emptyBoxTarget",emptyBoxTarget);json.addProperty("looseOnly",looseOnly);
        json.addProperty("requestId",requestId);json.addProperty("trackedRequest",trackedRequest);json.addProperty("statusNeedsReview",statusNeedsReview);json.addProperty("replayCount",replayCount);
        json.addProperty("observedOrder",observedOrder||explicitlyQueued||executionStarted>0||firstItemAt>0||receivedCount>0);
        json.add("verifiedDelta",new Gson().toJsonTree(ids(lastReceived)));json.addProperty("waitReason",status());
        if(hasServerReceipt)json.add("serverDelivered",new Gson().toJsonTree(ids(serverDelivered)));
        if(transfer!=null){
            json.add("returnTransfer",transfer.save());
            if(!returnIssue.isEmpty())json.addProperty("returnIssue",returnIssue);
        }
        if(looseOnly)json.add("receiptBaseline",new Gson().toJsonTree(receiptBefore==null?Map.of():ids(receiptBefore)));
        return json;
    }
    public static GhastSupply recover(JsonObject saved) {
        var supply=new GhastSupply(Map.of(),false);
        if(!supply.owner.equals(HubCloudApi.text(saved,"owner","")))throw new IllegalStateException("未决订单的仓库与当前选择不一致");
        saved.getAsJsonObject("order").entrySet().forEach(e->supply.order.put(e.getKey(),e.getValue().getAsLong()));
        saved.getAsJsonObject("expected").entrySet().forEach(e->supply.expected.put(item(e.getKey()),e.getValue().getAsLong()));
        supply.before=new LinkedHashMap<>();
        saved.getAsJsonObject("baseline").entrySet().forEach(e->supply.before.put(item(e.getKey()),e.getValue().getAsLong()));
        supply.started=HubCloudApi.number(saved,"started",BuildTime.now());
        long pickup=HubCloudApi.number(saved,"fullPickupAt",0);
        if(pickup>=supply.started && pickup<=BuildTime.now())supply.fullPickupAt=pickup;
        supply.receiptBot=HubCloudApi.text(saved,"receiptBot","");
        supply.requestId=HubCloudApi.text(saved,"requestId","");supply.trackedRequest=HubCloudApi.flag(saved,"trackedRequest");
        if(supply.trackedRequest&&!supply.requestId.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))throw new IllegalStateException("原取货单编号无效");
        supply.statusNeedsReview=HubCloudApi.flag(saved,"statusNeedsReview");
        supply.replayCount=(int)Math.clamp(HubCloudApi.number(saved,"replayCount",0),0,1);
        if(saved.has("serverDelivered")){supply.hasServerReceipt=true;saved.getAsJsonObject("serverDelivered").entrySet().forEach(e->supply.serverDelivered.put(item(e.getKey()),e.getValue().getAsLong()));}
        if(saved.has("deliveryKind"))try{supply.deliveryKind=HubDeliveryReply.Kind.valueOf(saved.get("deliveryKind").getAsString());}catch(RuntimeException invalid){throw new IllegalStateException("原单交货回执类型无效",invalid);}
        supply.deliveryMessage=HubCloudApi.text(saved,"deliveryMessage","");supply.deliveryReceiptAt=HubCloudApi.number(saved,"deliveryReceiptAt",0);supply.firstItemAt=HubCloudApi.number(saved,"firstItemAt",0);
        boolean pickedUp=saved.has("verifiedDelta")&&saved.getAsJsonObject("verifiedDelta").entrySet().stream().anyMatch(e->e.getValue().getAsLong()>0);
        supply.observedOrder=HubCloudApi.flag(saved,"observedOrder")||pickedUp;
        if(pickedUp&&supply.firstItemAt==0)supply.firstItemAt=Math.max(1,supply.started);
        if(saved.has("partialBatches")) {
            try{supply.partialBatches=saved.get("partialBatches").getAsBigDecimal().intValueExact();}
            catch(RuntimeException invalid){throw new IllegalStateException("原单无实收次数记录无效",invalid);}
            if(supply.partialBatches<0 || supply.partialBatches>3)throw new IllegalStateException("原单无实收次数超出范围");
        }
        if(saved.has("fatal")) {
            if(!saved.get("fatal").isJsonPrimitive() || !saved.getAsJsonPrimitive("fatal").isString())throw new IllegalStateException("原单失败回执记录无效");
            supply.fatal=saved.get("fatal").getAsString();
        }
        if(saved.has("looseOnly")){
            if(!saved.get("looseOnly").isJsonPrimitive() || !saved.getAsJsonPrimitive("looseOnly").isBoolean())throw new IllegalStateException("原单交付方式无效");
            supply.looseOnly=saved.get("looseOnly").getAsBoolean();
        }
        if(supply.looseOnly){
            if(!saved.has("receiptBaseline") || !saved.get("receiptBaseline").isJsonObject())throw new IllegalStateException("原散装取货单缺少随身总量基线，请保留原单核对");
            supply.receiptBefore=new LinkedHashMap<>();
            saved.getAsJsonObject("receiptBaseline").entrySet().forEach(e->{
                long n=e.getValue().getAsBigDecimal().longValueExact();if(n<0)throw new IllegalStateException("原单随身总量基线无效");
                supply.receiptBefore.put(item(e.getKey()),n);
            });
            if(supply.before.entrySet().stream().anyMatch(e->supply.receiptBefore.getOrDefault(e.getKey(),0L)<e.getValue()))throw new IllegalStateException("原单随身总量少于散装基线，请保留原单核对");
        }
        supply.submitted=supply.delivery=true;
        if(saved.has("returnTransfer")){
            supply.transfer=BuildReturnTransfer.restore(saved.getAsJsonObject("returnTransfer"));
            supply.returnIssue=HubCloudApi.text(saved,"returnIssue","");
            if(!supply.trackedRequest || supply.returnOnly()!=supply.expected.isEmpty())throw new IllegalStateException("回存原单与取货记录不一致");
        }
        supply.originalOnly=true;
        try{supply.emptyBoxTarget=saved.has("emptyBoxTarget")?saved.get("emptyBoxTarget").getAsBigDecimal().intValueExact():0;}
        catch(RuntimeException invalid){throw new IllegalStateException("原单空盒计划无效",invalid);}
        if(supply.emptyBoxTarget<0||supply.emptyBoxTarget>4)throw new IllegalStateException("原单空盒计划无效");
        supply.stage=HubCloudApi.text(saved,"stage","uncertain").equals("receive")?"receive":"uncertain";
        supply.resumeOriginal();return supply;
    }
    void restorePickup(BuildProjectData.Project project,java.nio.file.Path root){
        if(fullPickupAt==0 && submitted && looseOnly && !requestId.isEmpty() && (trackedRequest || deliveryKind==HubDeliveryReply.Kind.SENT))
            fullPickupAt=GhastBuildJournal.previousFullPickup(project,root,checkpoint());
    }
    void observePausedPickup(){
        if(!submitted || fullPickupAt>0)return;
        long now=BuildTime.now();
        if(GhastBuilder.onBack() && cloud.loggedIn() && owner.equals(cloud.owner()) && owner.equals(cloud.defaultOwner()))observeDelivery(now);
        else deliveryWindow.inventory(now,false,false);
    }
    private boolean confirmedPastPickup(){
        return originalOnly && !expected.isEmpty() && fullPickupAt>=started && fullPickupAt>0 && deliveryKind!=HubDeliveryReply.Kind.FAILED
            && (trackedRequest?hasServerReceipt && expected.equals(serverDelivered):deliveryKind==HubDeliveryReply.Kind.SENT);
    }
    void resumeOriginal(){
        if(!submitted)return;
        if(transfer!=null)transfer.seal();
        originalOnly=true;reviewStarted=BuildTime.now();
        observedOrder|=explicitlyQueued||executionStarted>0;
        zeroReview=partialBatches>=3;
        if(zeroReview && fatal.startsWith(ZERO_LIMIT))fatal="";
        if(stage.equals("replay")||stage.equals("requote")||stage.equals("returnHistory"))stage="uncertain";
        returnAt="";returnConfirmed=false;
        explicitlyQueued=false;executionStarted=0;
        error="";retryUntil=0;retryReason=retryLabel="";queryRetries=0;next=0;deliveryWindow.reset();
        // An observed order cannot replay. A failure notice permits another
        // status lookup on resume, never settlement without the server receipt.
        boolean queryFailedOrder=trackedRequest&&observedOrder&&noReturnSent()&&!hasServerReceipt
            &&deliveryKind==HubDeliveryReply.Kind.FAILED&&HubDeliveryReply.kind(deliveryMessage)==HubDeliveryReply.Kind.FAILED
            &&(fatal.equals(deliveryMessage)||statusNeedsReview&&(fatal.equals(pendingReviewMessage())||fatal.startsWith(pendingReviewMessage()+" · ")));
        if(queryFailedOrder||(statusNeedsReview&&deliveryKind!=HubDeliveryReply.Kind.FAILED)||reviewableFailure(fatal)||failedWithdrawalForReview()&&fatal.equals(deliveryMessage)){
            fatal="";statusNeedsReview=false;stage=trackedRequest&&!hasServerReceipt?"uncertain":"receive";
        }
    }
    private String pendingReviewMessage(){return "云仓仍在核对交付和回库记录，已保留原取货单，未补发 · "+requestId;}
    private boolean failedWithdrawalForReview(){
        return originalOnly&&!trackedRequest&&deliveryKind==HubDeliveryReply.Kind.FAILED
            &&HubDeliveryReply.kind(deliveryMessage)==HubDeliveryReply.Kind.FAILED;
    }
    private static boolean reviewableFailure(String reason){
        return reason.equals("仓库查无原单且实收或任务状态仍需核对")||reason.startsWith("机器人任务已结束，但实物仍未收齐")||reason.startsWith("原取货单超过五分钟仍未结清")
            ||reason.startsWith("云仓排队超过三十分钟")||reason.equals("订单响应不明确，保留原单等待核对，尚未补发");
    }
    public static boolean canConfirmLegacyPartial(JsonObject saved){
        String reason=HubCloudApi.text(saved,"fatal","");
        return HubCloudApi.flag(saved,"submitted")&&!HubCloudApi.flag(saved,"trackedRequest")
            &&!HubCloudApi.text(saved,"deliveryKind","").equals("FAILED")&&(reason.isEmpty()||reviewableFailure(reason));
    }
    /** Explicit player acknowledgement is needed when an older server cannot return an order receipt. */
    public void confirmLegacyPartial(String originalRequest){
        if(!requestId.equals(originalRequest)||!canConfirmLegacyPartial(checkpoint()))throw new IllegalStateException("原取货单已变化或仍有失败需要核对，请重新打开补货详情");
        resumeOriginal();legacyPartialConfirmed=true;originalOnly=true;stage="receive";next=0;deliveryWindow.reset();
        GhastBuilder.record("legacy_partial_confirmed",Map.of("requestId",requestId,"expected",ids(expected),"lastVerified",ids(lastReceived)));
    }
    public void message(String raw) {
        if(!submitted)return;String reply=HubCraftReply.trustedMessage(raw,cloud.selfName(),List.of(receiptBot,cloud.effectiveBot()));
        var kind=HubDeliveryReply.kind(reply);if(kind==HubDeliveryReply.Kind.OTHER)return;
        deliveryMessage=reply;deliveryReceiptAt=BuildTime.now();deliveryWindow.notice(deliveryReceiptAt);
        if(kind!=HubDeliveryReply.Kind.SENT||deliveryKind==HubDeliveryReply.Kind.OTHER)deliveryKind=kind;
        next=Math.min(next,deliveryReceiptAt+1000);
        if(kind==HubDeliveryReply.Kind.FAILED){
            legacyPartialConfirmed=false;
            // A chat failure can arrive before the server posts the final receipt.
            if(trackedRequest&&noReturnSent()&&!hasServerReceipt&&fatal.isEmpty()){
                stage="uncertain";next=0;
                if(transfer!=null)transfer.seal();
            }else{fatal=reply;statusNeedsReview=false;}
        }
        else if(reviewableFailure(fatal))resumeOriginal();
        GhastBuilder.record(kind==HubDeliveryReply.Kind.FAILED?"delivery_failed":"delivery_report",Map.of("bot",receiptBot,"kind",kind.name(),"message",reply,"requestedAt",started,"order",order,"reportedAt",deliveryReceiptAt));
        GhastBuilder.checkpoint();
    }
    private void request(String route,JsonObject body,java.util.function.Consumer<JsonObject> result) {
        if(waiting)return;
        boolean quotedStock=route.startsWith("/api/inventory?")&&emptyBoxTarget==0;
        boolean pollingCraft=stage.equals("craft")&&route.equals("/api/me");
        if(quotedStock) {
            body=GhastStock.request(demand,cloud,!looseOnly);
            if(body.getAsJsonArray("items").isEmpty()) {
                var empty=new JsonObject();empty.add("items",new JsonArray());result.accept(empty);return;
            }
            route="/api/action/withdraw/plan";
        }
        waiting=true;retryUntil=0;retryReason=retryLabel="";
        cloud.buildingRequest(route,body,r -> {
            waiting=false;
            cloud.watch(false);
            if(pollingCraft&&!stage.equals("craft"))return;
            try {
                if(r.has("active") && r.get("active").isJsonObject()) {
                    var active=r.getAsJsonObject("active");
                    if(cloud.selfName().equalsIgnoreCase(HubCloudApi.text(active,"targetUsername",HubCloudApi.text(active,"username","")))
                            &&(!submitted||!trackedRequest||requestId.equals(HubCloudApi.text(active,"requestId",requestId)))) {
                        String assigned=HubCloudApi.text(active,"botName","");
                        if(!assigned.isBlank())receiptBot=assigned;
                        taskPhase=HubCloudApi.text(active,"phase","");taskMessage=HubCloudApi.text(active,"message","");
                    }
                }
                if(quotedStock) {
                    GhastBuilder.record("stock_quote",Map.of("plan",r));
                    r=GhastStock.snapshot(r,cloud,looseOnly);
                    quotedAt=BuildTime.now();
                }
                result.accept(r);
                queryRetries=0;
            }catch(GhastRecovery.QueryUnavailable problem){error=FlightClient.message(problem);}
            catch(RuntimeException problem){fatal=FlightClient.message(problem);}
        },failure -> {waiting=false;if(!pollingCraft||stage.equals("craft"))error=failure;});
    }
    private String stockRoute(){return "/api/inventory?owner="+URLEncoder.encode(owner,StandardCharsets.UTF_8);}
    private JsonObject body() {
        JsonObject b=new JsonObject();b.addProperty("ownerUuid",owner);b.addProperty("targetUsername",cloud.selfName());
        var items=new JsonArray();order.forEach((key,n)->{var row=new JsonObject();row.addProperty("itemKey",key);row.addProperty("amount",n);if(looseOnly)row.addProperty("looseOnly",true);items.add(row);});b.add("items",items);return b;
    }
    public void tick() {
        if(ready)return;
        long now=BuildTime.now();
        if(partialBatches>=3&&!zeroReview)throw new IllegalStateException("连续三次无实物到账，请继续原工程只读核对，未重新取货");
        if(!cloud.loggedIn() || !owner.equals(cloud.owner()) || !owner.equals(cloud.defaultOwner()))throw new IllegalStateException("云仓登录或默认仓库已变化");
        if(!GhastBuilder.onBack())throw new IllegalStateException("补货必须站在本任务乐魂背顶");
        if(submitted&&(stage.equals("receive")||stage.equals("uncertain")||stage.equals("returnHistory"))){observeDelivery(now);if(inventoryComplete || confirmedPastPickup())stage="receive";}
        if(!fatal.isEmpty()&&!(submitted&&stage.equals("receive")&&inventoryComplete&&(!trackedRequest||hasServerReceipt&&receiptMatches())))throw new IllegalStateException(fatal);
        if(stage.equals("craft")){
            var receipt=cloud.lastCraftNotice();if(receipt.sequence()>craftSequence&&receipt.item().equals(craftItem)&&receipt.owner().equals(owner)){
                if(receipt.kind().error()){craftFailure(receipt.message());return;}
                if(receipt.kind()==HubCraftReply.Kind.SUCCESS){stage="craftStock";craftStockStarted=now;next=now;}
            }
        }
        if(submitted&&transfer!=null&&!originalOnly&&!hasServerReceipt&&inventoryComplete&&error.isEmpty()&&fatal.isEmpty())
            transfer.tick(returns,now);
        if(waiting || now<next || cloud.busy())return;
        if(!error.isEmpty()) {
            String reason=error;error="";
            GhastBuilder.record("cloud_error",Map.of("stage",stage,"reason",reason,"submitted",submitted));
            if(++queryRetries>3){
                String operation=submitted?"核对原取货单 "+requestId:stage.startsWith("craft")?"核对原合成 "+craftItem:stage.equals("checkTasks")?"查询本人云仓任务":"查询云仓库存或取货预览";
                throw new IllegalStateException(operation+"重试三次仍失败 · "+reason);
            }
            next=now+5000L*queryRetries;
            boolean taskQuery=submitted||stage.startsWith("craft")||stage.equals("checkTasks");
            retryLabel=(taskQuery?"原任务查询重试":"库存查询重试")+"（"+queryRetries+"/3）";
            retryUntil=next;retryReason=reason.length()>64?reason.substring(0,64)+"…":reason;
            GhastBuilder.warning(status());
            return;
        }
        if(submitted&&transfer!=null&&!hasServerReceipt&&!stage.equals("returnHistory")&&!stage.equals("requote")&&!stage.equals("replay")){
            lookupOriginal(now);return;
        }
        switch(stage) {
            case "returnCheck" -> request("/api/me",null,r->{
                if(returns==null||!returns.enabled()){ready=true;return;}
                if(HubCloudApi.number(r,"buildReturnVersion",0)<1){returnIssue="当前机器人不支持逐项回存回执，余料保留在背包";ready=true;return;}
                if(!taskIdle(r)){next=BuildTime.now()+1500;return;}
                trackedRequest=true;stage="submit";
            });
            case "emptyStock" -> request(stockRoute(),null,this::allocateEmptyBoxes);
            case "checkTasks" -> request("/api/me",null,r -> {
                if(!taskIdle(r)) {
                    GhastBuilder.record("preflight_waiting_task",Map.of("active",r.get("active")));
                    next=BuildTime.now()+3000;
                }else stage="stock";
            });
            case "stock" -> request(stockRoute(),null,r -> {
                stock=r;stage="check";GhastBuilder.record("stock_read",Map.of("itemTypes",HubCloudApi.array(r,"items").size(),"owner",owner));
            });
            case "check" -> checkStock();
            case "craft" -> {
                if(!cloud.craftPending().isEmpty()) {
                    request("/api/me",null,r->{
                        if(taskIdle(r)){stage="craftStock";craftStockStarted=BuildTime.now();}
                        else next=BuildTime.now()+3000;
                    });
                    return;
                }
                // Receipt is followed by a fresh inventory query. Never infer completion from a chat message alone.
                stage="craftStock";craftStockStarted=now;
            }
            case "craftStock" -> request(stockRoute(),null,r -> {
                stock=r;
                long amount=stockCounts().getOrDefault(item(craftItem),0L);
                GhastBuilder.record("craft_stock_confirmed",Map.of("item",craftItem,"before",craftBefore,"after",amount));
                long required=Math.max(0,demand.getOrDefault(item(craftItem),0L)-carried().getOrDefault(item(craftItem),0L));
                if(amount<required){if(BuildTime.now()-craftStockStarted>30000)throw new IllegalStateException("收到合成回执，但可取成品仍不足；原单保留，未重复合成 · "+craftItem);next=BuildTime.now()+3000;return;}
                closeCraftIntent("stock_verified","新鲜库存预览已覆盖本项需求");cloud.endCraftWait();
                craftRetries=0;
                stage="check";
            });
            case "craftReconcile" -> {
                if(now-recoveryStarted>300000)throw new IllegalStateException("原合成任务五分钟内未结清，已停止重试 · "+craftItem);
                request("/api/me",null,r -> {
                    if(!taskIdle(r)){next=BuildTime.now()+3000;return;}
                    craftRetries++;
                    GhastBuilder.record("craft_retry_reconciled",Map.of("item",craftItem,"retry",craftRetries,"reply",recoveryReceipt));
                    stage="stock";next=BuildTime.now()+1000;
                });
            }
            case "allocate" -> allocate();
            case "quote" -> {
                // A build-store stock response is itself an exact, fingerprinted withdrawal plan.
                var quote=stock==null?null:stock.getAsJsonObject("quote");
                if(looseOnly && emptyBoxTarget==0 && cloud.privateMode() && now>=quotedAt && now-quotedAt<=1500
                        && GhastStock.sameRequest(quote,order))acceptQuote(quote);
                else request("/api/action/withdraw/plan",body(),this::acceptQuote);
            }
            case "submit" -> {
                if(transfer!=null && (returns==null || !returns.enabled())){
                    if(returnOnly()){ready=true;return;}
                    transfer=null;
                }
                reviewStarted=now;statusNeedsReview=false;observedOrder=false;requestId=UUID.randomUUID().toString();replayCount=0;serverDelivered.clear();hasServerReceipt=false;
                returnAt="";returnConfirmed=false;
                explicitlyQueued=false;executionStarted=0;
                receivedCount=fullPickupAt=0;receiptBot="";taskPhase=taskMessage="";
                before=carried();started=now;submitted=true;delivery=true;lastReceived=Map.of();receivedAt=firstItemAt=deliveryReceiptAt=0;fullWakeIssued=false;deliveryKind=HubDeliveryReply.Kind.OTHER;deliveryMessage="";deliveryWindow.reset();
                receiptBefore=looseOnly?GhastInventory.counts(true):before;
                GhastBuilder.record("withdraw_intent",Map.of("batch",serial,"requestId",requestId,"order",order,"expected",ids(expected),"baseline",ids(before)));
                GhastBuilder.persistIntent();submissions++;
                submitOriginal();
            }
            case "receive" -> receive(now);
            case "returnHistory" -> request(HubCloudApi.withdrawalReturns(owner,cloud.selfName()),null,history->{
                returnConfirmed=GhastWithdrawalReview.returned(history,owner,cloud.selfName(),receiptBot,returnAt,order);
                stage="uncertain";next=BuildTime.now()+(returnConfirmed?1000:3000);
            });
            case "requote","replay" -> {
                // Only the active supply tick may dispatch. A late quote after Esc never submits on its own.
                observeDelivery(now);
                if(!canReplay())throw new IllegalStateException("原单执行或实收证据已变化，保留原单，未重新取货");
                if(stage.equals("requote")){
                    request("/api/action/withdraw/plan",body(),quote->{
                        if(!GhastStock.coversOrder(quote,cloud,order)){
                            statusNeedsReview=true;throw new IllegalStateException("原单报价已变化，保留原单，未重新取货");
                        }
                        stage="replay";
                    });
                }else{
                    replayCount++;GhastBuilder.persistIntent();submitOriginal();
                }
            }
            case "uncertain" -> {
                if(inventoryComplete) {
                    stage="receive";return;
                }
                if(trackedRequest){lookupOriginal(now);return;}
                request("/api/me",null,r -> {
                    long checked=BuildTime.now();boolean idle=taskIdle(r);deliveryWindow.task(checked,!idle);
                    if(!idle)checkTaskWait(r,checked);
                    if(!idle||legacyPartialConfirmed||deliveryKind==HubDeliveryReply.Kind.PARTIAL||deliveryKind==HubDeliveryReply.Kind.UNAVAILABLE){stage="receive";next=checked+1000;}
                    else {statusNeedsReview=true;fatal="订单响应不明确，保留原单等待核对，尚未补发";}
                });
            }
            default -> throw new IllegalStateException("未知补货阶段 "+stage);
        }
    }
    private void submitOriginal(){
        var payload=body();if(trackedRequest)payload.addProperty("requestId",requestId);
        stage="uncertain";
        String route=returnOnly()?"/api/action/deposit":transfer!=null?"/api/action/withdraw-deposit":"/api/action/withdraw";
        request(route,payload,r->{
            GhastBuilder.record("withdraw_accepted",Map.of("batch",serial,"requestId",requestId,"response",r));
            long checked=BuildTime.now();
            if(HubCloudApi.hasTaskState(r)&&!taskIdle(r))checkTaskWait(r,checked);
            stage="receive";next=checked+(transfer==null?1000:250);
        });
    }
    private boolean canReplay(){
        return trackedRequest && submitted && !returnOnly() && replayCount==0 && !zeroReview && !observedOrder
            && !explicitlyQueued && executionStarted==0 && firstItemAt==0 && fullPickupAt==0
            && receivedCount==0 && deliveryReceiptAt==0 && !hasServerReceipt;
    }
    private void lookupOriginal(long now){
        var query=new JsonObject();query.addProperty("ownerUuid",owner);query.addProperty("requestId",requestId);
        request("/api/action/withdraw/status",query,r->{
            var result=r.getAsJsonObject("withdrawal");
            if(result==null||!requestId.equals(HubCloudApi.text(result,"requestId","")))throw new IllegalStateException("原取货单编号无法核实");
            String state=HubCloudApi.text(result,"status","");
            if(!requestId.equals(loggedOrder) || !state.equals(loggedState)){
                loggedOrder=requestId;loggedState=state;
                GhastBuilder.record("withdraw_status",Map.of("requestId",requestId,"state",state,
                    "elapsedMs",Math.max(0,BuildTime.now()-started),"physicalComplete",inventoryComplete));
            }
            switch(state){
                case "not_started","not_found" -> {
                    if(returnOnly()&&!observedOrder&&transfer.sent.isEmpty()&&taskIdle(r)){
                        transfer.seal();returnIssue="回存未开始，余料已保留在背包";
                        submitted=delivery=false;ready=true;return;
                    }
                    if(!canReplay()||!taskIdle(r)){
                        statusNeedsReview=true;
                        throw new IllegalStateException("仓库查无原单，存在执行或到账记录、任务未空闲或已达重提上限。请核对原单，未重新取货 · "+requestId);
                    }
                    stage="requote";
                }
                case "queued","running" -> {
                    deliveryWindow.task(BuildTime.now(),true);returnAt="";returnConfirmed=false;
                    if(!observedOrder){observedOrder=true;GhastBuilder.persistIntent();}
                    checkDeliveryWait(now,state.equals("queued"),state.equals("running"));
                    if(transfer!=null){
                        transfer.poll(r,requestId,cloud.selfName(),now,BuildTime.now());
                        stage="receive";next=now+(state.equals("queued")?1500:500);
                    }else{stage="uncertain";next=now+3000;}
                }
                case "needs_review" -> reviewWithdrawal(r,result);
                case "no_delivery","delivered" -> {
                    statusNeedsReview=false;returnConfirmed=false;returnAt="";
                    if(explicitlyQueued){explicitlyQueued=false;executionStarted=now;}
                    hasServerReceipt=false;serverDelivered.clear();
                    var receipt=result.get("receipt");
                    var delivered=receipt!=null && receipt.isJsonObject()?receipt.getAsJsonObject().get("delivered"):null;
                    if(delivered==null || !delivered.isJsonArray()){
                        statusNeedsReview=true;throw new IllegalStateException("原单回执损坏：receipt.delivered 缺失或不是数组，已保留原单 · "+requestId);
                    }
                    if(state.equals("no_delivery")&&!delivered.getAsJsonArray().isEmpty()){
                        statusNeedsReview=true;throw new IllegalStateException("原单标记未交付，但回执含交付明细，已保留原单 · "+requestId);
                    }
                    var verified=new LinkedHashMap<Item,Long>();
                    for(var value:delivered.getAsJsonArray()){
                        var row=value.getAsJsonObject();var id=item(HubCloudApi.text(row,"itemId","minecraft:air"));long n=HubCloudApi.number(row,"amount",-1);
                        if(n<=0 || !expected.containsKey(id))throw new IllegalStateException("原单实物交付明细无效");
                        verified.merge(id,n,Math::addExact);
                    }
                    serverDelivered.putAll(verified);
                    if(transfer!=null){
                        returnIssue=transfer.verify(receipt.getAsJsonObject(),before,carried());
                        GhastBuilder.record("build_return_receipt",Map.of("requestId",requestId,"sent",ids(transfer.sent),"receipt",receipt,"issue",returnIssue));
                    }
                    hasServerReceipt=true;deliveryKind=state.equals("no_delivery")?HubDeliveryReply.Kind.UNAVAILABLE:HubDeliveryReply.Kind.PARTIAL;
                    deliveryMessage="仓库原单回执 "+requestId;stage="receive";next=now+1000;
                    GhastBuilder.persistIntent();
                    // A tracked receipt also carries this account's task snapshot. Only accept an
                    // explicit idle result together with a fresh, stable physical inventory delta.
                    if(state.equals("delivered") && transfer==null && !originalOnly && r.has("ownActive")
                            && r.get("ownActive").isJsonNull() && (!r.has("active") || r.get("active").isJsonNull())){
                        long checked=BuildTime.now();observeDelivery(checked);
                        if(inventoryComplete && deliveryWindow.fullStable(checked) && receiptMatches())finishDelivery(checked);
                    }
                }
                default -> {statusNeedsReview=true;throw new IllegalStateException("原取货单需要现场核对 · "+requestId+" · "+state);}
            }
        });
    }
    private void reviewWithdrawal(JsonObject reply,JsonObject result){
        long now=BuildTime.now();
        statusNeedsReview=true;stage="uncertain";next=now+1500;
        if(!observedOrder){observedOrder=true;GhastBuilder.persistIntent();}
        if(!noReturnSent())throw new IllegalStateException(pendingReviewMessage());
        if(transfer!=null)transfer.seal();
        if(!GhastBuilder.onBack()||!owner.equals(cloud.defaultOwner())){
            deliveryWindow.reset();returnAt="";returnConfirmed=false;return;
        }
        boolean idle=taskIdle(reply);
        deliveryWindow.task(now,!idle);
        observeDelivery(now);
        checkTaskWait(reply,now);
        if(!idle){returnAt="";returnConfirmed=false;return;}
        var outcome=GhastWithdrawalReview.outcome(result);
        boolean noPickup=reply.has("ownActive")&&reply.get("ownActive").isJsonNull()&&!hasServerReceipt
            &&!expected.isEmpty()&&firstItemAt==0&&fullPickupAt==0&&receivedCount==0
            &&(deliveryKind==HubDeliveryReply.Kind.FAILED||deliveryKind==HubDeliveryReply.Kind.OTHER);
        if(!noPickup||outcome!=GhastWithdrawalReview.Outcome.RETURNED){returnAt="";returnConfirmed=false;}
        if(noPickup&&outcome==GhastWithdrawalReview.Outcome.RETURNED){
            String at=HubCloudApi.text(result,"updatedAt","");
            if(!at.equals(returnAt)){returnAt=at;returnConfirmed=false;}
            if(!returnConfirmed&&!at.isBlank()&&!deliveryWindow.unconfirmedTooLong(now)){
                stage="returnHistory";next=now;return;
            }
        }
        if(noPickup&&(outcome==GhastWithdrawalReview.Outcome.UNTOUCHED||outcome==GhastWithdrawalReview.Outcome.RETURNED&&returnConfirmed)){
            if(!deliveryWindow.settled(now))return;
            // Retire this request without crediting any items or replaying its fixed sources.
            GhastBuilder.record("withdrawal_closed_without_delivery",Map.of("requestId",requestId,"outcome",outcome.name(),"batch",serial));
            submitted=delivery=statusNeedsReview=false;transfer=null;fatal="";receivedAt=0;
            if(!zeroReview)zeroReview=++partialBatches>=3;
            stage=emptyBoxTarget>0?"emptyStock":"stock";next=now+1000;
            GhastBuilder.persistIntent();
            ready=originalOnly||zeroReview;
            return;
        }
        if(deliveryWindow.unconfirmedTooLong(now)){
            String why=firstItemAt>0||fullPickupAt>0?"背包有过实收，云仓未确认交付数量"
                :outcome==GhastWithdrawalReview.Outcome.RETURNED?"未找到与原单唯一匹配的整批回库流水":"云仓未确认本单交付或退回结果";
            throw new IllegalStateException(pendingReviewMessage()+" · "+why);
        }
        next=now+3000;
    }
    private void acceptQuote(JsonObject r){
        GhastBuilder.record("withdraw_quote",Map.of("batch",serial,"order",order,"plan",r));
        if(!GhastStock.coversOrder(r,cloud,order)){
            if(emptyBoxTarget>0){ready=true;GhastBuilder.record("empty_box_unavailable_v1",Map.of("code","stock_changed","amount",emptyBoxTarget));return;}
            recheckStock("取货预览时库存已变化，本批计划领取 "+ids(expected));return;
        }
        trackedRequest=HubCloudApi.number(r,"withdrawRequestVersion",0)>=1;
        if(!trackedRequest||HubCloudApi.number(r,"buildReturnVersion",0)<1)transfer=null;
        stage="submit";
    }
    private void allocateEmptyBoxes(JsonObject inventory){
        int left=Math.min(emptyBoxTarget,Math.max(0,GhastInventory.emptySlots()-6));expected.clear();order.clear();
        for(var el:HubCloudApi.array(inventory,"items")){
            var row=el.getAsJsonObject();if(!GhastEmptyBoxes.ordinary(row))continue;
            long take=Math.min(left,HubCloudApi.number(row,"available",0));if(take<=0)continue;
            order.put(HubCloudApi.text(row,"itemKey",""),take);expected.merge(item(HubCloudApi.text(row,"itemId","")),take,Long::sum);left-=take;
            if(left==0)break;
        }
        GhastBuilder.record(order.isEmpty()?"empty_box_unavailable_v1":"empty_box_planned_v1",Map.of("amount",expected.values().stream().mapToLong(Long::longValue).sum(),"code",order.isEmpty()?"no_verified_empty_box":"exact_fingerprint","order",order));
        if(order.isEmpty()){ready=true;return;}serial++;stage="quote";
    }
    private void craftFailure(String receipt) {
        GhastBuilder.record("craft_rejected",Map.of("item",craftItem,"reply",receipt,"retries",craftRetries));
        var project=BuildProjects.running();if(project!=null)try{BuildMaterialReply.record(project,cloud.lastCraftNotice());}catch(Exception e){throw new IllegalStateException("合成失败回执无法保存，原单保留",e);}
        if(HubCraftReply.kind(receipt)==HubCraftReply.Kind.RECOVERY)throw new IllegalStateException("原合成仍需恢复和对账，未重复提交 · "+receipt);
        if(!GhastRecovery.retryCraft(receipt,craftRetries))throw new IllegalStateException("材料不足或无法合成 · "+receipt);
        recoveryReceipt=receipt;recoveryStarted=BuildTime.now();stage="craftReconcile";next=recoveryStarted+3000;
        GhastBuilder.record("craft_recovery_wait",Map.of("item",craftItem,"reply",receipt));
    }
    private void checkStock() {
        if(!cloud.craftPending().isEmpty()){next=BuildTime.now()+1000;return;}
        var have=carried();var available=stockCounts();
        if(!GhastQuote.current(HubCloudApi.array(stock,"quotedRequests"),ids(demand),ids(have))) {
            GhastBuilder.record("stock_quote_expired",Map.of("quotedRequests",HubCloudApi.array(stock,"quotedRequests"),
                "demand",ids(demand),"inventory",ids(have)));
            stage="stock";next=BuildTime.now()+500;return;
        }
        if(preflight){
            var missing=new LinkedHashMap<Item,Long>();demand.forEach((item,n)->{long gap=n-have.getOrDefault(item,0L)-available.getOrDefault(item,0L);if(gap>0)missing.put(item,gap);});
            if(!missing.isEmpty()){
                GhastBuilder.record("materials_shortage_warning",Map.of("missing",ids(missing),"preflight",true));
                GhastBuilder.report("缺料警告："+missing.size()+" 种材料存在缺口，先按当前路线施工；实际用料不足且无法补齐时暂停。");
            }
            ready=true;return;
        }
        var quote=stock.getAsJsonObject("quote");
        var materials=quote==null?List.<BuildMaterialPlan.Material>of():BuildMaterialPlan.parse(ids(demand),ids(have),quote);
        if(requiredNow!=null){
            demand.replaceAll((item,n)->Math.min(n,Math.max(requiredNow.getOrDefault(item,0L),have.getOrDefault(item,0L)+available.getOrDefault(item,0L))));
        }
        var unavailable=new ArrayList<String>();
        for(var e:demand.entrySet()) {
            long missing=e.getValue()-have.getOrDefault(e.getKey(),0L)-available.getOrDefault(e.getKey(),0L);
            if(missing<=0)continue;
            craftItem=BuiltInRegistries.ITEM.getKey(e.getKey()).toString();craftBefore=available.getOrDefault(e.getKey(),0L);
            if(quote==null)throw new IllegalStateException("云仓没有返回可验证的合成计划，请查询原料");
            var material=materials.stream().filter(row->row.itemId().equals(craftItem)).findFirst().orElseThrow();
            if(!material.craftable(owner)){
                if(requiredNow==null)throw new IllegalStateException("材料不足或无法合成 · "+craftItem+" · "+BuildMaterialPlan.description(material,owner));
                unavailable.add(material.name()+" ×"+missing+"（"+BuildMaterialPlan.description(material,owner)+"）");e.setValue(Math.max(0,e.getValue()-missing));continue;
            }
            GhastBuilder.record("craft_intent",Map.of("item",craftItem,"amount",missing,"required",e.getValue(),"stock",craftBefore));
            var project=Objects.requireNonNull(BuildProjects.running(),"未找到当前建筑，无法保存合成原单");var intent=BuildMaterialReply.intent(project,owner,craftItem,missing,"construction-preflight");
            try{BuildProjects.data().action(project.id(),intent);}catch(java.io.IOException failure){throw new IllegalStateException("合成原单保存失败，未提交机器人",failure);}craftRequestId=intent.get("requestId").getAsString();craftSequence=cloud.craftReceiptSequence();
            cloud.craft(craftItem,missing,"",craftRequestId);stage="craft";next=BuildTime.now()+1000;return;
        }
        if(!unavailable.isEmpty()){
            // A blocked route must not refill unrelated future zones on every partial batch.
            demand.keySet().retainAll(requiredNow.keySet());
            demand.replaceAll((item,n)->Math.min(n,requiredNow.get(item)));
            if(requiredNow.entrySet().stream().noneMatch(e->e.getValue()>0&&demand.getOrDefault(e.getKey(),0L)>0)){
                if(stockRetries==0 && serial==0 && !submitted)unavailableBatch=requiredNow.keySet();
                recheckStock("当前路线材料已用尽 · "+String.join("、",unavailable)+" · 背包空格 "+GhastInventory.emptySlots());return;
            }
            GhastBuilder.record("materials_shortage_warning",Map.of("missing",unavailable,"preflight",false,"availableDemand",ids(demand)));
            GhastBuilder.report("缺料警告：先使用本批可用材料，耗尽且无法补齐时暂停；缺少 "+String.join("、",unavailable));
        }
        GhastBuilder.record("materials_sufficient",Map.of("required",ids(demand),"available",ids(available)));
        stage="allocate";
    }
    private void recheckStock(String reason){
        if(requiredNow==null||requiredNow.isEmpty()||stockRetries>=3)throw new IllegalStateException((stockRetries>0?"库存和合成方案已复查 "+stockRetries+" 次，":"")+reason+"。请核对库存与原料后继续原工程。");
        stockRetries++;
        // Requote only the active batch. A later layer may need more of the same ingredient.
        demand.keySet().retainAll(requiredNow.keySet());demand.replaceAll((item,n)->requiredNow.get(item));
        stock=null;stage="stock";next=BuildTime.now()+10000;retryUntil=next;
        retryLabel="缺料复查（"+stockRetries+"/3）";retryReason=reason;
        GhastBuilder.record("material_stock_retry",Map.of("attempt",stockRetries,"reason",reason,"demand",ids(demand)));
        GhastBuilder.warning(status());
    }
    private void closeCraftIntent(String outcome,String message){
        var project=Objects.requireNonNull(BuildProjects.running());var action=BuildProjects.data().action(project.id());
        if(!craftRequestId.equals(HubCloudApi.text(action,"requestId","")))throw new IllegalStateException("原合成记录已变化，请核对");
        action.addProperty("pending",false);action.addProperty("outcome",outcome);action.addProperty("message",message);action.addProperty("resolvedAt",java.time.Instant.now().toString());
        try{BuildProjects.data().action(project.id(),action);}catch(java.io.IOException failure){throw new IllegalStateException("合成库存核对结果无法保存",failure);}BuildProjects.log(project,"material_craft_resolved",message,Map.of("action",action));
    }
    private Map<Item,Long> stockCounts() {
        Map<Item,Long> result=new LinkedHashMap<>();
        for(var el:HubCloudApi.array(stock,"items")) {
            var row=el.getAsJsonObject();long n=available(row);
            var id=item(HubCloudApi.text(row,"itemId","minecraft:air"));
            if((looseOnly || !GhastInventory.box(new ItemStack(id))) && plain(row))result.merge(id,n,Long::sum);
            for(var child:HubCloudApi.array(row,"shulkerContents")) {
                var inner=child.getAsJsonObject();var type=item(HubCloudApi.text(inner,"itemId","minecraft:air"));
                if(plain(inner))result.merge(type,Math.multiplyExact(n,HubCloudApi.number(inner,"amount",0)),Long::sum);
            }
        }
        return result;
    }
    private void allocateDirect(){
        var have=carried();var need=new LinkedHashMap<Item,Long>();
        demand.forEach((item,n)->{long gap=n-have.getOrDefault(item,0L);if(gap>0)need.put(item,gap);});
        if(need.isEmpty()){ready=true;return;}
        int free=reserveHand?0:GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
        var available=stockCounts();
        var amounts=new LinkedHashMap<Item,Long>();var remainingRoom=new HashMap<Item,Integer>();
        if(requiredNow!=null){
            var essential=new LinkedHashMap<Item,Long>();
            need.forEach((type,count)->{
                long gap=Math.min(count,requiredNow.getOrDefault(type,0L)-have.getOrDefault(type,0L));
                if(gap>0)essential.put(type,gap);
            });
            amounts.putAll(GhastWorkBatch.pickup(essential,available,free,GhastInventory::mergeRoom,i->i.getDefaultInstance().getMaxStackSize()));
            for(var entry:amounts.entrySet()){
                var type=entry.getKey();long amount=entry.getValue();int room=GhastInventory.mergeRoom(type),size=type.getDefaultInstance().getMaxStackSize();
                int used=(int)Math.ceilDiv(Math.max(0,amount-room),(long)size);
                free-=used;remainingRoom.put(type,(int)(room+(long)used*size-amount));
                need.merge(type,-amount,Long::sum);available.merge(type,-amount,Long::sum);
            }
        }
        // Only a current action may use a reserved working slot. Never spend it on lookahead.
        if(requiredNow!=null && GhastInventory.emptySlots()<=3)free=0;
        GhastWorkBatch.pickup(need,available,free,type->remainingRoom.getOrDefault(type,GhastInventory.mergeRoom(type)),i->i.getDefaultInstance().getMaxStackSize())
            .forEach((type,count)->amounts.merge(type,count,Long::sum));
        expected.clear();order.clear();
        for(var entry:amounts.entrySet()){
            long left=entry.getValue();
            for(var el:HubCloudApi.array(stock,"items")){
                var row=el.getAsJsonObject();if(item(HubCloudApi.text(row,"itemId","minecraft:air"))!=entry.getKey() || !plain(row))continue;
                long take=Math.min(left,available(row));if(take<=0)continue;
                order.merge(HubCloudApi.text(row,"itemKey",""),take,Long::sum);expected.merge(entry.getKey(),take,Long::sum);left-=take;if(left==0)break;
            }
        }
        if(order.isEmpty())throw new IllegalStateException("背包没有可接收本段材料的工作空位，或散装交付预览不可用；请先整理背包");
        serial++;GhastBuilder.record("batch_planned",Map.of("batch",serial,"order",order,"contents",ids(expected),"looseOnly",true,
            "pickupSlots",GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots())));stage="quote";
    }
    private void allocate() {
        if(looseOnly){allocateDirect();return;}
        var have=carried();
        Map<Item,Long> need=new LinkedHashMap<>();
        demand.forEach((type,n)->{long gap=n-have.getOrDefault(type,0L);if(gap>0)need.put(type,gap);});
        if(need.isEmpty()){ready=true;return;}
        int free=reserveHand?0:GhastMaterialWindow.receiptSlots(GhastInventory.emptySlots());
        if(free<=0 && need.keySet().stream().noneMatch(i->GhastInventory.mergeRoom(i)>0))throw new IllegalStateException("背包没有可接收物品的空格，随身盒中也未能腾出可用的建材栏位");
        expected.clear();order.clear();serial++;
        // Exact whole-box fingerprints make packaging deterministic and avoid loose pickup overflow.
        var rows=HubCloudApi.array(stock,"items");
        for(var el:rows) {
            var row=el.getAsJsonObject();var type=item(HubCloudApi.text(row,"itemId","minecraft:air"));
            if(!GhastInventory.box(new ItemStack(type)))continue;
            long count=available(row);
            Map<Item,Long> contents=new LinkedHashMap<>();boolean unsafe=false;
            for(var child:HubCloudApi.array(row,"shulkerContents")) {
                var x=child.getAsJsonObject();long n=HubCloudApi.number(x,"amount",0);
                if(n>0&&!plain(x)){unsafe=true;break;}
                if(n>0)contents.merge(item(HubCloudApi.text(x,"itemId","minecraft:air")),n,Long::sum);
            }
            if(unsafe||contents.isEmpty())continue;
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
            if(e.getValue()<=0)continue;
            var candidates=new ArrayList<JsonObject>();
            for(var el:rows) {
                var row=el.getAsJsonObject();
                if(item(HubCloudApi.text(row,"itemId","minecraft:air"))==e.getKey() && plain(row))candidates.add(row);
            }
            long gap=e.getValue(),room=GhastInventory.mergeRoom(e.getKey());
            int max=new ItemStack(e.getKey()).getMaxStackSize();
            for(var row:candidates) {
                long available=available(row);
                long take=Math.min(gap,Math.min(available,room+(long)free*max));
                if(take<=0)continue;
                order.merge(HubCloudApi.text(row,"itemKey",""),take,Long::sum);expected.merge(e.getKey(),take,Long::sum);
                int used=(int)Math.ceilDiv(Math.max(0,take-room),(long)max);
                room+=((long)used*max)-take;free-=used;gap-=take;
                if(gap==0 || free==0 && room==0)break;
            }
        }
        if(order.isEmpty())throw new IllegalStateException("本批建材无法从散料或可用原盒分配 "+ids(need));
        GhastBuilder.record("batch_planned",Map.of("batch",serial,"order",order,"contents",ids(expected),"freeAfter",free));
        stage="quote";
    }
    private boolean receiptMatches(){
        return expected.keySet().stream().allMatch(i->lastReceived.getOrDefault(i,0L).equals(serverDelivered.getOrDefault(i,0L)));
    }
    private void receive(long now) {
        if(!inventoryComplete && confirmedPastPickup()){
            request("/api/me",null,r->{
                long checked=BuildTime.now();
                if(taskIdle(r) && confirmedPastPickup()){
                    GhastBuilder.record("original_pickup_reconciled",Map.of("requestId",requestId,"observedAt",fullPickupAt,"expected",ids(expected),"nowInBagDelta",ids(lastReceived)));
                    receivedAt=fullPickupAt;finishDelivery(checked);
                }else{checkTaskWait(r,checked);next=checked+3000;}
            });return;
        }
        if(inventoryComplete&&!deliveryWindow.fullStable(now)){next=now+250;return;}
        if(inventoryComplete) {
            if(trackedRequest&&!hasServerReceipt){lookupOriginal(now);return;}
            if(trackedRequest&&!receiptMatches())throw new IllegalStateException("原取货单的实物交付明细与背包增量不一致，已保留原单");
            request("/api/me",null,r -> {
                long checked=BuildTime.now();observeDelivery(checked);boolean idle=taskIdle(r);deliveryWindow.task(checked,!idle);
                if(idle&&inventoryComplete&&deliveryWindow.fullStable(checked)&&(!trackedRequest||hasServerReceipt&&receiptMatches()))finishDelivery(checked);
                else{checkTaskWait(r,checked);next=checked+3000;}
            });return;
        }
        if(trackedRequest&&!hasServerReceipt&&now-started>15000){lookupOriginal(now);return;}
        if(now-started>15000)request("/api/me",null,r -> {
            long checked=BuildTime.now();boolean idle=taskIdle(r);deliveryWindow.task(checked,!idle);observeDelivery(checked);
            if(idle&&inventoryComplete&&deliveryWindow.fullStable(checked)&&(!trackedRequest||hasServerReceipt&&receiptMatches())){finishDelivery(checked);return;}
            if(idle && (hasServerReceipt?receiptMatches():!trackedRequest) && checked-started>30000&&deliveryWindow.settled(checked)&&(deliveryKind==HubDeliveryReply.Kind.PARTIAL||deliveryKind==HubDeliveryReply.Kind.UNAVAILABLE||legacyPartialConfirmed||failedWithdrawalForReview())) {
                var actual=carried();
                var diff=new LinkedHashMap<Item,Long>();expected.forEach((type,n)->diff.put(type,Math.max(0,n-lastReceived.getOrDefault(type,0L))));
                boolean missing=false;
                for(long count:diff.values())if(count>0){missing=true;break;}
                if(!missing) {
                    finishDelivery(checked);
                    return;
                }
                GhastBuilder.record("partial_delivery_closed",Map.of("batch",serial,"missing",ids(diff),"actual",ids(actual)));
                if(failedWithdrawalForReview())GhastBuilder.record("failed_withdrawal_reconciled",Map.of("requestId",requestId,"reason",deliveryMessage,"received",ids(lastReceived),"missing",ids(diff)));
                boolean progressed=receivedCount>0;
                if(!zeroReview){
                    partialBatches=progressed?0:partialBatches+1;
                    if(partialBatches>=3)throw new IllegalStateException(ZERO_LIMIT+" "+ids(diff));
                }
                creditDelivery();
                submitted=delivery=false;receivedAt=0;fatal="";
                if(transfer!=null){ready=true;return;}
                if(originalOnly){ready=true;return;}
                if(emptyBoxTarget>0){emptyBoxTarget=Math.max(0,emptyBoxTarget-(int)receivedCount);if(emptyBoxTarget==0){ready=true;return;}stage="emptyStock";}
                else stage="stock";
            } else {
                if(idle&&deliveryWindow.unconfirmedTooLong(checked)&&!inventoryComplete){statusNeedsReview=true;throw new IllegalStateException("机器人任务已结束，但实物仍未收齐，原单已保留，未补发 · 已收 "+receivedCount+"/"+expected.values().stream().mapToLong(Long::longValue).sum()+" · "+deliveryMessage+(originalOnly&&!trackedRequest?" · 可在补货详情核对实际到账":""));}
                checkTaskWait(r,checked);
                next=checked+(idle||explicitlyQueued?3000:15000);
            }
        });
    }
    private void checkTaskWait(JsonObject reply,long now){
        if(taskIdle(reply)){checkDeliveryWait(now,false,false);return;}
        var task=reply.getAsJsonObject("active");
        String target=HubCloudApi.text(task,"targetUsername",HubCloudApi.text(task,"username",""));
        String id=HubCloudApi.text(task,"requestId","");
        boolean same=(target.isEmpty()||target.equalsIgnoreCase(cloud.selfName())) && (id.isEmpty()||id.equals(requestId));
        String phase=HubCloudApi.text(task,"phase","").strip().toLowerCase(Locale.ROOT);
        boolean pending=phase.isEmpty()||phase.equals("pending")||phase.equals("waiting");
        boolean queued=same && (phase.equals("queued") || pending && HubCloudApi.number(task,"queuedCount",HubCloudApi.number(reply,"queuedCount",0))>0);
        checkDeliveryWait(now,queued,same && !pending && !phase.equals("queued"));
    }
    private void checkDeliveryWait(long now,boolean queued,boolean executing){
        long startedReview=Math.max(started,reviewStarted);
        boolean received=firstItemAt>0 || receivedCount>0 || deliveryReceiptAt>0 || fullPickupAt>0 || hasServerReceipt;
        if(queued && executionStarted==0 && !received){
            explicitlyQueued=true;
            if(now-(started>0?started:startedReview)<=QUEUE_LIMIT)return;
            statusNeedsReview=true;
            throw new IllegalStateException("云仓排队超过三十分钟，已保留原取货单 · "+requestId);
        }
        if(explicitlyQueued){executionStarted=now;explicitlyQueued=false;}
        else if(executionStarted==0 && (executing||received))executionStarted=startedReview;
        if(now-Math.max(startedReview,executionStarted)>EXECUTION_LIMIT){
            statusNeedsReview=true;
            throw new IllegalStateException("原取货单超过五分钟仍未结清 · "+requestId);
        }
    }
    private boolean taskIdle(JsonObject reply){if(!HubCloudApi.hasTaskState(reply))throw new GhastRecovery.QueryUnavailable("云仓未返回有效的本玩家任务状态，原单保留");return reply.get("active").isJsonNull();}
    private void observeDelivery(long now){
        // Moving old material out of a carried box must not look like a new warehouse receipt.
        var actual=carried();var total=looseOnly?GhastInventory.counts(true):actual;var baseline=looseOnly?receiptBefore:before;
        var deltas=new LinkedHashMap<Item,Long>();expected.forEach((type,n)->deltas.put(type,Math.min(n,
            Math.min(Math.max(0,actual.getOrDefault(type,0L)-before.getOrDefault(type,0L)),Math.max(0,total.getOrDefault(type,0L)-baseline.getOrDefault(type,0L))))));
        receivedCount=deltas.values().stream().mapToLong(Long::longValue).sum();inventoryComplete=expected.entrySet().stream().allMatch(e->deltas.getOrDefault(e.getKey(),0L)>=e.getValue());
        deliveryWindow.inventory(now,inventoryComplete,!deltas.equals(lastReceived));lastReceived=Map.copyOf(deltas);
        if(receivedCount>0&&firstItemAt==0){firstItemAt=now;GhastBuilder.record("delivery_first_item",Map.of("elapsedMs",now-started,"received",receivedCount));}
        if(inventoryComplete&&receivedAt==0){receivedAt=now;GhastBuilder.record("delivery_materials_observed",Map.of("expected",ids(expected),"actual",ids(actual),"elapsedMs",now-started));}
        if(!inventoryComplete){receivedAt=0;fullWakeIssued=false;}
        if(deliveryWindow.fullStable(now)&&!fullWakeIssued){
            fullWakeIssued=true;next=Math.min(next,now);
            if(fullPickupAt==0 && !expected.isEmpty()){fullPickupAt=now;GhastBuilder.checkpoint();}
        }
    }
    private void creditDelivery(){
        if(returns!=null&&trackedRequest&&hasServerReceipt&&receiptMatches()&&!returnOnly()&&!originalOnly)
            returns.received(lastReceived,carried());
    }
    private void finishDelivery(long now){
        creditDelivery();
        submitted=delivery=false;ready=true;fatal="";
        GhastBuilder.record("delivery_verified",Map.of("batch",serial,"requestedAt",started,"elapsedMs",now-started,"firstItemAt",firstItemAt,"allItemsAt",receivedAt,"botReceiptAt",deliveryReceiptAt,"receiptToPickupMs",deliveryReceiptAt==0?-1:receivedAt-deliveryReceiptAt,"inventory",GhastInventory.snapshot()));
        if(emptyBoxTarget>0)GhastBuilder.record("empty_box_received_v1",Map.of("amount",receivedCount,"elapsedMs",now-started));
    }
    private static Item item(String id){return BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id));}
    private static boolean plain(JsonObject row) {
        return HubCloudApi.text(row,"itemId","").endsWith("shulker_box")?GhastEmptyBoxes.ordinaryDelivery(row):GhastItemEvidence.plainLoose(row);
    }
    private static long available(JsonObject row){
        long available=HubCloudApi.number(row,"available",HubCloudApi.number(row,"amount",0));
        return Math.min(available,HubCloudApi.number(row,"amount",available));
    }
    public static Map<String,Long> ids(Map<Item,Long> counts) {
        var ids=new LinkedHashMap<String,Long>();counts.forEach((i,n)->ids.put(BuiltInRegistries.ITEM.getKey(i).toString(),n));return ids;
    }
}
