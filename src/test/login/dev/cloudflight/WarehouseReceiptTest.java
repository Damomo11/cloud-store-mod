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
        mc.connection=null;cloud.tick();
        check(get(cloud,"craftBot").equals(""),"disconnect revokes assignment");
        System.out.println("Passed "+checks+" assigned craft receipt and sender isolation checks");
    }
}
