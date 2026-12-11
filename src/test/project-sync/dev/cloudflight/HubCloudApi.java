package dev.cloudflight;
import com.google.gson.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
/** Isolated server boundary. Actual SQL, binding authentication and concurrency run in server/test_building_sync.py. */
public final class HubCloudApi {
    static final Map<String,JsonObject> rows=new LinkedHashMap<>();
    static String writer="",owner="";static int posts;static volatile CountDownLatch entered,release;
    public static final class Rejected extends RuntimeException {public final int status;Rejected(String why){super(why);status=409;}}
    public HubCloudApi(String endpoint,Duration timeout){}public void session(String cookie){}
    JsonObject buildRecords(String route,JsonObject body)throws Exception {
        if(body!=null&&release!=null){entered.countDown();if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("fixture blocked");release=null;}
        synchronized(rows){
            if(body==null){var value=new JsonObject();value.addProperty("owner",owner);var list=new JsonArray();for(var row:rows.values())list.add(row.deepCopy());value.add("projects",list);return value;}
            String id=body.getAsJsonObject("project").get("id").getAsString();var old=rows.get(id);
            if(old!=null&&(number(old,"revision",0)!=number(body,"revision",0)||flag(old,"active")&&!writer.equals(text(old,"writer",""))))throw new Rejected("fixture building is leased by another account");
            var row=new JsonObject();row.addProperty("revision",old==null?1:number(old,"revision",0)+1);row.addProperty("writer",writer);row.addProperty("writerName",writer);row.addProperty("active",flag(body,"active"));row.addProperty("leaseUntil",flag(body,"active")?System.currentTimeMillis()/1000+60:0);row.addProperty("deleted",flag(body,"deleted"));row.addProperty("updatedAt",java.time.Instant.now().toString());row.add("project",body.get("project").deepCopy());rows.put(id,row.deepCopy());posts++;return row;
        }
    }
    public static String text(JsonObject o,String key,String fallback){return o!=null&&o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():fallback;}
    public static long number(JsonObject o,String key,long fallback){try{return o!=null&&o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsBigDecimal().longValueExact():fallback;}catch(RuntimeException invalid){return fallback;}}
    public static boolean flag(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonPrimitive()&&o.get(key).getAsBoolean();}
    public static JsonArray array(JsonObject o,String key){return o!=null&&o.has(key)&&o.get(key).isJsonArray()?o.getAsJsonArray(key):new JsonArray();}
}
