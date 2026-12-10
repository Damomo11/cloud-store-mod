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
        return request(demand,cloud,true);
    }
    public static JsonObject request(Map<Item,Long> demand,HubWarehouse cloud,boolean includeBoxes) {
        var have=GhastInventory.counts(includeBoxes);
        var body=new JsonObject();body.addProperty("ownerUuid",cloud.owner());body.addProperty("targetUsername",cloud.selfName());
        var rows=new JsonArray();
        for(var e:demand.entrySet()) {
            long n=e.getValue()-have.getOrDefault(e.getKey(),0L);
            if(n<=0)continue;
            var row=new JsonObject();row.addProperty("item",BuiltInRegistries.ITEM.getKey(e.getKey()).toString());row.addProperty("amount",n);
            if(!includeBoxes)row.addProperty("looseOnly",true);rows.add(row);
        }
        body.add("items",rows);
        return body;
    }
    public static JsonObject snapshot(JsonObject quote,HubWarehouse cloud) {
        return snapshot(quote,cloud,false);
    }
    public static JsonObject snapshot(JsonObject quote,HubWarehouse cloud,boolean looseOnly) {
        var result=new JsonObject();var items=new JsonArray();
        for(var e:HubCloudApi.array(quote,"allocations")) {
            var a=e.getAsJsonObject();
            String key=HubCloudApi.text(a,"itemKey",""),id=HubCloudApi.text(a,"itemId","");
            var known=cloud.itemByKey(key);
            JsonObject row=known!=null && known.source()!=null?known.source().deepCopy():a.deepCopy();
            row.addProperty("itemKey",key);row.addProperty("itemId",id);
            row.addProperty("available",HubCloudApi.number(a,"amount",0));
            if(id.endsWith("shulker_box")) {
                String requested=HubCloudApi.text(a,"requestItemId","").strip();
                long perBox=HubCloudApi.number(a,"containedAmountPerBox",0);
                boolean otherItem=!requested.isEmpty() && !requested.endsWith("shulker_box");
                var contents=HubCloudApi.array(a,"shulkerContents");
                if(!contents.isEmpty())row.add("shulkerContents",contents.deepCopy());
                if(looseOnly && (otherItem || perBox>0 || !HubCloudApi.array(row,"shulkerContents").isEmpty()))
                    throw new IllegalStateException("云仓仍返回整盒交付方案，请更新机器人服务后重新检测；尚未提交取货");
                if(otherItem && perBox>0 && HubCloudApi.array(row,"shulkerContents").isEmpty()){
                    var inner=new JsonObject();inner.addProperty("itemId",requested);inner.addProperty("amount",perBox);
                    inner.addProperty("itemKey",HubCloudApi.text(a,"requestItemKey",""));
                    contents=new JsonArray();contents.add(inner);row.add("shulkerContents",contents);
                }
            }
            items.add(row);
        }
        result.add("items",items);
        result.add("quotedRequests",HubCloudApi.array(quote,"requests").deepCopy());
        result.add("quote",quote.deepCopy());
        return result;
    }
}
