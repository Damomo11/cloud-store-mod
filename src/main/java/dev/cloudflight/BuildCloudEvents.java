package dev.cloudflight;

import com.google.gson.*;
import java.util.*;
import java.util.regex.Pattern;

/** Versioned, deliberately bounded cloud facts. Full local diagnostic journals stay local. */
public final class BuildCloudEvents {
    private static final Map<String,Integer> TEXT=Map.ofEntries(Map.entry("phase",80),Map.entry("step",120),Map.entry("item",160),Map.entry("clientVersion",64),Map.entry("minecraft",32),Map.entry("code",80),Map.entry("protocol",80),Map.entry("outcome",80));
    private static final Set<String> NUMBER=Set.of("count","placed","amount","itemTypes","elapsedMs","receiptToPickupMs","retry","layer","remaining","activeMillis","unobservedMillis","requestedItems","expectedTypes","requestedAt","firstItemAt","allItemsAt","botReceiptAt","received");
    private static final Pattern ITEM=Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private BuildCloudEvents(){}
    /** Some older transit events put XYZ in the JSON timestamp. SQLite kept the real event time. */
    public static JsonObject journalRow(String json,String time){
        var row=JsonParser.parseString(json).getAsJsonObject();
        if(row.has("at") && row.get("at").isJsonArray() && "zone_transit_continued".equals(HubCloudApi.text(row,"type",""))){
            row.add("position",row.remove("at"));row.addProperty("at",time);
        }
        return row;
    }
    public static JsonObject event(JsonObject row){
        var result=new JsonObject();result.add("sequence",row.get("sequence"));result.add("at",row.get("at"));result.add("type",row.get("type"));var detail=new JsonObject();
        for(var e:TEXT.entrySet())if(row.has(e.getKey())&&row.get(e.getKey()).isJsonPrimitive()){
            String value=row.get(e.getKey()).getAsString().replaceAll("[\\p{Cntrl}]"," ").strip();
            if(!value.isBlank())detail.addProperty(e.getKey(),value.substring(0,Math.min(e.getValue(),value.length())));
        }
        for(String key:NUMBER)if(row.has(key)){
            long value=HubCloudApi.number(row,key,Long.MIN_VALUE);boolean signed=Set.of("layer","receiptToPickupMs").contains(key);
            if(value>= (signed?Integer.MIN_VALUE:0)&&value<=9_007_199_254_740_991L)detail.addProperty(key,value);
        }
        for(String key:List.of("health","reach"))if(row.has(key)&&row.get(key).isJsonPrimitive())try{double v=row.get(key).getAsDouble();if(Double.isFinite(v)&&v>=0&&v<=1_000_000)detail.addProperty(key,v);}catch(RuntimeException ignored){}
        if(row.has("mountState")&&row.get("mountState").isJsonObject())try{double v=row.getAsJsonObject("mountState").get("health").getAsDouble();if(Double.isFinite(v)&&v>=0&&v<=1_000_000)detail.addProperty("mountHealth",v);}catch(RuntimeException ignored){}
        String type=HubCloudApi.text(row,"type","");
        // New event types only: never alter the canonical contents of previously uploaded v1 facts.
        if(type.equals("state_transition")){
            detail.addProperty("step",HubCloudApi.text(row,"fromState","unknown"));
            detail.addProperty("elapsedMs",Math.min(1_000_000_000L,Math.max(0,HubCloudApi.number(row,"stateElapsedMs",0))));
            detail.addProperty("count",HubCloudApi.number(row,"transitionSequence",0));detail.addProperty("code","fsm_v1");
        }
        if(type.equals("blocks_confirmed")){
            if(!row.has("mapPositions"))detail.addProperty("count",HubCloudApi.array(row,"positions").size());
            if(row.has("items")&&row.get("items").isJsonObject()){
                var items=new JsonObject();for(var e:row.getAsJsonObject("items").entrySet())if(items.size()<2048&&e.getKey().length()<=160&&ITEM.matcher(e.getKey()).matches()){
                    long n=HubCloudApi.number(row.getAsJsonObject("items"),e.getKey(),0);if(n>0)items.addProperty(e.getKey(),n);
                }if(!items.isEmpty())detail.add("items",items);
            }
        }
        if(type.equals("withdraw_intent")&&row.has("expected")&&row.get("expected").isJsonObject()){
            long total=0;for(var e:row.getAsJsonObject("expected").entrySet()){long n=HubCloudApi.number(row.getAsJsonObject("expected"),e.getKey(),0);if(n>0&&n<=1_000_000_000L)total+=n;}
            detail.addProperty("requestedItems",total);detail.addProperty("expectedTypes",row.getAsJsonObject("expected").size());
        }
        if(type.equals("paused")||type.equals("failure")||type.equals("cloud_error")||type.endsWith("_failed")||type.endsWith("_rejected")||type.endsWith("_recovery_required")){
            String reason=HubCloudApi.text(row,"reason",HubCloudApi.text(row,"message",""));
            detail.addProperty("code",dev.cloudflight.building.BuildFeedback.describe(HubCloudApi.text(row,"from",""),reason,false).title());
        }
        if(type.equals("client_build")&&row.has("metadata")&&row.get("metadata").isJsonObject()){
            var meta=row.getAsJsonObject("metadata");String game=HubCloudApi.text(meta,"minecraft","");if(!game.isBlank()&&game.length()<=32)detail.addProperty("minecraft",game);
        }
        result.add("detail",detail);return result;
    }
}
