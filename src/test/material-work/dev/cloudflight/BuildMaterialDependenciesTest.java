package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.util.*;

/** Replay the temple's server recipe shapes without making a game or cloud request. */
public final class BuildMaterialDependenciesTest {
    static final String BLOCK="minecraft:polished_diorite",SLAB="minecraft:polished_diorite_slab",STAIRS="minecraft:polished_diorite_stairs";
    static Map<String,Long> demand;
    static final Map<String,JsonObject> recipes=new HashMap<>();
    static final HubWarehouse cloud=FlightClient.instance().cloud;
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static JsonObject quote(Map<String,Long> have,Set<String> craftable){
        var result=new JsonObject();var requests=new JsonArray();var allocated=new JsonArray();var shortages=new JsonArray();var craft=new JsonArray();
        demand.forEach((id,n)->{
            var request=new JsonObject();request.addProperty("itemId",id);request.addProperty("amount",n);requests.add(request);
            long stock=Math.min(n,have.getOrDefault(id,0L));var allocation=new JsonObject();allocation.addProperty("itemId",id);allocation.addProperty("amount",stock);allocated.add(allocation);
            if(stock<n){var shortage=new JsonObject();shortage.addProperty("itemId",id);shortage.addProperty("missing",n-stock);shortages.add(shortage);
                if(craftable.contains(id)){var row=recipes.get(id).deepCopy();row.addProperty("amount",n-stock);craft.add(row);}}
        });
        result.add("requests",requests);result.add("allocated",allocated);result.add("shortages",shortages);result.add("craft",craft);return result;
    }
    static BuildMaterialWork start(Map<String,Long> need,Set<String> craftable,String only)throws Exception {
        BuildMaterialWorkTest.start();demand=need;cloud.quote=quote(Map.of(),craftable);
        var saved=new JsonObject();saved.addProperty("owner","owner-a");saved.add("materials",new Gson().toJsonTree(need));saved.add("inventoryBaseline",new JsonObject());return new BuildMaterialWork(BuildProjects.project,saved,only);
    }
    static void dispatch(BuildMaterialWork work){BuildMaterialWorkTest.steps(work,2);}
    static void complete(BuildMaterialWork work,Map<String,Long> have,Set<String> craftable){cloud.complete("合成完成：fixture");cloud.quote=quote(have,craftable);dispatch(work);}
    public static void run()throws Exception {
        var fixture=JsonParser.parseString(Files.readString(Path.of("src/test/resources/build-materials/templo-craft-dependencies.json"))).getAsJsonObject();
        for(var row:fixture.getAsJsonArray("craft"))recipes.put(row.getAsJsonObject().get("itemId").getAsString(),row.getAsJsonObject());
        check(BuildCraftDependencies.inputs(new Gson().toJsonTree(Map.of("craft",List.of(recipes.get(SLAB)))).getAsJsonObject(),SLAB).get(BLOCK)==798,"intermediate recipe consumption disappeared behind leaf inventory uses");
        var all=Map.of(BLOCK,1610L,SLAB,1595L,STAIRS,194L);var work=start(all,all.keySet(),"");dispatch(work);
        check(cloud.craftedItem.equals(SLAB),"largest block deficit ran before its consumer");
        complete(work,Map.of(SLAB,1595L),Set.of(BLOCK,STAIRS));check(cloud.craftedItem.equals(STAIRS)&&cloud.commands==2,"stairs did not run before final block stock");
        complete(work,Map.of(SLAB,1595L,STAIRS,194L),Set.of(BLOCK));check(cloud.craftedItem.equals(BLOCK)&&cloud.commands==3,"final building blocks were not replenished last");
        complete(work,all,Set.of());check(work.done()&&cloud.submitted.equals(List.of(SLAB+"=1595",STAIRS+"=194",BLOCK+"=1610")),"temple queue stopped early or duplicated a task");
        for(long deficit:new long[]{796,900}){
            work=start(Map.of(BLOCK,1610L,SLAB,1595L),Set.of(BLOCK),"");dispatch(work);
            complete(work,Map.of(BLOCK,1610L),Set.of(SLAB));check(cloud.craftedItem.equals(SLAB),"newly craftable consumer not queued");
            complete(work,Map.of(BLOCK,1610-deficit,SLAB,1595L),Set.of(BLOCK));
            if(deficit==796){check(!work.done()&&cloud.commands==3&&cloud.craftedItem.equals(BLOCK)&&cloud.craftedAmount==796,"known 796-block recipe consumption stopped the queue");complete(work,demand,Set.of());check(work.done()&&cloud.commands==3,"legitimate replenishment did not finish exactly once");}
            else check(work.done()&&cloud.commands==2&&work.status().contains("超出配方"),"loss exceeding the 798-input recipe budget was blindly recrafted");
        }
        String pillar="minecraft:quartz_pillar";recipes.put(pillar,recipe(pillar,"minecraft:quartz_block"));work=start(Map.of(BLOCK,1610L,pillar,1L),Set.of(BLOCK,pillar),"");dispatch(work);
        complete(work,Map.of(BLOCK,1610L),Set.of(pillar));complete(work,Map.of(BLOCK,1609L,pillar,1L),Set.of(BLOCK));check(work.done()&&cloud.commands==2,"unrelated stock loss lost its stop guard");
        String ingot="minecraft:iron_ingot",iron="minecraft:iron_block";recipes.put(ingot,recipe(ingot,iron));recipes.put(iron,recipe(iron,ingot));work=start(Map.of(ingot,1L,iron,1L),Set.of(ingot,iron),"");dispatch(work);check(work.done()&&cloud.commands==0&&work.status().contains("互相消耗"),"cyclic craft plans could loop commands");
        work=start(all,all.keySet(),BLOCK);dispatch(work);check(cloud.craftedItem.equals(BLOCK),"single-item action dispatched another material");complete(work,Map.of(BLOCK,1610L),Set.of(SLAB,STAIRS));check(work.done()&&cloud.commands==1,"single-item action continued into a full queue");
        System.out.println("Passed temple recipe replay: consumers before final blocks, dynamic dependencies, bounded 796-input replenishment, excess/unrelated loss guards, cycle prevention and explicit single-item scope");
    }
    static JsonObject recipe(String target,String input){var r=JsonParser.parseString("{\"status\":\"planned\",\"ownerUuid\":\"owner-a\",\"plan\":{\"inventoryUses\":[],\"craftSteps\":[{\"times\":1,\"inputs\":[{\"names\":[\""+input+"\"],\"count\":1}]}]}}").getAsJsonObject();r.addProperty("itemId",target);return r;}
}
