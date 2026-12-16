package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.world.item.Items;

/** Sanitized 550-item checkpoint and matching return row, with a deterministic clock. */
public final class ReturnedWithdrawalTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static long now;
    private static void advance(GhastSupply s,long ms){now+=ms;s.tick();}
    public static void live(JsonObject quote){
        var cloud=FlightClient.instance().cloud;var previous=BuildTime.clock;
        try{
            now=6_000_000L;BuildTime.clock=()->now;
            GhastBuilder.allowNewIntent=true;cloud.active=false;cloud.directMode=true;cloud.directItem="minecraft:stone";
            GhastInventory.have=Map.of(Items.STONE,54L);GhastInventory.boxed=Map.of();GhastInventory.empty=12;
            cloud.offlineInventory=new JsonObject();cloud.offlineQuote=quote;cloud.offlineRequote=null;
            quote.addProperty("withdrawRequestVersion",1);cloud.trackedStatus="needs_review";
            String reason="取货固定货源已变化，已停止，未取出任何物品。";
            var receipt=new JsonObject();receipt.addProperty("message",reason);cloud.statusReceipt=receipt;
            int mutations=cloud.mutations;var seen=new HashSet<String>();
            var supply=GhastSupply.direct(Map.of(Items.STONE,128L),false);
            for(int batch=1;batch<=3;batch++){
                String key="minecraft:stone|"+String.valueOf(batch).repeat(40);
                for(String section:List.of("requests","allocations"))quote.getAsJsonArray(section).get(0).getAsJsonObject().addProperty("itemKey",key);
                for(int i=0;i<10&&!supply.pending();i++)advance(supply,500);
                check(supply.pending()&&supply.pendingOrder().equals(Map.of(key,74L))
                    &&seen.add(supply.checkpoint().get("requestId").getAsString()),"reused an old source, id or amount");
                supply.message("[XMCBot01 ➥ Fixture] 操作失败："+reason);
                supply.tick();advance(supply,2000);
                check(supply.pending()&&cloud.mutations==mutations+batch,"chat notice alone reissued the request");
                advance(supply,3500);
                check(!supply.pending()&&supply.ready()==(batch==3),"live refusal failed to replan or exceeded the zero-receipt limit");
            }
            advance(supply,20000);
            check(supply.stopAfterReview()&&cloud.mutations==mutations+3,"unbounded automatic withdrawal");
            System.out.println("LIVE_REFUSAL_OK fresh source, fresh id, net demand, no chat-only resend, bounded retries");
        }finally{BuildTime.clock=previous;GhastBuilder.allowNewIntent=false;}
    }
    public static void run(Path fixtures)throws Exception{
        var f=JsonParser.parseString(Files.readString(fixtures.resolve("returned-loose-550.json"))).getAsJsonObject();
        var saved=f.getAsJsonObject("supply");var status=f.getAsJsonObject("withdrawal");
        var history=f.getAsJsonObject("history");
        var cloud=FlightClient.instance().cloud;var previous=BuildTime.clock;
        var bag=GhastInventory.have;var boxes=GhastInventory.boxed;
        int mutations=cloud.mutations;
        try{
            now=5_000_000L;BuildTime.clock=()->now;
            GhastInventory.have=Map.of(Items.GOLDEN_CARROT,6L,Items.STICK,29L,Items.DARK_OAK_DOOR,1L);
            GhastInventory.boxed=Map.of();
            cloud.trackedStatus=status.get("status").getAsString();cloud.statusReceipt=status.get("receipt");
            cloud.returnHistory=history;cloud.updatedAt=status.get("updatedAt").getAsString();
            cloud.active=true;GhastBuilder.allowNewIntent=true;
            var s=GhastSupply.recover(saved);int reads=cloud.historyReads;
            s.tick();advance(s,7000);
            check(s.pending()&&!s.ready()&&cloud.historyReads==reads,"active task raced return history");
            cloud.active=false;advance(s,1600);s.tick();
            check(s.pending()&&cloud.historyReads==reads+1,"missing return lookup or skipped inventory stability");
            var restart=s.checkpoint();
            s=GhastSupply.recover(restart);advance(s,12000);s.tick();
            check(s.pending()&&cloud.historyReads==reads+2,"restart reused an old idle window");
            advance(s,3600);check(s.pending(),"resolved before five stable seconds");
            advance(s,1600);
            check(!s.pending()&&s.ready()&&!s.checkpoint().has("serverDelivered")
                &&GhastBuilder.events.contains("withdrawal_closed_without_delivery"),"returned batch blocked resume or invented a delivery");
            check(cloud.lastBody.get("requestId").equals(saved.get("requestId")),"looked up a different withdrawal");
            var combined=saved.deepCopy();var transfer=new BuildReturnTransfer(Map.of(Items.BUCKET,1L),false);
            combined.add("returnTransfer",transfer.save());s=GhastSupply.recover(combined);s.tick();s.tick();advance(s,5500);
            check(s.ready()&&!s.pending()&&s.transfer==null,"untouched outgoing items blocked a verified return");
            transfer.sent.put(Items.BUCKET,1L);combined.add("returnTransfer",transfer.save());
            s=GhastSupply.recover(combined);
            try{s.tick();throw new AssertionError("sent deposit bypassed its own receipt");}
            catch(IllegalStateException expected){check(s.pending()&&!s.ready(),"lost the sent deposit");}
            for(String conflict:List.of("botName","playerUuid","createdAt","status","type","actor","target","batch","key","amount","duplicate","empty","ownActive","late","past","receipt")){
                var copy=history.deepCopy();cloud.returnHistory=copy;
                var rows=copy.getAsJsonArray("rows");var row=rows.get(0).getAsJsonObject();
                var checkpoint=saved.deepCopy();var item=row.getAsJsonArray("items").get(0).getAsJsonObject();
                cloud.statusReceipt=status.get("receipt").deepCopy();cloud.omitOwnActive=conflict.equals("ownActive");
                switch(conflict){
                    case "duplicate"->rows.add(row.deepCopy());
                    case "actor","target","batch"->row.getAsJsonObject("details").addProperty(conflict,"2/2");
                    case "key"->item.addProperty("itemKey","unknown");
                    case "amount"->item.addProperty("amount",9999);
                    case "empty"->row.add("items",new JsonArray());
                    case "past"->checkpoint.getAsJsonObject("verifiedDelta").addProperty("minecraft:lantern",1);
                    case "receipt"->cloud.statusReceipt.getAsJsonObject().add("delivered",new JsonArray());
                    case "ownActive","late"->{}
                    default->row.addProperty(conflict,"other");
                }
                s=GhastSupply.recover(checkpoint);s.tick();s.tick();
                if(conflict.equals("late"))GhastInventory.have=Map.of(Items.LANTERN,1L);
                advance(s,7000);GhastInventory.have=Map.of();advance(s,7000);
                check(s.pending()&&!s.ready(),"incorrect return confirmation: "+conflict);
            }
            cloud.omitOwnActive=false;cloud.returnHistory=null;
            cloud.statusReceipt=new JsonObject();cloud.statusReceipt.getAsJsonObject().addProperty("message","取货固定货源已变化，已停止，未取出任何物品。");
            s=GhastSupply.recover(saved);s.tick();advance(s,5500);
            check(!s.pending()&&s.ready(),"explicit pre-pick refusal required a return transaction");
            cloud.statusReceipt=new JsonObject();
            s=GhastSupply.recover(saved);s.tick();advance(s,4000);
            check(s.pending()&&s.checkpoint().get("fatal").getAsString().isEmpty(),"ambiguous status immediately cancelled resume");
            advance(s,30000);check(s.pending()&&!s.checkpoint().get("fatal").getAsString().isEmpty(),"unknown receipt waited without a bound");
            cloud.statusReceipt=status.get("receipt");cloud.returnHistory=history;
            s=GhastSupply.recover(s.checkpoint());s.tick();s.tick();advance(s,5500);
            check(s.ready()&&!s.pending(),"a later confirmed return could not resolve a previous timeout");
            check(cloud.mutations==mutations,"recovery submitted a withdrawal or deposit");
            System.out.println("RETURNED_WITHDRAWAL_550_OK original id, 14 kinds, 132 returned, fresh idle, restart, 16 conflicts, bounded unknown, no writes");
        }finally{
            BuildTime.clock=previous;GhastBuilder.allowNewIntent=false;GhastInventory.have=bag;GhastInventory.boxed=boxes;
            cloud.statusReceipt=cloud.returnHistory=null;cloud.updatedAt=cloud.trackedStatus="";cloud.active=cloud.omitOwnActive=false;
        }
    }
}
