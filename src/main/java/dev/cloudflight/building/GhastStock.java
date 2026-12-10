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
        var requests=HubCloudApi.requiredArray(quote,"requests");
        HubCloudApi.requiredArray(quote,"shortages");HubCloudApi.requiredArray(quote,"shortage");
        for(var entry:requests){
            var request=checkedRow(entry,false);
            if(request.get("itemId").getAsString().endsWith("shulker_box") && !GhastEmptyBoxes.plainBox(request,false))throw refused("请求明细不是普通空潜影盒");
        }
        for(var entry:HubCloudApi.requiredArray(quote,"allocations")) {
            var allocation=checkedRow(entry,true);
            String key=allocation.get("itemKey").getAsString(),id=allocation.get("itemId").getAsString();
            String requested=optionalText(allocation,"requestItemId"),requestKey=optionalText(allocation,"requestItemKey"),source=optionalText(allocation,"sourceShulkerItemKey");
            boolean extract=optionalText(allocation,"withdrawMode").equals("shulker_extract");
            boolean hasSource=!source.isEmpty();
            if(extract!=hasSource || extract && (id.endsWith("shulker_box") || !source.matches("[a-z0-9_.-]+:[a-z0-9_./-]*shulker_box\\|[0-9a-f]{40}")))
                throw refused("拆盒交付物与来源盒指纹不符");
            if(looseOnly && !requestKey.isEmpty() && !key.equals(requestKey))throw refused("交付物与请求指纹不符："+id);
            var known=cloud.itemByKey(key);
            var row=allocation.deepCopy();
            if(known!=null && known.source()!=null)known.source().entrySet().forEach(field->row.add(field.getKey(),field.getValue().deepCopy()));
            row.addProperty("itemKey",key);row.addProperty("itemId",id);
            row.add("available",allocation.get("amount"));
            if(id.endsWith("shulker_box")) {
                long perBox=HubCloudApi.number(allocation,"containedAmountPerBox",0);
                boolean otherItem=!requested.isEmpty() && !requested.endsWith("shulker_box");
                if((looseOnly || !otherItem) && (!GhastEmptyBoxes.ordinaryDelivery(allocation) || !GhastEmptyBoxes.ordinaryDelivery(row)))
                    throw refused("整盒交付或无法从原始数据确认普通空潜影盒："+id);
                var contents=HubCloudApi.array(allocation,"shulkerContents");
                if(!contents.isEmpty())row.add("shulkerContents",contents.deepCopy());
                if(otherItem && perBox>0 && HubCloudApi.array(row,"shulkerContents").isEmpty()){
                    var inner=new JsonObject();inner.addProperty("itemId",requested);inner.addProperty("amount",perBox);
                    inner.addProperty("itemKey",HubCloudApi.text(allocation,"requestItemKey",""));
                    contents=new JsonArray();contents.add(inner);row.add("shulkerContents",contents);
                }
            }else if(!requested.isEmpty() && !requested.equals(id))throw refused("交付物与请求物品不符："+id);
            items.add(row);
        }
        result.add("items",items);
        result.add("quotedRequests",requests.deepCopy());
        result.add("quote",quote.deepCopy());
        return result;
    }
    private static IllegalStateException refused(String reason){return new IllegalStateException("云仓报价拒绝："+reason+"；尚未提交取货");}
    private static String optionalText(JsonObject row,String field){
        if(!row.has(field))return "";
        var value=row.get(field);
        if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())throw refused(field+" 不是字符串");
        return value.getAsString();
    }
    private static JsonObject checkedRow(JsonElement value,boolean fingerprintRequired){
        if(!value.isJsonObject())throw refused("明细行不是对象");
        var row=value.getAsJsonObject();String id=optionalText(row,"itemId"),key=optionalText(row,"itemKey");
        if(!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || (fingerprintRequired || !key.isEmpty()) && !key.matches(java.util.regex.Pattern.quote(id)+"\\|[0-9a-f]{40}"))
            throw refused("itemId / itemKey 无效或不一致");
        var amount=row.get("amount");
        if(amount==null || !amount.isJsonPrimitive() || !amount.getAsJsonPrimitive().isNumber() || HubCloudApi.number(row,"amount",0)<=0)throw refused("明细数量 amount 不是正整数");
        return row;
    }
    static boolean coversOrder(JsonObject quote,HubWarehouse cloud,Map<String,Long> order){
        snapshot(quote,cloud,true);
        if(!quote.getAsJsonArray("shortages").isEmpty() || !quote.getAsJsonArray("shortage").isEmpty())return false;
        for(String field:List.of("requests","allocations")){
            var amounts=new HashMap<String,Long>();
            for(var entry:quote.getAsJsonArray(field)){
                var row=entry.getAsJsonObject();String key=optionalText(row,"itemKey");long count=row.get("amount").getAsLong(),prior=amounts.getOrDefault(key,0L);
                if(count>order.getOrDefault(key,0L)-prior)throw refused(field+" 的物品指纹或数量与本批订单不一致");
                amounts.put(key,prior+count);
            }
            if(order.isEmpty() || !order.equals(amounts))throw refused(field+" 的物品指纹或数量与本批订单不一致");
        }
        return true;
    }
}
