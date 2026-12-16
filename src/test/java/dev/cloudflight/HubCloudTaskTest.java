package dev.cloudflight;

import com.google.gson.*;
import java.io.IOException;

public final class HubCloudTaskTest {
    public static void main(String[] args)throws Exception {
        checkReturnVisit();
        var parallel=JsonParser.parseString("{\"active\":{\"botName\":\"OtherBot\"},\"ownActive\":{\"botName\":\"MyBot\"}}").getAsJsonObject();
        if(!HubCloudApi.ownTask(parallel).getAsJsonObject("active").get("botName").getAsString().equals("MyBot"))throw new AssertionError("wrong bot selected");
        var idle=JsonParser.parseString("{\"active\":{\"botName\":\"OtherBot\"},\"ownActive\":null}").getAsJsonObject();
        if(!HubCloudApi.ownTask(idle).get("active").isJsonNull())throw new AssertionError("another player kept the builder busy");
        var legacy=JsonParser.parseString("{\"active\":{\"botName\":\"LegacyBot\"}}").getAsJsonObject();
        if(!HubCloudApi.ownTask(legacy).getAsJsonObject("active").get("botName").getAsString().equals("LegacyBot"))throw new AssertionError("legacy backend changed");
        for(String malformed:new String[]{"true","4","[]","\"idle\""}) {
            if(HubCloudApi.hasTaskState(JsonParser.parseString("{\"active\":"+malformed+"}").getAsJsonObject()))throw new AssertionError("malformed legacy state accepted for building");
            var data=JsonParser.parseString("{\"ownActive\":"+malformed+"}").getAsJsonObject();
            try{HubCloudApi.ownTask(data);throw new AssertionError("malformed task was treated as idle");}catch(IOException expected){}
        }
        if(HubCloudApi.hasTaskState(new JsonObject())||!HubCloudApi.hasTaskState(idle)||!HubCloudApi.hasTaskState(parallel))throw new AssertionError("missing and idle task states were treated alike");
        System.out.println("Passed caller-task isolation, idle, legacy fallback and malformed-status rejection checks");
    }

    private static void checkReturnVisit() {
        var active = new JsonObject();
        active.addProperty("username","Builder");active.addProperty("targetUsername","Builder");
        active.addProperty("botName","Courier");active.addProperty("requestId","order-123");
        active.addProperty("phase","tpa");active.addProperty("type","withdraw-deposit");
        var next=HubWarehouse.ReturnVisit.afterDelivery(active,"Builder",2000);
        if(next==null || next.matches(active,1000))throw new AssertionError("First visit must not authorize a repeated invitation");
        var leg=new JsonObject();leg.addProperty("leg","return");active.add("progress",leg);
        if(!next.matches(active,1800) || next.matches(active,2001))throw new AssertionError("Return invitation window");
        if(HubWarehouse.ReturnVisit.afterDelivery(active,"Builder",2000)!=null)throw new AssertionError("Return visit cannot grant a third visit");
        for(String key:new String[]{"username","targetUsername","botName","requestId","phase","type","progress"}) {
            var other=active.deepCopy();other.addProperty(key,"unrelated");
            if(next.matches(other,1800))throw new AssertionError("Unverified return visit accepted: "+key);
            other.remove(key);
            if(next.matches(other,1800))throw new AssertionError("Missing return field accepted: "+key);
        }
    }
}
