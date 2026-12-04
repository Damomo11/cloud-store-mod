package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;

/** Only proven ordinary empty boxes may be requested by their exact warehouse fingerprint. */
public final class GhastEmptyBoxes {
    private GhastEmptyBoxes(){}
    public static boolean ordinary(JsonObject row){
        String id=HubCloudApi.text(row,"itemId","");
        if(!id.matches("minecraft:(?:(?:white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_)?shulker_box"))return false;
        if(!HubCloudApi.text(row,"itemKey","").matches(java.util.regex.Pattern.quote(id)+"\\|[0-9a-f]{40}"))return false;
        if(!row.has("shulkerContents")||!row.get("shulkerContents").isJsonArray()||!row.getAsJsonArray("shulkerContents").isEmpty())return false;
        try{
            // Unknown/legacy metadata is deliberately left alone; it may describe a valuable box.
            var nbt=parse(row,"nbtJson");if(!empty(nbt))return false;
            var meta=parse(row,"metaJson");if(!meta.isJsonObject())return false;
            for(var e:meta.getAsJsonObject().entrySet()){
                if(e.getKey().equals("metadata")){if(!e.getValue().isJsonNull()&&(!e.getValue().isJsonPrimitive()||!e.getValue().getAsJsonPrimitive().isNumber()||e.getValue().getAsBigDecimal().signum()!=0))return false;}
                else if(!java.util.Set.of("components","removeComponents").contains(e.getKey())||!empty(e.getValue()))return false;
            }
            return true;
        }catch(RuntimeException invalid){return false;}
    }
    private static JsonElement parse(JsonObject row,String key){if(!row.has(key))throw new IllegalArgumentException("缺少盒子原始数据");var v=row.get(key);return v.isJsonPrimitive()?JsonParser.parseString(v.getAsString()):v;}
    private static boolean empty(JsonElement v){return v.isJsonNull()||v.isJsonObject()&&v.getAsJsonObject().isEmpty()||v.isJsonArray()&&v.getAsJsonArray().isEmpty();}
}
