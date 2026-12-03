package dev.cloudflight;

import com.google.gson.*;
import java.io.IOException;

public final class HubCloudTaskTest {
    public static void main(String[] args)throws Exception {
        var parallel=JsonParser.parseString("{\"active\":{\"botName\":\"OtherBot\"},\"ownActive\":{\"botName\":\"MyBot\"}}").getAsJsonObject();
        if(!HubCloudApi.ownTask(parallel).getAsJsonObject("active").get("botName").getAsString().equals("MyBot"))throw new AssertionError("wrong bot selected");
        var idle=JsonParser.parseString("{\"active\":{\"botName\":\"OtherBot\"},\"ownActive\":null}").getAsJsonObject();
        if(!HubCloudApi.ownTask(idle).get("active").isJsonNull())throw new AssertionError("another player kept the builder busy");
        var legacy=JsonParser.parseString("{\"active\":{\"botName\":\"LegacyBot\"}}").getAsJsonObject();
        if(!HubCloudApi.ownTask(legacy).getAsJsonObject("active").get("botName").getAsString().equals("LegacyBot"))throw new AssertionError("legacy backend changed");
        for(String malformed:new String[]{"true","4","[]","\"idle\""}) {
            var data=JsonParser.parseString("{\"ownActive\":"+malformed+"}").getAsJsonObject();
            try{HubCloudApi.ownTask(data);throw new AssertionError("malformed task was treated as idle");}catch(IOException expected){}
        }
        System.out.println("Passed caller-task isolation, idle, legacy fallback and malformed-status rejection checks");
    }
}
