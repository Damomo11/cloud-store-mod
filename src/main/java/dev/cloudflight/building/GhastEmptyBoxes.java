package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;

/** Only proven ordinary empty boxes may be requested by their exact warehouse fingerprint. */
public final class GhastEmptyBoxes {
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
        return (!row.has("containedAmountPerBox") || GhastItemEvidence.zero(row.get("containedAmountPerBox"))) && GhastItemEvidence.plainData(row,delivery);
    }
    private static boolean absentOr(JsonObject row,String key,String... allowed){
        var value=row.get(key);
        return value==null || value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && java.util.List.of(allowed).contains(value.getAsString());
    }
}
