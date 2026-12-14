package dev.cloudflight.building;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import dev.cloudflight.HubCloudApi;
import java.util.*;

final class GhastItemEvidence {
    private static final Gson STRICT=new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final TypeToken<Map<String,JsonElement>> COMPOUND=new TypeToken<>(){};
    private static final Set<String> PATCH=Set.of("components","removeComponents","removedComponents");
    private static final Set<String> INNER_FIELDS=Set.of("itemId","itemCount","components","removeComponents","addedComponentCount","removedComponentCount");
    private GhastItemEvidence(){}

    static boolean plainLoose(JsonObject row){
        if(row.has("shulkerContents") && (!row.get("shulkerContents").isJsonArray() || !row.getAsJsonArray("shulkerContents").isEmpty()))return false;
        if(row.has("containedAmountPerBox") && !zero(row.get("containedAmountPerBox")))return false;
        if(row.has("metaJson") || row.has("nbtJson") || !"shulker_extract".equals(HubCloudApi.text(row,"withdrawMode","")))return plainData(row,true);
        return plainData(row,false) && plainExtract(row);
    }
    static boolean plainData(JsonObject row,boolean required){
        try{
            for(String field:PATCH)if(row.has(field) && !empty(row.get(field)))return false;
            for(String field:List.of("addedComponentCount","removedComponentCount"))if(row.has(field) && !zero(row.get(field)))return false;
            if(required || row.has("nbtJson")){var nbt=compound(row,"nbtJson");if(nbt!=null && !nbt.isEmpty())return false;}
            if(!required && !row.has("metaJson"))return true;
            var meta=compound(row,"metaJson");if(meta==null)return false;
            for(var entry:meta.entrySet()){
                if(entry.getKey().equals("metadata")){if(!entry.getValue().isJsonNull() && !zero(entry.getValue()))return false;}
                else if(!PATCH.contains(entry.getKey()) || !empty(entry.getValue()))return false;
            }
            return true;
        }catch(RuntimeException invalid){return false;}
    }
    private static boolean plainExtract(JsonObject row){
        try{
            var nbt=compound(row,"sourceShulkerNbtJson");if(nbt!=null && !nbt.isEmpty())return false;
            var meta=compound(row,"sourceShulkerMetaJson");
            if(meta==null || !Set.of("metadata","components").containsAll(meta.keySet()))return false;
            var metadata=meta.get("metadata");if(metadata!=null && !metadata.isJsonNull() && !zero(metadata))return false;
            JsonObject container=null;
            for(var component:meta.get("components").getAsJsonArray()){
                var entry=component.getAsJsonObject();if(!entry.keySet().equals(Set.of("type","data")))return false;
                String type=HubCloudApi.text(entry,"type","");
                if(Set.of("container","minecraft:container").contains(type)){if(container!=null)return false;container=entry;}
                // Holder plugin data is not copied onto extracted materials; this does not permit delivery of that box.
                else if(!Set.of("custom_data","minecraft:custom_data").contains(type) || !entry.get("data").isJsonObject())return false;
            }
            if(container==null)return false;
            var data=container.getAsJsonObject("data");if(!data.keySet().equals(Set.of("contents")))return false;
            String requested=HubCloudApi.text(row,"itemId","");boolean found=false;
            for(var value:data.getAsJsonArray("contents")){
                // The server's slot-preserving container data uses JSON null for an empty slot.
                if(value.isJsonNull())continue;
                var inner=value.getAsJsonObject();String id=HubCloudApi.text(inner,"itemId","");if(id.isEmpty())return false;
                if(!id.equals(requested))continue;
                if(!plainStack(inner))return false;
                found=true;
            }
            return found;
        }catch(RuntimeException invalid){return false;}
    }
    private static boolean plainStack(JsonObject inner){
        var count=inner.get("itemCount");
        if(!INNER_FIELDS.containsAll(inner.keySet()) || count==null || !count.isJsonPrimitive()
            || !count.getAsJsonPrimitive().isNumber() || HubCloudApi.number(inner,"itemCount",0)<=0)return false;
        JsonElement added=inner.get("components"),removed=inner.get("removeComponents");
        if(added==null || removed==null)return false;
        // Compact warehouse records explicitly store both empty patches as null and omit both counters.
        if(!inner.has("addedComponentCount") && !inner.has("removedComponentCount"))
            return added.isJsonNull() && removed.isJsonNull();
        return zero(inner.get("addedComponentCount")) && zero(inner.get("removedComponentCount"))
            && added.isJsonArray() && added.getAsJsonArray().isEmpty()
            && removed.isJsonArray() && removed.getAsJsonArray().isEmpty();
    }
    private static Map<String,JsonElement> compound(JsonObject row,String key){
        var value=row.get(key);
        if(value!=null && value.isJsonObject())return value.getAsJsonObject().asMap();
        if(value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())throw new IllegalArgumentException(key);
        String raw=value.getAsString().strip();if(raw.equals("null"))return null;
        if(!raw.startsWith("{"))throw new IllegalArgumentException(key);
        return STRICT.fromJson(raw,COMPOUND);
    }
    static boolean zero(JsonElement value){return value!=null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && value.getAsBigDecimal().signum()==0;}
    private static boolean empty(JsonElement value){return value.isJsonNull() || value.isJsonObject() && value.getAsJsonObject().isEmpty() || value.isJsonArray() && value.getAsJsonArray().isEmpty();}
}
