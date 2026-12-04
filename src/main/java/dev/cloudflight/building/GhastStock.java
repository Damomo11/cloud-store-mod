package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import dev.cloudflight.HubWarehouse;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

/** Use the Hub's small authoritative withdrawal preview to verify the required stock. */
public final class GhastStock {
    private GhastStock() {}
    public static JsonObject request(Map<Item,Long> demand,HubWarehouse cloud) {
        var have=GhastInventory.counts(true);
        var body=new JsonObject();body.addProperty("ownerUuid",cloud.owner());body.addProperty("targetUsername",cloud.selfName());
        var rows=new JsonArray();
        for(var e:demand.entrySet()) {
            long n=e.getValue()-have.getOrDefault(e.getKey(),0L);
            if(n<=0)continue;
            var row=new JsonObject();row.addProperty("item",BuiltInRegistries.ITEM.getKey(e.getKey()).toString());row.addProperty("amount",n);rows.add(row);
        }
        body.add("items",rows);
        return body;
    }
    public static JsonObject snapshot(JsonObject quote,HubWarehouse cloud) {
        var result=new JsonObject();var items=new JsonArray();
        for(var e:HubCloudApi.array(quote,"allocations")) {
            var a=e.getAsJsonObject();
            String key=HubCloudApi.text(a,"itemKey",""),id=HubCloudApi.text(a,"itemId","");
            var known=cloud.itemByKey(key);
            JsonObject row=known!=null && known.source()!=null?known.source().deepCopy():a.deepCopy();
            row.addProperty("itemKey",key);row.addProperty("itemId",id);
            row.addProperty("available",HubCloudApi.number(a,"amount",0));
            if(id.endsWith("shulker_box") && !row.has("shulkerContents")) {
                var contents=new JsonArray();var inner=new JsonObject();
                inner.addProperty("itemId",HubCloudApi.text(a,"requestItemId","minecraft:air"));
                inner.addProperty("amount",HubCloudApi.number(a,"containedAmountPerBox",0));
                inner.addProperty("itemKey",HubCloudApi.text(a,"requestItemKey",""));
                contents.add(inner);row.add("shulkerContents",contents);
            }
            items.add(row);
        }
        result.add("items",items);
        result.add("quotedRequests",HubCloudApi.array(quote,"requests").deepCopy());
        result.add("quote",quote.deepCopy());
        return result;
    }
}
