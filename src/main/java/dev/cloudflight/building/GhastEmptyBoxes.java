package dev.cloudflight.building;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import dev.cloudflight.HubCloudApi;
import java.util.Map;

/** Only proven ordinary empty boxes may be requested by their exact warehouse fingerprint. */
public final class GhastEmptyBoxes {
    private static final Gson STRICT=new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final TypeToken<Map<String,JsonElement>> COMPOUND=new TypeToken<>(){};
    private GhastEmptyBoxes(){}
    public static boolean ordinary(JsonObject row){
        return row.has("shulkerContents") && ordinaryDelivery(row);
    }
    static boolean ordinaryDelivery(JsonObject row){
        return plainBox(row,true);
    }
    static boolean plainBox(JsonObject row,boolean delivery){
        String id=HubCloudApi.text(row,"itemId","");
        if(!id.matches("minecraft:(?:(?:white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_)?shulker_box"))return false;
        String key=HubCloudApi.text(row,"itemKey","");
        if((delivery || !key.isEmpty()) && !key.matches(java.util.regex.Pattern.quote(id)+"\\|[0-9a-f]{40}"))return false;
        if(row.has("shulkerContents") && (!row.get("shulkerContents").isJsonArray() || !row.getAsJsonArray("shulkerContents").isEmpty()))return false;
        if(!absentOr(row,"requestItemId","",id) || !absentOr(row,"sourceShulkerItemKey","") || !absentOr(row,"withdrawMode","loose"))return false;
        try{
            if(row.has("containedAmountPerBox") && !zero(row.get("containedAmountPerBox")))return false;
            for(String field:java.util.List.of("components","removeComponents","removedComponents"))if(row.has(field) && !empty(row.get(field)))return false;
            if(delivery || row.has("nbtJson")){var nbt=compound(row,"nbtJson");if(nbt!=null && !nbt.isEmpty())return false;}
            if(!delivery && !row.has("metaJson"))return true;
            var meta=compound(row,"metaJson");if(meta==null)return false;
            for(var entry:meta.entrySet()){
                if(entry.getKey().equals("metadata")){if(!entry.getValue().isJsonNull() && !zero(entry.getValue()))return false;}
                else if(!java.util.Set.of("components","removeComponents").contains(entry.getKey())||!empty(entry.getValue()))return false;
            }
            return true;
        }catch(RuntimeException invalid){return false;}
    }
    private static boolean absentOr(JsonObject row,String key,String... allowed){
        var value=row.get(key);
        return value==null || value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && java.util.List.of(allowed).contains(value.getAsString());
    }
    private static Map<String,JsonElement> compound(JsonObject row,String key){
        var value=row.get(key);
        if(value!=null && value.isJsonObject())return value.getAsJsonObject().asMap();
        if(value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())throw new IllegalArgumentException(key);
        String raw=value.getAsString().strip();
        if(raw.equals("null"))return null;
        if(!raw.startsWith("{"))throw new IllegalArgumentException(key);
        return STRICT.fromJson(raw,COMPOUND);
    }
    private static boolean zero(JsonElement value){return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && value.getAsBigDecimal().signum()==0;}
    private static boolean empty(JsonElement v){return v.isJsonNull()||v.isJsonObject()&&v.getAsJsonObject().isEmpty()||v.isJsonArray()&&v.getAsJsonArray().isEmpty();}
}
