package dev.cloudflight;
import com.google.gson.*;
import dev.cloudflight.building.*;import net.minecraft.SharedConstants;import net.minecraft.server.Bootstrap;import net.minecraft.world.item.*;import java.util.*;
public final class GhastSupplyDeliveryTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static void set(Object o,String field,Object value)throws Exception{var f=o.getClass().getDeclaredField(field);f.setAccessible(true);f.set(o,value);}
    static Object get(Object o,String field)throws Exception{var f=o.getClass().getDeclaredField(field);f.setAccessible(true);return f.get(o);}
    static GhastSupply allocation(Item item,long needed,long held,int empty,int room,long...stock)throws Exception{
        return allocation(false,item,needed,held,empty,room,stock);
    }
    static GhastSupply allocation(boolean direct,Item item,long needed,long held,int empty,int room,long...stock)throws Exception{
        GhastInventory.have=Map.of(item,held);GhastInventory.empty=empty;GhastInventory.room=Map.of(item,room);
        var inventory=new com.google.gson.JsonObject();var rows=new com.google.gson.JsonArray();inventory.add("items",rows);
        String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        for(int i=0;i<stock.length;i++){
            var row=new com.google.gson.JsonObject();row.addProperty("itemId",id);row.addProperty("itemKey",id+"|"+String.format("%040d",i));row.addProperty("available",stock[i]);row.addProperty("nbtJson","null");row.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");rows.add(row);
        }
        var s=direct?GhastSupply.direct(Map.of(item,needed),false):new GhastSupply(Map.of(item,needed),false);set(s,"stock",inventory);var method=GhastSupply.class.getDeclaredMethod("allocate");method.setAccessible(true);method.invoke(s);return s;
    }
    static void failedReviewedOrder()throws Exception{
        var cloud=FlightClient.instance().cloud;
        for(String reason:List.of("操作失败：源潜影盒已不在原背包槽位。","操作失败：cushion Shift dismount was not confirmed","操作失败：server did not confirm the craft window click and cursor","操作失败：future server-defined terminal error","取货失败：服务器未确认窗口","取货已取消：操作超时"))for(long received:new long[]{0,21}){
            var saved=start().checkpoint();
            saved.addProperty("requestId","cb9a5983-5554-4b04-8370-161801b6900c");
            saved.addProperty("deliveryKind","FAILED");saved.addProperty("deliveryMessage",reason);saved.addProperty("fatal",reason);
            var original=GhastSupply.recover(saved);GhastInventory.have=Map.of(Items.STONE,received);
            cloud.active=true;original.tick();
            check(original.pending()&&!original.ready()&&cloud.posts==0&&cloud.requests>0,"failed original order skipped a fresh task query or closed while active: "+reason);
            cloud.active=false;set(original,"next",0L);original.tick();
            check(original.pending(),"failed source order skipped the fresh idle and receipt window");
            var window=get(original,"deliveryWindow");long stable=System.currentTimeMillis()-6000;
            set(window,"idleAt",stable);set(window,"changeAt",stable);set(original,"next",0L);original.tick();
            check(original.ready()&&!original.pending()&&cloud.posts==0,"failed source order could not close without resubmitting");
            check((long)get(original,"receivedCount")==received,"failed source order invented delivered materials");
            check(GhastBuilder.events.contains("failed_withdrawal_reconciled"),"missing failed-source reconciliation record");
        }
        var saved=start().checkpoint();saved.addProperty("deliveryKind","FAILED");saved.addProperty("deliveryMessage","操作失败：cushion Shift dismount was not confirmed");saved.addProperty("fatal","原单实物恢复未完成");
        var retained=GhastSupply.recover(saved);
        try{retained.tick();throw new AssertionError("a different fatal error was cleared by a known delivery message");}catch(IllegalStateException expected){check(retained.pending()&&cloud.requests==0&&cloud.posts==0,"unreviewable fatal error changed the original order");}
        saved.addProperty("fatal",saved.get("deliveryMessage").getAsString());saved.addProperty("trackedRequest",true);saved.addProperty("requestId",UUID.randomUUID().toString());
        retained=GhastSupply.recover(saved);
        try{retained.tick();throw new AssertionError("tracked failure bypassed authoritative receipt verification");}catch(IllegalStateException expected){check(retained.pending()&&cloud.requests==0&&cloud.posts==0,"tracked failed order was resubmitted or cleared");}
        saved.addProperty("trackedRequest",false);saved.addProperty("deliveryMessage","取货完成：1种物品，共64个。");saved.addProperty("fatal",saved.get("deliveryMessage").getAsString());
        retained=GhastSupply.recover(saved);
        try{retained.tick();throw new AssertionError("inconsistent saved failure receipt was cleared");}catch(IllegalStateException expected){check(retained.pending()&&cloud.requests==0&&cloud.posts==0,"invalid failure receipt changed the original order");}
        var live=start();live.message("[Stranger ➥ Fixture] 操作失败：future server-defined terminal error");live.message("[XMCBot01 ➥ AnotherPlayer] 操作失败：future server-defined terminal error");
        check(get(live,"fatal").equals(""),"foreign failure was attributed to the current order");
        live.message("[XMCBot01 ➥ Fixture] 操作失败：future server-defined terminal error");
        try{live.tick();throw new AssertionError("new live failure was silently retried without original-order review");}catch(IllegalStateException expected){check(live.pending()&&cloud.requests==0&&cloud.posts==0,"live failure was resubmitted");}
        System.out.println("FAILED_ORDER_REVIEW_OK terminal failure categories, zero/partial pickup, fresh active/idle proof, stable receipt, no reissue, unrelated fatal, live failure and sender/recipient protection");
    }
    static void trackedSnapshotFailure()throws Exception{
        var cloud=FlightClient.instance().cloud;
        var saved=start().checkpoint();String id=UUID.randomUUID().toString();
        String failure="操作失败：没有收到当前容器完整的服务端快照。";
        saved.addProperty("requestId",id);saved.addProperty("observedOrder",true);saved.addProperty("trackedRequest",true);
        saved.addProperty("deliveryKind","FAILED");saved.addProperty("deliveryMessage",failure);saved.addProperty("fatal",failure);
        int mutations=cloud.mutations;cloud.delivered=0;cloud.statusReceipt=null;
        for(String status:List.of("needs_review","not_found","no_delivery")){
            cloud.trackedStatus=status;cloud.delivered=status.equals("no_delivery")?8:0;
            var original=GhastSupply.recover(saved);original.tick();
            var held=original.checkpoint();
            check(original.pending()&&!original.ready()&&held.get("statusNeedsReview").getAsBoolean()
                &&id.equals(cloud.lastBody.get("requestId").getAsString())&&cloud.mutations==mutations,
                "ambiguous tracked failure was not held against the original id: "+status);
            if(status.equals("needs_review"))saved=held;
        }
        cloud.trackedStatus="no_delivery";cloud.delivered=0;
        var resolved=GhastSupply.recover(saved);int writes=GhastBuilder.persisted;
        GhastBuilder.allowNewIntent=true;
        try{resolved.tick();}finally{GhastBuilder.allowNewIntent=false;}
        check(resolved.pending()&&!resolved.ready()&&GhastBuilder.persisted==writes+1&&cloud.mutations==mutations
            &&resolved.checkpoint().getAsJsonObject("serverDelivered").isEmpty(),"missing empty receipt or skipped idle check");
        set(resolved,"next",0L);resolved.tick();
        var window=get(resolved,"deliveryWindow");long stable=System.currentTimeMillis()-6000;
        set(window,"idleAt",stable);set(window,"changeAt",stable);set(resolved,"next",0L);resolved.tick();
        check(resolved.ready()&&!resolved.pending()&&cloud.mutations==mutations&&(long)get(resolved,"receivedCount")==0,
            "a confirmed empty receipt could not close without resubmission");
        cloud.trackedStatus="";
        System.out.println("TRACKED_SNAPSHOT_REVIEW_OK original id, no resubmission, conflict held, verified empty receipt");
    }
    static void capturedCraftWindowOrder(java.nio.file.Path fixtures)throws Exception{
        for(long amount:new long[]{0,16}){
            start();var cloud=FlightClient.instance().cloud;
            var saved=JsonParser.parseString(java.nio.file.Files.readString(fixtures.resolve("failed-craft-window-481.json"))).getAsJsonObject();saved.addProperty("started",System.currentTimeMillis()-120000);
            var original=GhastSupply.recover(saved);cloud.active=true;original.tick();
            check(original.pending()&&!original.ready()&&cloud.requests>0&&cloud.posts==0,"captured failed order skipped active-task verification");
            cloud.active=false;set(original,"next",0L);original.tick();check(original.pending(),"captured failure skipped the fresh idle window");
            var window=get(original,"deliveryWindow");long stable=System.currentTimeMillis()-6000;set(window,"idleAt",stable);set(window,"changeAt",stable);
            if(amount>0){
                GhastInventory.have=Map.of(Items.STONE_BRICKS,amount);set(original,"next",0L);original.tick();
                check(original.pending()&&!original.ready(),"late partial pickup skipped receipt stability");
            }
            // Restarting a review must obtain fresh task/receipt stability again.
            int reads=cloud.requests;original=GhastSupply.recover(original.checkpoint());original.tick();
            check(original.pending()&&cloud.requests>reads&&cloud.posts==0,"restart reused the previous idle proof");
            window=get(original,"deliveryWindow");stable=System.currentTimeMillis()-6000;set(window,"idleAt",stable);set(window,"changeAt",stable);set(original,"next",0L);original.tick();
            check(original.ready()&&!original.pending()&&(long)get(original,"receivedCount")==amount&&cloud.posts==0,"captured craft-window failure invented receipts or resubmitted its original order");
            check(original.checkpoint().getAsJsonObject("expected").size()==12&&original.checkpoint().getAsJsonObject("expected").entrySet().stream().mapToLong(e->e.getValue().getAsLong()).sum()==481,"captured original quantities changed");
        }
        System.out.println("CAPTURED_CRAFT_WINDOW_481_OK 12 materials, zero and late partial pickup, fresh active/idle proof, restart, receipt stability and zero withdrawal/craft requests");
    }
    static void capturedCushionOrder(java.nio.file.Path fixtures)throws Exception{
        start();var cloud=FlightClient.instance().cloud;
        var saved=JsonParser.parseString(java.nio.file.Files.readString(fixtures.resolve("cushion-failed-633.json"))).getAsJsonObject();saved.addProperty("started",System.currentTimeMillis()-120000);
        var original=GhastSupply.recover(saved);original.tick();
        check(original.pending()&&cloud.requests>0&&cloud.posts==0,"captured 633-item failure did not freshly query the original task");
        var window=get(original,"deliveryWindow");long settled=System.currentTimeMillis()-6000;set(window,"idleAt",settled);set(window,"changeAt",settled);set(original,"next",0L);original.tick();
        check(original.ready()&&!original.pending()&&(long)get(original,"receivedCount")==0&&cloud.posts==0,"captured failure closed with fabricated receipts or sent another withdrawal");
        check(original.checkpoint().getAsJsonObject("expected").entrySet().stream().mapToLong(e->e.getValue().getAsLong()).sum()==633,"captured original quantities changed");
        System.out.println("CAPTURED_CUSHION_633_OK 22 material types, zero receipt, fresh idle proof, stable close, original quantities retained and zero withdrawal/craft requests");
    }
    static GhastSupply start()throws Exception{
        var cloud=FlightClient.instance().cloud;cloud.active=false;cloud.busyFlag=false;cloud.requests=cloud.posts=0;GhastInventory.have=GhastInventory.boxed=Map.of();GhastBuilder.events.clear();
        var s=new GhastSupply(Map.of(Items.STONE,64L),false);set(s,"stage","receive");set(s,"submitted",true);set(s,"delivery",true);set(s,"started",System.currentTimeMillis()-120000);set(s,"before",Map.of(Items.STONE,0L));set(s,"receiptBot","XMCBot01");((Map<Item,Long>)get(s,"expected")).put(Items.STONE,64L);return s;
    }
    static void timeout(GhastSupply supply,String reason)throws Exception{
        check(supply.pending()&&supply.checkpoint().get("statusNeedsReview").getAsBoolean(),"timeout did not hold the original order");
        try{supply.tick();throw new AssertionError("unbounded order wait");}
        catch(IllegalStateException expected){check(expected.getMessage().contains(reason),"wrong order timeout: "+expected);}
    }
    static void queuedDelivery()throws Exception{
        var cloud=FlightClient.instance().cloud;int mutations=cloud.mutations;
        var order=start();String original=UUID.randomUUID().toString();
        set(order,"trackedRequest",true);set(order,"requestId",original);set(order,"stage","uncertain");
        set(order,"started",System.currentTimeMillis()-600_000);
        cloud.trackedStatus="queued";order.tick();
        check(order.pending()&&!order.ready()&&order.status().contains("云仓排队等待中"),"tracked queue hit the execution timeout");
        cloud.trackedStatus="running";set(order,"next",0L);order.tick();
        check(order.pending()&&!order.status().contains("排队")&&!order.checkpoint().get("statusNeedsReview").getAsBoolean(),"execution did not receive its own timeout window");
        set(order,"executionStarted",System.currentTimeMillis()-300_001);
        cloud.trackedStatus="queued";set(order,"next",0L);order.tick();timeout(order,"超过五分钟");
        check(original.equals(order.checkpoint().get("requestId").getAsString()),"execution timeout lost the queued original's identity");
        for(String phase:List.of("queued","")){
            var legacy=start();cloud.active=true;cloud.activePhase=phase;cloud.queuedCount=1;
            set(legacy,"started",System.currentTimeMillis()-600_000);legacy.tick();
            check(legacy.pending()&&!legacy.ready()&&legacy.status().contains("云仓排队等待中"),"/api/me queue was not recognized");
            set(legacy,"started",System.currentTimeMillis()-1_800_001);set(legacy,"next",0L);
            legacy.tick();timeout(legacy,"排队超过三十分钟");
        }
        var running=start();cloud.active=true;cloud.activePhase="running";cloud.queuedCount=2;
        set(running,"started",System.currentTimeMillis()-300_001);running.tick();timeout(running,"超过五分钟");
        check(cloud.posts==0 && cloud.mutations==mutations,"queue, timeout, or running order was resubmitted");
        cloud.active=false;cloud.activePhase="";cloud.queuedCount=0;cloud.trackedStatus="";
        System.out.println("SHARED_QUEUE_OK tracked and legacy queues tolerate 5m, preserve original at 30m, running stalls retain 5m bound");
    }
    static void cathedralOriginal()throws Exception{
        var saved=start().checkpoint();var original=UUID.randomUUID().toString();
        saved.addProperty("requestId",original);saved.addProperty("looseOnly",true);saved.addProperty("deliveryKind","SENT");
        var counts=Map.ofEntries(Map.entry("minecraft:quartz_bricks",548),Map.entry("minecraft:polished_blackstone_bricks",75),Map.entry("minecraft:red_concrete",12),
            Map.entry("minecraft:dirt",173),Map.entry("minecraft:redstone_lamp",4),Map.entry("minecraft:blue_concrete",3),Map.entry("minecraft:cyan_concrete",3),
            Map.entry("minecraft:polished_andesite",5),Map.entry("minecraft:purple_concrete",12),Map.entry("minecraft:chiseled_quartz_block",5),
            Map.entry("minecraft:chiseled_polished_blackstone",6),Map.entry("minecraft:smooth_stone",6),Map.entry("minecraft:orange_concrete",1),
            Map.entry("minecraft:spruce_log",5),Map.entry("minecraft:spruce_planks",4),Map.entry("minecraft:bone_block",1));
        var held=Map.of("minecraft:quartz_bricks",28,"minecraft:red_concrete",8,"minecraft:polished_blackstone_bricks",5,"minecraft:dirt",1);
        var expected=new com.google.gson.JsonObject();var baseline=new com.google.gson.JsonObject();var arrived=new LinkedHashMap<Item,Long>();
        counts.forEach((id,n)->{
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(id));
            expected.addProperty(id,n);int prior=held.getOrDefault(id,0);
            if(prior>0)baseline.addProperty(id,prior);arrived.put(item,(long)n+prior);
        });
        saved.add("expected",expected);saved.add("baseline",baseline);saved.add("receiptBaseline",baseline.deepCopy());
        var recovered=GhastSupply.recover(saved);GhastInventory.have=arrived;recovered.tick();
        check(recovered.pending() && (long)get(recovered,"receivedCount")==863 && original.equals(get(recovered,"requestId")),"original withdrawal did not see the 863 delivered units");
        stableFull(recovered);check(recovered.ready() && !recovered.pending() && FlightClient.instance().cloud.posts==0,"full original receipt reopened a withdrawal");
        // The player can receive a late delivery with the builder paused, then empty the bag before resuming.
        var paused=GhastSupply.recover(saved);var passive=GhastSupply.class.getDeclaredMethod("observePausedPickup");passive.setAccessible(true);
        var cloud=FlightClient.instance().cloud;int calls=cloud.requests;GhastInventory.have=arrived;passive.invoke(paused);
        set(get(paused,"deliveryWindow"),"fullAt",System.currentTimeMillis()-1100);passive.invoke(paused);
        var proof=paused.checkpoint();
        check(proof.has("fullPickupAt") && paused.pending() && cloud.requests==calls,"paused pickup either ran an action or lost stable evidence");
        var interrupted=proof.deepCopy();interrupted.addProperty("stage","uncertain");
        GhastInventory.have=Map.of();var empty=GhastSupply.recover(interrupted);cloud.active=true;empty.tick();
        check(empty.pending() && !empty.ready(),"historic pickup closed an active robot task");
        cloud.active=false;set(empty,"next",0L);empty.tick();
        check(empty.ready() && !empty.pending() && cloud.posts==0 && GhastInventory.have.isEmpty()
            && GhastBuilder.events.contains("original_pickup_reconciled"),"historic receipt did not settle against an empty current bag");
        var noProof=GhastSupply.recover(saved);noProof.tick();
        check(noProof.pending() && !noProof.ready(),"a sent message credited an unobserved pickup");
        var window=get(noProof,"deliveryWindow");long settled=System.currentTimeMillis()-31000;
        set(window,"idleAt",settled);set(window,"changeAt",settled);set(window,"noticeAt",settled);set(noProof,"next",0L);
        noProof.tick();
        for(int attempt=0;attempt<2;attempt++)try{noProof.tick();throw new AssertionError("ff1395df silently cleared or retried a 0/863 receipt");}
        catch(IllegalStateException failure){check(failure.getMessage().contains("已收 0/863") && GhastRecovery.level(failure,noProof.pending())==BuildFaultLevel.FATAL_PAUSE
            && noProof.pending() && !noProof.ready() && original.equals(noProof.checkpoint().get("requestId").getAsString()) && cloud.posts==0,"ff1395df original lost or resubmitted: "+failure);}
        System.out.println("FF1395DF_REDLINE_OK sent=863 actual=0 originalRetained=true resubmissions=0");
        var partialProof=proof.deepCopy();partialProof.addProperty("trackedRequest",true);var delivered=expected.deepCopy();
        delivered.addProperty("minecraft:dirt",172);partialProof.add("serverDelivered",delivered);
        var conflicting=GhastSupply.recover(partialProof);conflicting.tick();
        check(conflicting.pending() && !conflicting.ready() && cloud.posts==0,"history overrode a conflicting tracked receipt");
        System.out.println("EMPTY_BAG_ORIGINAL_OK 863 previously received, empty bag retained, idle task required, zero new withdrawals");
        System.out.println("CATHEDRAL_ESC_RECEIPT_OK 16 materials, 863 received, original identity, zero new orders");
    }
    static void stableFull(GhastSupply s)throws Exception{set(get(s,"deliveryWindow"),"fullAt",System.currentTimeMillis()-1100);set(s,"next",System.currentTimeMillis()+15000);s.tick();}
    static com.google.gson.JsonObject stockQuote(Map<Item,Long> demand,Map<Item,Long> held,Map<Item,Long> stock){
        var requests=new com.google.gson.JsonArray();var allocated=new com.google.gson.JsonArray();var rows=new com.google.gson.JsonArray();
        for(var e:demand.entrySet()){
            String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getKey()).toString();long need=Math.max(0,e.getValue()-held.getOrDefault(e.getKey(),0L));
            if(need>0){var row=new com.google.gson.JsonObject();row.addProperty("itemId",id);row.addProperty("itemKey",id+"|"+"a".repeat(40));row.addProperty("amount",need);requests.add(row);}
            long amount=Math.min(need,stock.getOrDefault(e.getKey(),0L));
            if(amount>0){var row=new com.google.gson.JsonObject();row.addProperty("itemId",id);row.addProperty("amount",amount);allocated.add(row);
                var physical=row.deepCopy();physical.addProperty("itemKey",id+"|"+"a".repeat(40));physical.addProperty("available",amount);physical.addProperty("nbtJson","null");physical.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");rows.add(physical);}
        }
        var quote=new com.google.gson.JsonObject();quote.add("allocated",allocated);quote.add("requests",requests);quote.add("allocations",rows);quote.add("shortages",new com.google.gson.JsonArray());quote.add("shortage",new com.google.gson.JsonArray());return quote;
    }
    static GhastSupply stockCheck(Map<Item,Long> demand,Map<Item,Long> held,Map<Item,Long> stock,boolean preflight,Map<Item,Long> essential)throws Exception{
        GhastInventory.have=held;GhastInventory.boxed=Map.of();GhastInventory.empty=27;GhastInventory.room=Map.of();
        var snapshot=GhastStock.snapshot(stockQuote(demand,held,stock),FlightClient.instance().cloud,true);
        var supply=GhastSupply.direct(demand,preflight);set(supply,"stock",snapshot);set(supply,"stage","check");set(supply,"requiredNow",essential);return supply;
    }
    static void retryQueries()throws Exception{
        var cloud=FlightClient.instance().cloud;
        var original=start();String id=UUID.randomUUID().toString();set(original,"requestId",id);int writes=cloud.mutations;
        cloud.invalidMe=true;
        for(int retry=1;retry<=3;retry++){
            set(original,"next",0L);original.tick();original.tick();
            check(original.status().contains(retry+"/3")&&original.stage().equals("receive")&&original.pending(),"invalid task response lost original or retry limit");
        }
        set(original,"next",0L);original.tick();
        try{original.tick();throw new AssertionError("invalid task response retried forever");}
        catch(IllegalStateException limit){check(limit.getMessage().contains("三次")&&original.checkpoint().get("requestId").getAsString().equals(id)&&cloud.mutations==writes,"exhausted query retries lost the original or submitted a new order");}
        cloud.invalidMe=false;
        var craft=start();set(craft,"stage","craft");set(craft,"submitted",false);set(craft,"craftItem","minecraft:stone");
        cloud.pendingCraft="minecraft:stone";cloud.meFailures=1;cloud.active=true;craft.tick();craft.tick();
        check(craft.status().contains("1/3")&&craft.stage().equals("craft"),"a network failure abandoned the original craft");
        set(craft,"next",0L);craft.tick();check(craft.stage().equals("craft")&&cloud.crafts==0,"active craft was submitted again");
        cloud.active=false;set(craft,"next",0L);craft.tick();check(craft.stage().equals("craftStock"),"a recovered task query did not verify the output");
        cloud.pendingCraft="";
    }
    static void shortageToPickup()throws Exception{
        var cloud=FlightClient.instance().cloud;var six=Map.of(Items.LANTERN,6L);
        var supply=stockCheck(six,Map.of(),Map.of(),false,six);
        supply.tick();check(supply.status().contains("缺料复查（1/3）"),"zero stock caused immediate pause");
        BuildProjects.openCraftFixture();cloud.offlineQuote=stockQuote(six,Map.of(),Map.of());cloud.directItem="minecraft:lantern";cloud.directMode=true;cloud.offlineInventory=new com.google.gson.JsonObject();
        var plan=new com.google.gson.JsonObject();plan.addProperty("itemId",cloud.directItem);plan.addProperty("status","planned");plan.addProperty("amount",6);plan.addProperty("ownerUuid",cloud.owner());plan.add("plan",new com.google.gson.JsonObject());
        var crafts=new com.google.gson.JsonArray();crafts.add(plan);cloud.offlineQuote.add("craft",crafts);
        set(supply,"next",0L);supply.tick();supply.tick();
        check(supply.stage().equals("craft")&&cloud.crafts==1&&cloud.mutations==0,"newly available ingredients did not produce exactly one craft for six lanterns");
        cloud.active=true;cloud.deferMe=true;set(supply,"next",0L);supply.tick();
        cloud.craftNotice=new HubCraftReply.Notice(1,java.time.Instant.now().toString(),cloud.directItem,cloud.owner(),HubCraftReply.Kind.SUCCESS,"合成完成：灯笼 ×6");
        supply.tick();cloud.completeMe();cloud.deferMe=cloud.active=false;
        cloud.offlineQuote=stockQuote(six,Map.of(),six);supply.tick();
        check(!BuildProjects.data().action(BuildProjects.running().id()).get("pending").getAsBoolean(),"verified stock did not resolve its original craft intent");
        for(int i=0;i<4;i++)supply.tick();
        check(supply.pending()&&cloud.mutations==1&&cloud.crafts==1&&cloud.lastBody.getAsJsonArray("items").get(0).getAsJsonObject().get("amount").getAsInt()==6,"original craft was repeated or withdrawal quantity was wrong");
        GhastInventory.have=six;supply.tick();stableFull(supply);
        check(supply.ready()&&!supply.pending()&&cloud.mutations==1&&cloud.crafts==1,"physical lantern receipt failed to release construction");
        System.out.println("LANTERN_SUPPLY_OK missing=6 stalePoll=active crafts=1 withdrawals=1 received=6");
    }
    static void shulkerMaterials(){
        var cloud=FlightClient.instance().cloud;var quote=new com.google.gson.JsonObject();var allocations=new com.google.gson.JsonArray();
        var row=new com.google.gson.JsonObject();row.addProperty("itemId","minecraft:red_shulker_box");row.addProperty("itemKey","minecraft:red_shulker_box|"+"a".repeat(40));row.addProperty("amount",1);
        row.addProperty("metaJson","{\"components\":null,\"metadata\":null}");row.addProperty("nbtJson","null");
        var requests=new com.google.gson.JsonArray();requests.add(row.deepCopy());quote.add("requests",requests);quote.add("shortages",new com.google.gson.JsonArray());quote.add("shortage",new com.google.gson.JsonArray());
        allocations.add(row);quote.add("allocations",allocations);
        for(String requested:List.of("", "minecraft:red_shulker_box")){
            if(!requested.isEmpty())row.addProperty("requestItemId",requested);
            var loose=GhastStock.snapshot(quote,cloud,true).getAsJsonArray("items").get(0).getAsJsonObject();
            check(!loose.has("shulkerContents"),"invented contents for a loose building block");
        }
        for(String evidence:List.of("requestItemId","containedAmountPerBox","shulkerContents")){
            row.remove("requestItemId");
            switch(evidence){
                case "requestItemId" -> row.addProperty(evidence,"minecraft:stone");
                case "containedAmountPerBox" -> row.addProperty(evidence,64);
                default -> row.add(evidence,com.google.gson.JsonParser.parseString("[{\"itemId\":\"minecraft:stone\",\"amount\":64}]"));
            }
            try{GhastStock.snapshot(quote,cloud,true);throw new AssertionError("accepted packaged allocation: "+evidence);}
            catch(IllegalStateException expected){check(expected.getMessage().contains("整盒"),"unexpected rejection");}
            row.remove(evidence);
        }
    }
    public static void main(String[] args)throws Exception{
        shulkerMaterials();
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();var cloud=FlightClient.instance().cloud;
        // Supply allocation reads vanilla item metadata. Supply a client shell without a constructor,
        // renderer, world, connection or window; the transport below remains entirely offline.
        var unsafeField=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");unsafeField.setAccessible(true);
        var clientField=net.minecraft.client.Minecraft.class.getDeclaredField("instance");clientField.setAccessible(true);
        clientField.set(null,((sun.misc.Unsafe)unsafeField.get(null)).allocateInstance(net.minecraft.client.Minecraft.class));
        var whiteConcrete=net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("minecraft:white_concrete"));
        check(whiteConcrete!=Items.AIR,"white concrete is missing from the runtime registry");
        var race=start();set(race,"submitted",false);set(race,"stage","craft");set(race,"craftItem","minecraft:stone");cloud.pendingCraft="minecraft:stone ×64";cloud.deferMe=true;
        race.tick();check((boolean)get(race,"waiting"),"craft task query did not wait for its actual response");
        cloud.craftNotice=new HubCraftReply.Notice(1,"now","minecraft:stone",cloud.owner(),HubCraftReply.Kind.SUCCESS,"合成完成：石头 ×64");race.tick();
        check(race.stage().equals("craftStock"),"completion before query response did not begin stock reconciliation");cloud.completeMe();
        check(get(race,"fatal").equals("")&&get(race,"error").equals("")&&race.stage().equals("craftStock"),"late task-state response was transformed into a stock quote after a craft receipt changed the stage");
        cloud.deferMe=false;cloud.pendingCraft="";cloud.craftNotice=new HubCraftReply.Notice(0,"","","",HubCraftReply.Kind.OTHER,"");
        // 26.3 loads item components from datapacks; this offline fixture needs only vanilla stack limits.
        var redBox=net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_shulker_box"));
        for(var item:List.of(Items.STONE,Items.LANTERN,whiteConcrete,Items.OAK_SIGN,Items.SHULKER_BOX,redBox,Items.BLACKSTONE,Items.SPRUCE_STAIRS,Items.BUCKET)){
            var holder=item.builtInRegistryHolder();try{
                var bound=holder.getClass().getMethod("areComponentsBound");
                if(!(boolean)bound.invoke(holder))holder.getClass().getMethod("bindComponents",net.minecraft.core.component.DataComponentMap.class).invoke(holder,net.minecraft.core.component.DataComponentMap.builder().set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE,item==Items.OAK_SIGN || item==Items.BUCKET?16:item==Items.SHULKER_BOX || item==redBox?1:64).build());
            }catch(NoSuchMethodException olderRuntime){}
        }
        var delayed=start();delayed.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共64个。");delayed.tick();check(delayed.pending()&&!delayed.ready(),"completion message acknowledged items before pickup");
        var window=get(delayed,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-2000);set(window,"noticeAt",System.currentTimeMillis()-2000);set(window,"changeAt",System.currentTimeMillis()-2000);GhastInventory.have=Map.of(Items.STONE,64L);delayed.tick();check(delayed.pending(),"new pickup did not observe stability");stableFull(delayed);check(delayed.ready()&&!delayed.pending()&&cloud.posts==0,"actual full pickup did not wake the 15-second wait safely");
        var noReceipt=start();noReceipt.tick();window=get(noReceipt,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(noReceipt,"next",0L);noReceipt.tick();check(noReceipt.pending(),"idle alone closed an old order");
        set(window,"idleAt",System.currentTimeMillis()-31000);set(window,"changeAt",System.currentTimeMillis()-31000);set(noReceipt,"next",0L);noReceipt.tick();check(noReceipt.pending()&&cloud.posts==0,"unknown delivery was resubmitted");try{noReceipt.tick();throw new AssertionError("unconfirmed order did not report a bounded failure");}catch(IllegalStateException expected){check(expected.getMessage().contains("原单已保留"),"failure lost original-order advice");}
        var partial=start();partial.message("[16:17:36] [私聊] [XMCBot01 ➥ Fixture] 石头 仓库实际库存不足，少取 32 个；只扣除实际交付数量。");GhastInventory.have=Map.of(Items.STONE,32L);partial.tick();window=get(partial,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"noticeAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-2000);set(partial,"next",0L);partial.tick();check(partial.pending()&&cloud.posts==0,"recent partial pickup closed before grace expired");
        GhastInventory.have=Map.of(Items.STONE,64L);partial.tick();stableFull(partial);check(partial.ready(),"remaining delayed items were not accepted");
        var busy=start();cloud.busyFlag=true;GhastInventory.have=Map.of(Items.STONE,64L);busy.tick();check((long)get(busy,"receivedAt")>0&&GhastBuilder.events.contains("delivery_materials_observed"),"busy HTTP hid actual pickup observation");cloud.busyFlag=false;stableFull(busy);check(busy.ready(),"pickup after busy request did not complete");
        var original=start();original.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共64个。");var saved=original.checkpoint();var recovered=GhastSupply.recover(saved);recovered.tick();check(recovered.pending()&&!recovered.ready()&&cloud.posts==0,"reconnect reused stale elapsed time to close an uncollected order");
        var oldPartial=start().checkpoint();oldPartial.addProperty("fatal","机器人任务已结束，但实物仍未收齐，原单已保留，未补发 · 已收 32/64 · ");
        long originalStart=System.currentTimeMillis()-7200000;oldPartial.addProperty("started",originalStart);
        GhastInventory.have=Map.of(Items.STONE,32L);int reads=cloud.requests;var review=GhastSupply.recover(oldPartial);review.tick();
        check(review.pending()&&cloud.requests>reads&&cloud.posts==0,"saved partial timeout blocked fresh original-order review");
        check(get(review,"error").equals("")&&get(review,"started").equals(originalStart),"two-hour-old original immediately timed out a fresh review or lost its audit timestamp");
        window=get(review,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(review,"next",0L);review.tick();
        check(review.pending()&&!review.ready()&&cloud.posts==0,"recovered unknown legacy order closed without acknowledgement");
        review.confirmLegacyPartial("");cloud.active=true;set(review,"next",0L);review.tick();
        check(review.pending()&&!review.ready()&&cloud.posts==0,"manual legacy review bypassed active-task check");
        cloud.active=false;set(review,"next",0L);review.tick();check(review.pending(),"manual legacy review skipped pickup grace");
        window=get(review,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(review,"next",0L);review.tick();
        check(review.ready()&&!review.pending()&&cloud.posts==0&&GhastBuilder.events.contains("partial_delivery_closed"),"acknowledged legacy partial did not close with verified pickup and no resubmit");
        var lostConfirmation=GhastSupply.recover(oldPartial);lostConfirmation.confirmLegacyPartial("");lostConfirmation=GhastSupply.recover(lostConfirmation.checkpoint());
        check(!(boolean)get(lostConfirmation,"legacyPartialConfirmed"),"manual legacy acknowledgement survived an unverified restart");
        var failedOriginal=oldPartial.deepCopy();failedOriginal.addProperty("deliveryKind","FAILED");failedOriginal.addProperty("fatal","操作失败：实物恢复未完成");failedOriginal.addProperty("statusNeedsReview",true);
        var failure=GhastSupply.recover(failedOriginal);
        try{failure.confirmLegacyPartial("");throw new AssertionError("failed original could be acknowledged as a partial delivery");}catch(IllegalStateException expected){}
        try{failure.tick();throw new AssertionError("persisted task failure was cleared on resume");}catch(IllegalStateException expected){check(expected.getMessage().contains("恢复未完成"),"failed original lost its reason");}
        var trackedPartial=oldPartial.deepCopy();trackedPartial.addProperty("trackedRequest",true);trackedPartial.addProperty("requestId",UUID.randomUUID().toString());
        try{GhastSupply.recover(trackedPartial).confirmLegacyPartial(trackedPartial.get("requestId").getAsString());throw new AssertionError("manual legacy review bypassed tracked receipt verification");}catch(IllegalStateException expected){}
        ReturnedWithdrawalTest.run(java.nio.file.Path.of(args[0]));
        failedReviewedOrder();trackedSnapshotFailure();capturedCushionOrder(java.nio.file.Path.of(args[0]));capturedCraftWindowOrder(java.nio.file.Path.of(args[0]));cathedralOriginal();
        var captured=oldPartial.deepCopy();var quantities=new com.google.gson.JsonObject();quantities.addProperty("minecraft:stone",566);quantities.addProperty("minecraft:oak_fence",63);captured.add("expected",quantities);
        captured.addProperty("looseOnly",true);captured.add("receiptBaseline",captured.get("baseline").deepCopy());
        captured.addProperty("fatal","机器人任务已结束，但实物仍未收齐，原单已保留，未补发 · 已收 566/629 · ");
        GhastInventory.have=Map.of(Items.STONE,566L);var withoutAck=GhastSupply.recover(captured);withoutAck.tick();
        var shortWindow=get(withoutAck,"deliveryWindow");long quiet=System.currentTimeMillis()-31000;
        set(shortWindow,"idleAt",quiet);set(shortWindow,"changeAt",quiet);set(withoutAck,"next",0L);withoutAck.tick();
        try{withoutAck.tick();throw new AssertionError("unacknowledged 566/629 closed automatically");}
        catch(IllegalStateException mismatch){check(mismatch.getMessage().contains("566/629") && withoutAck.pending() && !withoutAck.ready() && cloud.posts==0,"566/629 mismatch lost original");}
        GhastInventory.have=Map.of(Items.STONE,566L);var legacy629=GhastSupply.recover(captured);legacy629.confirmLegacyPartial("");legacy629.tick();
        check((long)get(legacy629,"receivedCount")==566&&legacy629.pending(),"captured 566/629 original lost its actual receipt or skipped fresh review");
        window=get(legacy629,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(legacy629,"next",0L);legacy629.tick();
        check(legacy629.ready()&&!legacy629.pending()&&cloud.posts==0&&GhastInventory.have.getOrDefault(Items.OAK_FENCE,0L)==0,"captured legacy partial did not close or invented the missing 63 fences");
        GhastInventory.have=Map.of(Items.STONE,32L);var interruptedReview=GhastSupply.recover(oldPartial);interruptedReview.confirmLegacyPartial("");cloud.meFailures=1;interruptedReview.tick();
        check(interruptedReview.pending()&&!get(interruptedReview,"error").equals(""),"temporary review query failure was hidden");
        set(interruptedReview,"next",0L);interruptedReview.tick();check(interruptedReview.stage().equals("receive")&&interruptedReview.pending()&&interruptedReview.status().contains("1/3"),"read failure abandoned the original receipt review");
        set(interruptedReview,"next",0L);interruptedReview.tick();check(interruptedReview.stage().equals("receive")&&get(interruptedReview,"fatal").equals(""),"confirmed legacy review lost its confirmation after an HTTP retry");
        window=get(interruptedReview,"deliveryWindow");set(window,"idleAt",System.currentTimeMillis()-6000);set(window,"changeAt",System.currentTimeMillis()-6000);set(interruptedReview,"next",0L);interruptedReview.tick();
        check(interruptedReview.ready()&&cloud.posts==0,"temporary query failure prevented acknowledged partial settlement or resubmitted it");
        var expiredReview=GhastSupply.recover(oldPartial);expiredReview.confirmLegacyPartial("");cloud.active=true;set(expiredReview,"reviewStarted",System.currentTimeMillis()-300001);expiredReview.tick();
        check(expiredReview.pending()&&expiredReview.checkpoint().get("statusNeedsReview").getAsBoolean(),"a genuinely stalled five-minute review was left running");
        try{expiredReview.tick();throw new AssertionError("five-minute review timeout did not pause");}catch(IllegalStateException expected){check(expected.getMessage().contains("五分钟"),"review timeout lost its bounded pause reason");}
        cloud.active=false;var retryReview=GhastSupply.recover(expiredReview.checkpoint());retryReview.tick();
        check(retryReview.pending()&&get(retryReview,"error").equals("")&&get(retryReview,"fatal").equals(""),"retry of a timed-out review immediately failed again");
        GhastInventory.have=Map.of(Items.STONE,566L);var arriving629=GhastSupply.recover(captured);arriving629.confirmLegacyPartial("");arriving629.tick();
        GhastInventory.have=Map.of(Items.STONE,566L,Items.OAK_FENCE,63L);arriving629.tick();stableFull(arriving629);
        check(arriving629.ready()&&!arriving629.pending()&&cloud.posts==0&&get(arriving629,"started").equals(originalStart),"late delivery after legacy confirmation failed full physical reconciliation or rewrote the original timestamp");
        GhastInventory.have=Map.of(Items.STONE,566L);var timed629=GhastSupply.recover(captured);timed629.confirmLegacyPartial("");long resumedAt=System.currentTimeMillis();
        while(!timed629.ready()&&System.currentTimeMillis()-resumedAt<12000){timed629.tick();Thread.sleep(25);}
        long reviewMillis=System.currentTimeMillis()-resumedAt;
        check(timed629.ready()&&!timed629.pending()&&reviewMillis>=5000&&reviewMillis<12000&&cloud.posts==0,"real-time review of an expired 566/629 original did not settle safely within its fresh pickup window");
        System.out.println("REAL_TIME_LEGACY_REVIEW_OK elapsedMs="+reviewMillis+" expected=629 received=566 missingFences=63 originalResubmissions="+cloud.posts);
        var inventory=new com.google.gson.JsonObject();var rows=new com.google.gson.JsonArray();inventory.add("items",rows);
        var empty=new com.google.gson.JsonObject();empty.addProperty("itemId","minecraft:shulker_box");empty.addProperty("itemKey","minecraft:shulker_box|"+"a".repeat(40));empty.addProperty("available",2);empty.addProperty("nbtJson","null");empty.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");empty.add("shulkerContents",new com.google.gson.JsonArray());rows.add(empty);
        var named=empty.deepCopy();named.addProperty("itemKey","minecraft:shulker_box|"+"b".repeat(40));named.addProperty("metaJson","{\"components\":[{\"type\":\"custom_name\",\"data\":\"纪念盒\"}]}");rows.add(named);
        var filled=empty.deepCopy();filled.addProperty("itemKey","minecraft:shulker_box|"+"c".repeat(40));filled.getAsJsonArray("shulkerContents").add(new com.google.gson.JsonObject());rows.add(filled);
        cloud.offlineInventory=inventory;cloud.mutations=0;GhastBuilder.allowNewIntent=true;GhastBuilder.persisted=0;GhastInventory.have=Map.of();var boxes=GhastSupply.emptyBoxes(2);boxes.tick();boxes.tick();boxes.tick();
        check(boxes.pending()&&cloud.mutations==1&&GhastBuilder.persisted==1&&!boxes.ready(),"empty-box request bypassed durable original order");
        boxes.message("[XMCBot01 ➥ Fixture] 椰汁橙 取货完成：1种物品，共2个。");check(!boxes.ready(),"empty boxes trusted receipt before pickup");
        GhastInventory.have=Map.of(Items.SHULKER_BOX,2L);boxes.tick();stableFull(boxes);check(boxes.ready()&&!boxes.pending(),"empty-box pickup was not reconciled");
        cloud.quoteShortage=true;var changed=GhastSupply.emptyBoxes(2);changed.tick();changed.tick();check(changed.ready()&&!changed.pending()&&cloud.mutations==1,"optional empty-box shortage submitted or broke construction fallback");
        cloud.quoteShortage=false;cloud.offlineInventory=new com.google.gson.JsonObject();var unavailable=GhastSupply.emptyBoxes(2);unavailable.tick();check(unavailable.ready()&&!unavailable.pending()&&cloud.mutations==1,"unavailable empty box did not fall back safely");
        var merged=allocation(Items.STONE,128,54,4,10,40,60);
        check(((Map<Item,Long>)get(merged,"expected")).get(Items.STONE)==74L&&((Map<String,Long>)get(merged,"order")).size()==2,"compatible rows or carried partial stack were charged twice");
        var bounded=allocation(Items.STONE,1000,0,5,0,40,60,200);
        check(((Map<Item,Long>)get(bounded,"expected")).get(Items.STONE)==128L,"bulk receipt exceeded two real pickup slots or stopped before filling them");
        var floor=Map.of(whiteConcrete,6000L);
        var floorBatch=GhastWorkBatch.plan(floor,floor,GhastMaterialWindow.receiptSlots(27),i->i.getDefaultInstance().getMaxStackSize());
        var concrete=allocation(true,whiteConcrete,floorBatch.get(whiteConcrete),0,27,0,6000);
        check(((Map<Item,Long>)get(concrete,"expected")).get(whiteConcrete)==1536L,"white-concrete floor still stopped at 256 rather than the 24 usable receipt slots");
        check(((Map<String,Long>)get(concrete,"order")).values().stream().mapToLong(Long::longValue).sum()==1536L,"bulk material plan was truncated when creating the warehouse order");
        concrete=allocation(true,whiteConcrete,412,0,27,0,6000);
        check(((Map<Item,Long>)get(concrete,"expected")).get(whiteConcrete)==412L,"last floor batch filled the backpack beyond actual remaining demand");
        var signs=allocation(Items.OAK_SIGN,32,12,4,4,10,20);
        check(((Map<Item,Long>)get(signs,"expected")).get(Items.OAK_SIGN)==20L,"non64 stack receipt failed to fill partial and new stacks safely");
        var noEmpty=allocation(Items.STONE,64,56,0,8,100);
        check(((Map<Item,Long>)get(noEmpty,"expected")).get(Items.STONE)==8L,"partial stack receipt required a nonexistent new slot or overflowed");
        GhastInventory.boxed=Map.of(Items.STONE,900L);
        var direct=allocation(true,Items.STONE,128,54,4,10,40,60);
        check(((Map<Item,Long>)get(direct,"expected")).get(Items.STONE)==74L,"direct pickup credited boxed stock instead of filling loose working inventory");
        var request=GhastStock.request(Map.of(Items.STONE,128L),cloud,false);
        check(request.getAsJsonArray("items").get(0).getAsJsonObject().get("amount").getAsLong()==74L&&request.getAsJsonArray("items").get(0).getAsJsonObject().get("looseOnly").getAsBoolean(),"net quote lost loose delivery mode");
        check(GhastStock.request(Map.of(Items.STONE,128L),cloud).getAsJsonArray("items").isEmpty(),"legacy boxed inventory policy changed");
        var quote=new com.google.gson.JsonObject();var allocations=new com.google.gson.JsonArray();quote.add("allocations",allocations);
        var row=new com.google.gson.JsonObject();row.addProperty("itemId","minecraft:stone");row.addProperty("requestItemId","minecraft:stone");row.addProperty("itemKey","minecraft:stone|"+"d".repeat(40));row.addProperty("amount",74);row.addProperty("nbtJson","null");row.addProperty("metaJson","{\"metadata\":0,\"components\":[]}");allocations.add(row);
        var requests=new com.google.gson.JsonArray();var quoted=new com.google.gson.JsonObject();quoted.addProperty("itemId","minecraft:stone");quoted.add("itemKey",row.get("itemKey"));quoted.addProperty("amount",74);requests.add(quoted);quote.add("requests",requests);quote.add("shortage",new com.google.gson.JsonArray());quote.add("shortages",new com.google.gson.JsonArray());
        var boxedQuote=quote.deepCopy();boxedQuote.getAsJsonArray("allocations").get(0).getAsJsonObject().addProperty("itemId","minecraft:shulker_box");
        try{GhastStock.snapshot(boxedQuote,cloud,true);throw new AssertionError("direct stock accepted whole-box delivery");}catch(IllegalStateException expected){check(expected.getMessage().contains("尚未提交取货"),"whole-box refusal lost actionable explanation");}
        cloud.offlineQuote=quote;cloud.directMode=true;cloud.mutations=0;
        direct=GhastSupply.direct(Map.of(Items.STONE,128L),false);
        for(int i=0;i<5;i++)direct.tick();
        check(direct.pending()&&cloud.mutations==1&&cloud.lastBody.getAsJsonArray("items").get(0).getAsJsonObject().get("amount").getAsLong()==74L,"direct quote/submit did not dispatch the exact net material quantity once");
        var directSaved=direct.checkpoint();var directRecovered=GhastSupply.recover(directSaved);directRecovered.tick();
        check(directRecovered.pending()&&(long)get(directRecovered,"receivedCount")==0,"recovered direct receipt mistook existing boxed material for delivery");
        GhastInventory.have=Map.of(Items.STONE,118L);GhastInventory.boxed=Map.of(Items.STONE,836L);directRecovered.tick();
        check((long)get(directRecovered,"receivedCount")==0,"moving existing material out of a carried box was credited as a bot delivery");
        GhastInventory.have=Map.of(Items.STONE,192L);directRecovered.tick();stableFull(directRecovered);
        check(directRecovered.ready()&&!directRecovered.pending()&&cloud.mutations==1,"direct physical delivery failed to close or resubmitted its original order");
        var tracked=directSaved.deepCopy();
        var id=UUID.randomUUID().toString();tracked.addProperty("trackedRequest",true);tracked.addProperty("requestId",id);
        tracked.addProperty("stage","uncertain");tracked.addProperty("started",System.currentTimeMillis()-310000);
        tracked.addProperty("statusNeedsReview",true);tracked.addProperty("fatal","原取货单超过五分钟仍未结清");
        GhastInventory.have=Map.of(Items.STONE,54L);GhastInventory.boxed=Map.of(Items.STONE,900L);
        cloud.trackedStatus="running";int mutations=cloud.mutations;
        var trackedDelivery=GhastSupply.recover(tracked);trackedDelivery.tick();
        check(trackedDelivery.pending()&&cloud.mutations==mutations,"running original was resubmitted");
        cloud.trackedStatus="delivered";cloud.delivered=74;set(trackedDelivery,"next",0L);trackedDelivery.tick();
        check(trackedDelivery.pending()&&trackedDelivery.checkpoint().has("serverDelivered"),"receipt closed before physical pickup");
        GhastInventory.have=Map.of(Items.STONE,90L);trackedDelivery.tick();check(trackedDelivery.pending(),"partial physical pickup closed full tracked order");
        GhastInventory.have=Map.of(Items.STONE,128L);trackedDelivery.tick();stableFull(trackedDelivery);
        check(trackedDelivery.ready()&&!trackedDelivery.pending()&&cloud.mutations==mutations,"verified physical receipt failed to settle original");
        GhastInventory.have=Map.of(Items.STONE,54L);
        var early=GhastSupply.recover(tracked);cloud.trackedStatus="running";GhastInventory.have=Map.of(Items.STONE,128L);
        early.tick();stableFull(early);check(early.pending()&&!early.ready()&&cloud.mutations==mutations,"physical items closed an active tracked original");
        set(early,"next",0L);cloud.trackedStatus="delivered";cloud.delivered=25;early.tick();set(early,"next",0L);
        try{early.tick();throw new AssertionError("unrelated pickup covered a conflicting physical receipt");}
        catch(IllegalStateException mismatch){check(early.pending()&&mismatch.getMessage().contains("不一致"),"receipt mismatch lost original");}
        GhastInventory.have=Map.of(Items.STONE,54L);
        cloud.trackedStatus="not_found";var absent=GhastSupply.recover(tracked);absent.tick();
        check(cloud.mutations==mutations&&absent.stage().equals("requote"),"status callback continued after pause");
        absent.tick();
        check(cloud.mutations==mutations&&absent.stage().equals("replay"),"quote callback submitted an order while paused");
        absent.tick();
        check(cloud.mutations==mutations+1&&cloud.submittedIds.equals(List.of(id)),"ambiguous submit was retried with a new key");
        var replay=absent.checkpoint();replay.addProperty("stage","uncertain");var again=GhastSupply.recover(replay);again.tick();
        check(again.pending()&&cloud.mutations==mutations+1,"same original was submitted a second time after restart");
        var noTotal=directSaved.deepCopy();noTotal.remove("receiptBaseline");
        try{GhastSupply.recover(noTotal);throw new AssertionError("direct original order without a total baseline could be falsely reconciled");}catch(IllegalStateException expected){}
        directSaved.addProperty("looseOnly","true");
        try{GhastSupply.recover(directSaved);throw new AssertionError("ambiguous persisted delivery mode accepted");}catch(IllegalStateException expected){}
        cloud.offlineQuote=null;cloud.directMode=false;
        var old=start().checkpoint();old.remove("looseOnly");var legacy=GhastSupply.recover(old);GhastInventory.boxed=Map.of(Items.STONE,64L);legacy.tick();stableFull(legacy);
        check(legacy.ready(),"older pending boxed order could no longer reconcile after the upgrade");
        GhastInventory.boxed=Map.of();
        GhastInventory.empty=36;GhastInventory.room=Map.of();GhastInventory.have=Map.of();
        var activity=start();set(activity,"stage","craft");set(activity,"craftItem","minecraft:stone");
        check(activity.activity().equals("craft"),"remote query hid crafting behind generic waiting");
        String unchanged=activity.activityProgress();set(activity,"retryUntil",System.currentTimeMillis()+90000);
        check(activity.activityProgress().equals(unchanged),"a retry countdown disguised stalled crafting as new progress");
        set(activity,"stage","receive");set(activity,"receivedCount",32L);
        check(activity.activity().equals("delivery")&&!activity.activityProgress().equals(unchanged),"real received materials did not advance remote activity");
        cloud.offlineInventory=null;cloud.offlineQuote=null;cloud.mutations=0;GhastBuilder.events.clear();
        var shortage=stockCheck(Map.of(Items.STONE,64L),Map.of(),Map.of(),true,null);shortage.tick();
        check(shortage.ready()&&cloud.mutations==0&&GhastBuilder.events.contains("materials_shortage_warning"),"whole-project shortage blocked start or submitted an order");
        var partialDemand=new LinkedHashMap<Item,Long>();partialDemand.put(Items.STONE,64L);partialDemand.put(whiteConcrete,32L);
        var usable=stockCheck(partialDemand,Map.of(whiteConcrete,8L),Map.of(Items.STONE,32L),false,partialDemand);usable.tick();
        check(usable.stage().equals("allocate")&&cloud.mutations==0,"partially stocked current route was rejected");usable.tick();
        check(usable.stage().equals("quote")&&((Map<?,Long>)get(usable,"order")).values().stream().mapToLong(Long::longValue).sum()==32,"partial route did not prepare exactly the available stock");
        var exhausted=stockCheck(partialDemand,Map.of(),Map.of(whiteConcrete,32L),false,Map.of(Items.STONE,64L));
        cloud.offlineQuote=stockQuote(Map.of(Items.STONE,64L),Map.of(),Map.of());
        for(int i=1;i<=3;i++){
            exhausted.tick();check(exhausted.status().contains("缺料复查（"+i+"/3）"),"missing current materials failed to recheck");
            set(exhausted,"next",0L);exhausted.tick();
            var requested=cloud.lastBody.getAsJsonArray("items");check(requested.size()==1&&requested.get(0).getAsJsonObject().get("amount").getAsInt()==64,"retry used empty or future-layer demand");
        }
        try{exhausted.tick();throw new AssertionError("future-layer stock kept an exhausted current route running beyond three rechecks");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("已复查 3 次")&&expected.getMessage().contains("minecraft:stone ×64")&&expected.getMessage().contains("合成能力尚未确认")&&cloud.mutations==0,"exhaustion lost material, amount, craft diagnosis or retry count");}
        var restocked=stockCheck(Map.of(Items.STONE,64L),Map.of(),Map.of(Items.STONE,64L),false,Map.of(Items.STONE,64L));restocked.tick();restocked.tick();
        check(restocked.stage().equals("quote"),"restocking could not prepare the same unfinished route again");
        var lookahead=new LinkedHashMap<Item,Long>();lookahead.put(whiteConcrete,320L);lookahead.put(Items.STONE,448L);
        var prioritized=stockCheck(lookahead,Map.of(Items.STONE,50L),Map.of(Items.STONE,600L,whiteConcrete,600L),false,Map.of(Items.STONE,384L));
        GhastInventory.empty=9;GhastInventory.room=Map.of(Items.STONE,14);
        prioritized.tick();prioritized.tick();
        check(get(prioritized,"expected").equals(Map.of(Items.STONE,334L,whiteConcrete,64L)),"optional materials stole essential slots, or existing stone/merge room was counted twice");
        retryQueries();shortageToPickup();terminalReceipts();
        GhastQuoteSafetyTest.run(java.nio.file.Path.of(args[0]));
        queuedDelivery();
        BuildReturnsTest.run(quote.deepCopy());
        ReturnedWithdrawalTest.live(quote.deepCopy());
        System.out.println("Passed actual GhastSupply receipts, shortage-only preflight warnings, partial route pickup, bounded restock and query recovery, and original-order recovery");
    }
    static void terminalReceipts()throws Exception{
        var cloud=FlightClient.instance().cloud;var saved=start().checkpoint();String id=UUID.randomUUID().toString();
        saved.addProperty("stage","uncertain");saved.addProperty("requestId",id);saved.addProperty("trackedRequest",true);
        saved.getAsJsonObject("order").addProperty("minecraft:stone|"+"a".repeat(40),64);
        int writes=cloud.mutations;
        for(String state:List.of("no_delivery","delivered")){
            cloud.trackedStatus=state;
            for(String raw:List.of("null","{}","{\"delivered\":null}","{\"delivered\":{}}","{\"delivered\":\"[]\"}","{\"delivered\":[]}")){
                cloud.statusReceipt=JsonParser.parseString(raw);var original=GhastSupply.recover(saved);original.tick();var checkpoint=original.checkpoint();
                check(original.pending() && !original.ready() && cloud.mutations==writes && checkpoint.get("requestId").getAsString().equals(id)
                    && checkpoint.get("order").equals(saved.get("order")),"status poll changed original withdrawal");
                if(raw.equals("{\"delivered\":[]}")){
                    check((boolean)get(original,"hasServerReceipt") && checkpoint.getAsJsonObject("serverDelivered").isEmpty() && original.stage().equals("receive"),"explicit empty receipt was not recognized");
                }else{
                    check(!(boolean)get(original,"hasServerReceipt") && !checkpoint.has("serverDelivered") && checkpoint.get("statusNeedsReview").getAsBoolean(),"damaged receipt credited as zero delivery: "+raw);
                    try{original.tick();throw new AssertionError("damaged receipt escaped review");}catch(IllegalStateException expected){check(expected.getMessage().contains("receipt.delivered"),"unclear receipt error");}
                    check(GhastSupply.recover(checkpoint).pending() && cloud.mutations==writes,"damaged receipt lost the original on restart");
                }
            }
        }
        cloud.statusReceipt=null;System.out.println("TERMINAL_RECEIPTS_OK missing/non-array retain original; explicit [] recognized");
    }
}
