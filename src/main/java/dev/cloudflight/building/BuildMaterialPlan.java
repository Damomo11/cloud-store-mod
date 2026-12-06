package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.util.*;

/** Server preview quantities are logical material units, including extracted box contents. */
public final class BuildMaterialPlan {
    public record Material(String itemId,String name,long required,long carried,long warehouse,long missing,String craftStatus,String reason,String craftOwner,Map<String,Long> ingredients){
        public boolean craftable(String owner){return missing>0 && craftStatus.equals("planned") && (craftOwner.isEmpty()||craftOwner.equals(owner));}
    }
    private BuildMaterialPlan() {}
    private static long count(JsonObject row,String key){long n=HubCloudApi.number(row,key,0);if(n<0)throw new IllegalArgumentException("材料预览出现负数："+key);return n;}
    public static List<Material> parse(Map<String,Long> demand,Map<String,Long> carried,JsonObject quote){
        var allocated=new HashMap<String,Long>();for(var value:HubCloudApi.array(quote,"allocated")){var row=value.getAsJsonObject();allocated.merge(HubCloudApi.text(row,"itemId",""),count(row,"amount"),Math::addExact);}
        var shortages=new HashMap<String,JsonObject>();for(var value:HubCloudApi.array(quote,quote.has("shortages")?"shortages":"shortage")){var row=value.getAsJsonObject();shortages.put(HubCloudApi.text(row,"itemId",""),row);}
        var crafts=new HashMap<String,JsonObject>();for(var value:HubCloudApi.array(quote,"craft")){var row=value.getAsJsonObject();crafts.put(HubCloudApi.text(row,"itemId",""),row);}
        var result=new ArrayList<Material>();
        for(var e:demand.entrySet()){
            String id=e.getKey();if(!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || e.getValue()<0)throw new IllegalArgumentException("无效的建筑材料需求");
            long held=Math.min(e.getValue(),Math.max(0,carried.getOrDefault(id,0L))),net=Math.max(0,e.getValue()-held);var shortage=shortages.get(id);
            if(shortage!=null&&count(shortage,"missing")>e.getValue())throw new IllegalArgumentException("材料预览缺口超过工程需求："+id);
            long known=allocated.getOrDefault(id,0L);if(!allocated.containsKey(id)&&shortage!=null&&shortage.has("allocated"))known=count(shortage,"allocated");
            long stock=Math.min(net,known),missing=Math.max(0,net-stock);var craft=crafts.get(id);var ingredients=new LinkedHashMap<String,Long>();
            if(craft!=null&&craft.has("plan")&&craft.get("plan").isJsonObject())for(var use:HubCloudApi.array(craft.getAsJsonObject("plan"),"inventoryUses")){
                var row=use.getAsJsonObject();String name=HubCloudApi.text(row,"itemId",HubCloudApi.text(row,"name",""));if(!name.contains(":"))name="minecraft:"+name;long n=HubCloudApi.number(row,"quantity",HubCloudApi.number(row,"amount",0));if(n>0)ingredients.merge(name,n,Math::addExact);
            }
            String name=shortage==null?id:HubCloudApi.text(shortage,"displayName",id);if(craft!=null)name=HubCloudApi.text(craft,"displayName",name);
            String craftStatus=craft==null?(missing>0?"unknown":"sufficient"):HubCloudApi.text(craft,"status","unknown");
            if(craftStatus.equals("planned")&&(!craft.has("plan")||!craft.get("plan").isJsonObject()||count(craft,"amount")<missing))craftStatus="unknown";
            result.add(new Material(id,name,e.getValue(),held,stock,missing,craftStatus,craft==null?"":HubCloudApi.text(craft,"reason",""),craft==null?"":HubCloudApi.text(craft,"ownerUuid",""),Map.copyOf(ingredients)));
        }
        result.sort(Comparator.comparingLong(Material::missing).reversed().thenComparing(Material::itemId));return List.copyOf(result);
    }
    public static Map<String,Long> counts(JsonObject json){var result=new LinkedHashMap<String,Long>();for(var e:json.entrySet())result.put(e.getKey(),e.getValue().getAsLong());return result;}
    public static String description(Material row,String owner){
        if(row.missing()==0)return "材料已够";if(row.craftable(owner))return "可合成（预览）";
        if(row.craftStatus().equals("planned"))return "需切换到规划所用的默认仓库";
        return switch(row.reason()){case "needs_collection"->"原料不足，需补货";case "item_variant_not_craftable"->"特殊属性物品不能直接合成";case "recipe_not_found","unknown_item","no_recipe"->"没有可用配方";default->row.craftStatus().equals("unknown")?"合成能力尚未确认":"暂不能合成 · "+row.reason();};
    }
}
