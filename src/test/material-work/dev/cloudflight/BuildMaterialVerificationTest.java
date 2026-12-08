package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.util.*;

/** A completed craft must not depend on recursively planning every other project material. */
public final class BuildMaterialVerificationTest {
    static final String WALL="minecraft:sandstone_wall",NEXT="minecraft:sandstone_stairs";
    static final HubWarehouse cloud=FlightClient.instance().cloud;
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static JsonObject quote(long walls,long stairs){
        var result=BuildMaterialWorkTest.json("{\"requests\":[{\"itemId\":\"minecraft:sandstone_wall\",\"amount\":2952},{\"itemId\":\"minecraft:sandstone_stairs\",\"amount\":100}],\"allocated\":[],\"shortages\":[],\"craft\":[]}");
        for(var entry:Map.of(WALL,walls,NEXT,stairs).entrySet()){
            long required=entry.getKey().equals(WALL)?2952:100,stock=Math.min(required,entry.getValue());var row=new JsonObject();row.addProperty("itemId",entry.getKey());row.addProperty("amount",stock);result.getAsJsonArray("allocated").add(row);
            if(stock<required){var shortage=new JsonObject();shortage.addProperty("itemId",entry.getKey());shortage.addProperty("missing",required-stock);result.getAsJsonArray("shortages").add(shortage);var craft=BuildMaterialWorkTest.json("{\"status\":\"planned\",\"ownerUuid\":\"owner-a\",\"plan\":{\"inventoryUses\":[]}}");craft.addProperty("itemId",entry.getKey());craft.addProperty("amount",required-stock);result.getAsJsonArray("craft").add(craft);}
        }return result;
    }
    static BuildMaterialWork start(String only)throws Exception {
        BuildMaterialWorkTest.start();cloud.quote=quote(503,0);var work=new BuildMaterialWork(BuildProjects.project,BuildMaterialWorkTest.json("{\"owner\":\"owner-a\",\"materials\":{\"minecraft:sandstone_wall\":2952,\"minecraft:sandstone_stairs\":100},\"inventoryBaseline\":{}}"),only);BuildMaterialWorkTest.steps(work,2);check(cloud.commands==1&&cloud.craftedItem.equals(WALL)&&cloud.craftedAmount==2449,"wall fixture did not dispatch original 2449 request");return work;
    }
    static JsonObject action(){return BuildProjects.store.action(BuildProjects.project.id());}
    static void retryNow(BuildMaterialWork work)throws Exception {var poll=BuildMaterialWork.class.getDeclaredField("nextPoll");poll.setAccessible(true);poll.setLong(work,0);work.tick();}
    public static void run()throws Exception {
        String receipt="合成完成：砂岩墙 ×2449，所有分单均已回原云仓并记账。本单实际新增 2454。";
        var single=start(WALL);cloud.planFailures=4;cloud.quote=quote(2957,0);cloud.complete(receipt);BuildMaterialWorkTest.steps(single,2);
        check(single.done()&&cloud.commands==1&&!action().get("pending").getAsBoolean()&&action().get("outcome").getAsString().equals("covered"),"full-plan outage prevented light verification of completed sandstone walls");
        check(cloud.planFailures==4&&cloud.readRoutes.getLast().equals("/api/inventory/query"),"single-item verification still invoked a full recursive plan");
        check(action().get("message").getAsString().equals(receipt),"successful split-order receipt was lost");
        var next=start("");cloud.planFailures=4;cloud.quote=quote(2957,0);cloud.complete(receipt);BuildMaterialWorkTest.steps(next,2);
        check(!next.done()&&!action().get("pending").getAsBoolean()&&action().get("outcome").getAsString().equals("covered"),"next plan was attempted before closing the verified original");
        for(int i=0;i<4;i++)retryNow(next);
        check(next.done()&&cloud.commands==1&&next.status().contains("本单已核对完成")&&!action().get("pending").getAsBoolean(),"later planning failure relabelled verified walls as unconfirmed or recrafted them");
        var pending=start(WALL);cloud.stockFailures=4;cloud.quote=quote(2957,0);cloud.complete(receipt);BuildMaterialWorkTest.steps(pending,2);
        var durable=new BuildProjectData(BuildMaterialWorkTest.file).action(BuildProjects.project.id());
        check(durable.get("pending").getAsBoolean()&&durable.get("outcome").getAsString().equals("completion_unverified")&&durable.get("message").getAsString().equals(receipt),"completion receipt was not durable before stock verification");
        for(int i=0;i<3;i++)retryNow(pending);
        check(pending.done()&&cloud.commands==1&&action().get("pending").getAsBoolean()&&pending.status().contains("已收到完成回执"),"stock outage discarded receipt/intent or replayed crafting");
        var unmatched=start(WALL);cloud.complete(receipt);cloud.craftedItem=NEXT;BuildMaterialWorkTest.steps(unmatched,2);check(action().get("pending").getAsBoolean()&&!action().has("receiptAt")&&cloud.commands==1,"another material's receipt was attached to sandstone-wall intent");
        var deadline=BuildMaterialWork.class.getDeclaredField("deadline");deadline.setAccessible(true);deadline.setLong(unmatched,0);unmatched.tick();check(unmatched.done()&&action().get("pending").getAsBoolean(),"unknown original order lost its bounded observation or durable identity");
        var mismatch=start(WALL);cloud.quote=quote(2957,0);cloud.quote.getAsJsonArray("requests").get(0).getAsJsonObject().addProperty("amount",2951);cloud.complete(receipt);BuildMaterialWorkTest.steps(mismatch,2);check(mismatch.done()&&action().get("pending").getAsBoolean()&&cloud.commands==1,"mismatched inventory proof incorrectly resolved the original order");
        System.out.println("Passed sandstone-wall split-order replay: light inventory proof, durable receipt, later-plan outage isolation, bounded verification retries, surplus, receipt identity and quantity guards");
    }
}
