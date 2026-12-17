package dev.cloudflight;

import com.google.gson.*;
import java.lang.reflect.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;

/** Receipt envelopes and authenticated task assignment, without a game or network. */
public final class WarehouseReceiptTest {
    private static int checks;
    private static void check(boolean value,String reason) {
        if(!value)throw new AssertionError(reason);
        checks++;
    }
    private static void set(HubWarehouse cloud,String name,Object value)throws Exception {
        Field field=HubWarehouse.class.getDeclaredField(name);field.setAccessible(true);field.set(cloud,value);
    }
    private static Object get(HubWarehouse cloud,String name)throws Exception {
        Field field=HubWarehouse.class.getDeclaredField(name);field.setAccessible(true);return field.get(cloud);
    }
    private static void task(HubWarehouse cloud,String actor,String type,String bot)throws Exception {
        var result=JsonParser.parseString("{\"loggedIn\":true,\"user\":{\"username\":\"FixturePlayer\"},\"owners\":[],\"botName\":\"FixtureBot\"}").getAsJsonObject();
        if(actor!=null) {
            var active=new JsonObject();active.addProperty("username",actor);active.addProperty("type",type);active.addProperty("botName",bot);
            result.add("active",active);
        }
        Method accept=HubWarehouse.class.getDeclaredMethod("acceptMe",JsonObject.class);accept.setAccessible(true);accept.invoke(cloud,result);
    }
    public static void main(String[] args)throws Exception {
        var mc=Minecraft.getInstance();mc.connection=new Minecraft.Connection();
        var cloud=new HubWarehouse(new FlightClient(),Files.createTempDirectory("warehouse-receipt-fixture-"));
        set(cloud,"scope","a".repeat(24)+"/fixtureplayer");set(cloud,"self","FixturePlayer");
        set(cloud,"connection",mc.connection);set(cloud,"loggedIn",true);set(cloud,"api",new HubCloudApi("https://localhost"));
        task(cloud,"OtherPlayer","craft","OtherBot");
        check(cloud.constructionTaskProgress().isEmpty(),"other players' tasks cannot suppress this building's stall alert");
        task(cloud,"FixturePlayer","craft","NanKinz1");
        var active=((JsonObject)get(cloud,"me")).getAsJsonObject("active");
        active.addProperty("phase","crafting");active.addProperty("batchIndex",1);active.addProperty("message","合成中，剩余90秒");
        String before=cloud.constructionTaskProgress();
        active.addProperty("message","合成中，剩余30秒");active.addProperty("updatedAt",123456);
        check(before.equals(cloud.constructionTaskProgress()),"poll clocks and countdown text must not become construction progress");
        active.addProperty("batchIndex",2);
        check(!before.equals(cloud.constructionTaskProgress()),"a new confirmed task batch advances the construction activity");
        set(cloud,"craftPending","minecraft:stone ×64");
        String failure="[NanKinz1 ➥ FixturePlayer] 操作失败：crafting table window did not open";
        for(String[] row:new String[][]{{"OtherPlayer","craft","NanKinz1"},{"FixturePlayer","withdraw","NanKinz1"},{"FixturePlayer","craft","Bot.*"}}) {
            task(cloud,row[0],row[1],row[2]);cloud.message(failure);
            check(!cloud.craftPending().isEmpty() && cloud.replies().isEmpty(),"unassigned bot must not end this wait");
        }
        task(cloud,"fixtureplayer","craft","NanKinz1");task(cloud,null,"","");
        cloud.message("[Someone ➥ FixturePlayer] 操作失败：spoof");
        cloud.message("public chat "+failure);
        cloud.message("[NanKinz1 ➥ OtherPlayer] 操作失败：wrong recipient");
        check(cloud.replies().isEmpty(),"only an exact private envelope for this player is accepted");
        cloud.message("[03:02:39] "+failure);
        check(cloud.craftPending().isEmpty(),"assigned worker failure must finish waiting even after task becomes idle");
        check(cloud.status().startsWith("操作失败："),"failure remains visible");
        check((boolean)get(cloud,"inventoryDirty") && (long)get(cloud,"nextPoll")==0,"receipt schedules fresh reconciliation");
        check(get(cloud,"craftBot").equals(""),"completed request revokes assigned sender");
        int replies=cloud.replies().size();cloud.message(failure);
        check(cloud.replies().size()==replies,"old worker is ignored outside its request");
        set(cloud,"craftPending","minecraft:stone ×64");task(cloud,"FixturePlayer","craft","NanKinz1");cloud.endCraftWait();
        check(get(cloud,"craftBot").equals(""),"manual end revokes assignment");
        set(cloud,"craftPending","minecraft:stone ×64");
        cloud.message("[FixtureBot ➥ FixturePlayer] 仓库里已有足够目标物品，无需继续合成。");
        check(cloud.craftPending().isEmpty(),"already sufficient receipt must end waiting");
        set(cloud,"craftPending","minecraft:stone ×64");task(cloud,"FixturePlayer","craft","NanKinz1");
        areaVisits(cloud);
        mc.connection=null;cloud.tick();
        check(get(cloud,"craftBot").equals(""),"disconnect revokes assignment");
        System.out.println("Passed "+checks+" craft, deposit, area visit and sender isolation checks");
    }

