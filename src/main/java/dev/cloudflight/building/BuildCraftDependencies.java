package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.HubCloudApi;
import java.util.*;

/** Finish consumers before replenishing their building-material inputs. No local recipe guesses. */
public final class BuildCraftDependencies {
    private final Map<String,Set<String>> uses=new HashMap<>();
    public void observe(JsonObject quote,Set<String> materials){
        for(var value:HubCloudApi.array(quote,"craft")){
            var row=value.getAsJsonObject();String target=HubCloudApi.text(row,"itemId","");
            if(!materials.contains(target)||!HubCloudApi.text(row,"status","").equals("planned"))continue;
            var dependencies=uses.computeIfAbsent(target,k->new HashSet<>());
            for(String input:inputs(quote,target).keySet())if(materials.contains(input)&&!input.equals(target))dependencies.add(input);
            // Recipe alternatives constrain ordering, not the selected recipe's loss budget.
            if(row.has("plan")&&row.get("plan").isJsonObject())for(var valueName:HubCloudApi.array(row.getAsJsonObject("plan"),"possiblePlankInputs")){
                String input=id(valueName.getAsString());if(materials.contains(input)&&!input.equals(target))dependencies.add(input);
            }
        }
    }
    private boolean needs(String consumer,String input,Set<String> seen){
        if(!seen.add(consumer))return false;
        for(String next:uses.getOrDefault(consumer,Set.of()))if(next.equals(input)||needs(next,input,seen))return true;
        return false;
    }
    public BuildMaterialPlan.Material next(List<BuildMaterialPlan.Material> rows,String owner,String onlyItem){
        var candidates=rows.stream().filter(r->r.craftable(owner)&&(onlyItem.isEmpty()||onlyItem.equals(r.itemId()))).toList();
        var acyclic=candidates.stream().filter(r->!needs(r.itemId(),r.itemId(),new HashSet<>())).toList();
        for(var row:acyclic)if(acyclic.stream().noneMatch(other->!row.itemId().equals(other.itemId())&&needs(other.itemId(),row.itemId(),new HashSet<>())))return row;
        if(!candidates.isEmpty())throw new IllegalStateException("合成配方互相消耗本工程建材，无法安全完成；请调整原料或配方后重新查询");
        return null;
    }
    private static String id(String name){if(!name.contains(":"))name="minecraft:"+name;return name.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")?name:"";}
    private static long positive(JsonObject row,String key,long fallback){long n=HubCloudApi.number(row,key,fallback);if(n<0)throw new IllegalArgumentException("合成原料数量不能为负数");return n;}
    public static Map<String,Long> inputs(JsonObject quote,String target){
        var result=new HashMap<String,Long>();
        for(var value:HubCloudApi.array(quote,"craft")){
            var row=value.getAsJsonObject();if(!target.equals(HubCloudApi.text(row,"itemId",""))||!row.has("plan")||!row.get("plan").isJsonObject())continue;
            var plan=row.getAsJsonObject("plan");
            for(var stepValue:HubCloudApi.array(plan,"craftSteps")){
                var step=stepValue.getAsJsonObject();long times=positive(step,"times",1);
                for(var inputValue:HubCloudApi.array(step,"inputs")){
                    var input=inputValue.getAsJsonObject();long amount=Math.multiplyExact(times,positive(input,"count",0));
                    var names=new HashSet<String>();for(var name:HubCloudApi.array(input,"names"))names.add(id(name.getAsString()));
                    if(names.isEmpty())names.add(id(HubCloudApi.text(input,"name",HubCloudApi.text(input,"itemId",""))));
                    for(String name:names)if(!name.isEmpty()&&amount>0)result.merge(name,amount,Math::addExact);
                }
            }
            // Leaf inventory uses can overlap recipe inputs; they are a lower bound, not another spend.
            for(var useValue:HubCloudApi.array(plan,"inventoryUses")){
                var use=useValue.getAsJsonObject();String name=id(HubCloudApi.text(use,"name",HubCloudApi.text(use,"itemId","")));long amount=positive(use,"quantity",HubCloudApi.number(use,"amount",0));
                if(!name.isEmpty()&&amount>0)result.merge(name,amount,Math::max);
            }
        }
        return Map.copyOf(result);
    }
}
