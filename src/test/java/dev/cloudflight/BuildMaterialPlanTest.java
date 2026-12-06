package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.util.*;

public final class BuildMaterialPlanTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    public static void main(String[] args){
        String wood="minecraft:spruce_planks",stone="minecraft:stone";
        var quote=json("{\"allocated\":[{\"itemId\":\"minecraft:spruce_planks\",\"amount\":1728}],\"shortages\":[{\"itemId\":\"minecraft:spruce_planks\",\"missing\":244}],\"craft\":[{\"itemId\":\"minecraft:spruce_planks\",\"amount\":244,\"status\":\"planned\",\"ownerUuid\":\"owner-a\",\"plan\":{\"inventoryUses\":[{\"name\":\"spruce_log\",\"quantity\":61}]}}]}");
        var row=BuildMaterialPlan.parse(Map.of(wood,2000L),Map.of(wood,28L),quote).getFirst();
        check(row.carried()==28&&row.warehouse()==1728&&row.missing()==244,"boxed allocations must be logical units without multiplying twice");
        check(row.craftable("owner-a")&&!row.craftable("owner-b"),"another owner's plan cannot be dispatched to current owner");
        check(row.ingredients().equals(Map.of("minecraft:spruce_log",61L)),"primitive inventory inputs were not preserved");
        var unknown=BuildMaterialPlan.parse(Map.of(stone,64L),Map.of(),new JsonObject()).getFirst();check(unknown.missing()==64&&!unknown.craftable("owner-a"),"absent server allocation cannot imply available stock");
        quote.getAsJsonArray("craft").get(0).getAsJsonObject().remove("plan");check(!BuildMaterialPlan.parse(Map.of(wood,2000L),Map.of(wood,28L),quote).getFirst().craftable("owner-a"),"missing executable plan must not be craftable");
        check(BuildMaterialPlan.parse(Map.of(stone,10L),Map.of(stone,12L),new JsonObject()).getFirst().missing()==0,"carried excess must not create a negative deficit");
        String dirt="minecraft:dirt";var dirtQuote=json("{\"allocated\":[{\"itemId\":\"minecraft:dirt\",\"amount\":45}],\"shortages\":[{\"itemId\":\"minecraft:dirt\",\"missing\":11}]}");
        check(BuildMaterialPlan.parse(Map.of(dirt,56L),Map.of(),dirtQuote).getFirst().missing()==11,"dirt fixture did not reproduce shortage");
        check(BuildMaterialPlan.parse(Map.of(dirt,56L),Map.of(dirt,11L),dirtQuote).getFirst().missing()==0,"collecting 11 dirt did not clear the deficit locally");
        check(BuildMaterialPlan.parse(Map.of(dirt,56L),Map.of(dirt,5L),dirtQuote).getFirst().missing()==6,"consuming carried dirt did not update deficit");
        var unavailable=json("{\"shortage\":[{\"itemId\":\"minecraft:stone\",\"missing\":64}],\"craft\":[{\"itemId\":\"minecraft:stone\",\"status\":\"unavailable\",\"reason\":\"needs_collection\"}]}");
        check(BuildMaterialPlan.description(BuildMaterialPlan.parse(Map.of(stone,64L),Map.of(),unavailable).getFirst(),"a").contains("原料不足"),"unavailable stock must be actionable");
        try{BuildMaterialPlan.parse(Map.of(stone,1L),Map.of(),unavailable);throw new AssertionError("impossible shortage accepted");}catch(IllegalArgumentException expected){}
        check(BuildMaterialWork.sameMaterials(Map.of(stone,64L),Map.of(stone,1L,"minecraft:apple",2L),Map.of(stone,1L,"minecraft:apple",1L)),"eating food must not invalidate a material baseline");
        check(!BuildMaterialWork.sameMaterials(Map.of(stone,64L),Map.of(stone,1L),Map.of(stone,2L)),"changed building material must invalidate craft quantity");
        System.out.println("Passed material coverage, boxes, owner-bound craft plans, unavailable inputs and relevant inventory baseline checks");
    }
}