    private static void areaVisits(HubWarehouse cloud)throws Exception {
        String id = "approved-area", actor = "FixturePlayer", courier = "FixtureBot";
        var site = new WarehouseArea.Corner(2,64,5);
        var area = new WarehouseArea("minecraft:overworld",java.util.List.of(new WarehouseArea.Region(site,site)));
        var approval = new WarehouseArea.Approval(area,id,"confirmed");
        var visits = new WarehouseArea.Visits(approval,actor,courier);
        cloud.preferences().useBuildStore = true;
        set(cloud,"api",HubCloudApi.sharedWarehouse(HubCloudApi.DEFAULT_ENDPOINT,"cs_sid=fixture"));
        set(cloud,"bot",courier);
        set(cloud,"areaVisits",visits);
        set(cloud,"pendingDeposit",id);
        var present = new java.util.concurrent.atomic.AtomicBoolean(true);
        set(cloud,"areaInRange",(java.util.function.BooleanSupplier) present::get);
        var invitation = new TeleportRequests.Request(courier,TeleportRequests.Direction.COME,"tsl tpa accept test-one");
        check(!cloud.holdAreaRequest(new TeleportRequests.Request("OtherBot",invitation.direction(),invitation.command())),"unrelated sender");
        check(!cloud.holdAreaRequest(new TeleportRequests.Request(courier,TeleportRequests.Direction.TRAVEL,invitation.command())),"reverse travel");
        check(cloud.holdAreaRequest(invitation) && cloud.takeAreaRequest()==null,"hold before fresh order evidence");
        var active = JsonParser.parseString("""
            {"type":"area-deposit","username":"FixturePlayer","targetUsername":"FixturePlayer","botName":"FixtureBot",
             "requestId":"approved-area","phase":"queued","trip":1}
            """).getAsJsonObject();
        var me = JsonParser.parseString("""
            {"loggedIn":true,"user":{"username":"FixturePlayer"},"owners":[],"botName":"FixtureBot","areaDepositVersion":1}
            """).getAsJsonObject();
        var accept = HubWarehouse.class.getDeclaredMethod("acceptMe",JsonObject.class);
        accept.setAccessible(true);
        me.add("active",active);
        accept.invoke(cloud,me);
        check(cloud.takeAreaRequest()==null,"queued never authorizes a teleport");
        active.addProperty("phase","tpa");
        accept.invoke(cloud,me);
        check(invitation.equals(cloud.takeAreaRequest()) && cloud.takeAreaRequest()==null,"accept once after fresh evidence");
        cloud.holdAreaRequest(invitation);
        accept.invoke(cloud,me);
        check(cloud.takeAreaRequest()==null,"one invitation per trip");
        active.addProperty("trip",2);
        var second = new TeleportRequests.Request(courier,invitation.direction(),"tsl tpa accept test-two");
        cloud.holdAreaRequest(second);
        accept.invoke(cloud,me);
        check(second.equals(cloud.takeAreaRequest()),"second visit under same consent");
        active.addProperty("trip",3);
        cloud.holdAreaRequest(second);
        accept.invoke(cloud,me);
        present.set(false);
        check(cloud.takeAreaRequest()==null,"outside the waiting area at dispatch");
        present.set(true);
        for (String field:java.util.List.of("type","username","targetUsername","botName","requestId","phase")) {
            var mismatch = active.deepCopy();
            mismatch.addProperty("trip",4);
            mismatch.addProperty(field,"wrong");
            visits.hold(second,100);
            check(visits.take(mismatch,101)==null,"ignore inconsistent "+field);
        }
        active.addProperty("trip",4);
        visits.hold(second,100);
        check(visits.take(active,13000)==null,"expired request");
        var last = new JsonObject();
        last.addProperty("requestId",id);
        last.addProperty("message","已存入 123 件");
        me.add("active",JsonNull.INSTANCE);
        me.add("lastDeposit",last);
        int old = cloud.replies().size();
        accept.invoke(cloud,me);
        accept.invoke(cloud,me);
        check(cloud.replies().size()==old+1 && cloud.replies().getFirst().equals("已存入 123 件"),"authentic receipt exactly once");
        check(!cloud.areaRunning() && !cloud.holdAreaRequest(invitation),"finished order revokes consent");
    }
}
