package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import static dev.cloudflight.GhastSupplyDeliveryTest.check;

final class GhastQuoteSafetyTest {
    private static final HubWarehouse cloud=FlightClient.instance().cloud;

    private static JsonObject quote(JsonObject allocation){
        var quote=new JsonObject();var request=new JsonObject();
        for(String key:List.of("itemId","itemKey","amount"))request.add(key,allocation.get(key));
        for(String field:List.of("requests","allocations","shortages","shortage"))quote.add(field,new JsonArray());
        quote.getAsJsonArray("requests").add(request);quote.getAsJsonArray("allocations").add(allocation.deepCopy());return quote;
    }
    private static JsonObject replay(JsonObject material,JsonObject first,JsonObject second,String failStage,String reason){
        String id=material.get("itemId").getAsString();long amount=material.get("amount").getAsLong();
        cloud.directItem=id;cloud.directMode=true;cloud.offlineInventory=new JsonObject();cloud.offlineQuote=first;cloud.offlineRequote=second;
        cloud.mutations=GhastBuilder.persisted=0;GhastBuilder.allowNewIntent=true;
        GhastInventory.have=GhastInventory.boxed=Map.of();GhastInventory.empty=36;GhastInventory.room=Map.of();
        var supply=GhastSupply.direct(Map.of(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)),amount),false);
        try{
            for(int tick=0;tick<8 && !supply.pending();tick++)supply.tick();
        }catch(IllegalStateException refusal){
            check(reason!=null && refusal.getMessage().contains(reason) && refusal.getMessage().contains("尚未提交取货"),"wrong refusal: "+refusal);
            check(supply.stage().equals(failStage) && !supply.pending() && cloud.mutations==0 && GhastBuilder.persisted==0,"refusal did not stop before intent/withdraw: "+supply.stage());return null;
        }
        check(reason==null && supply.pending() && cloud.mutations==1 && GhastBuilder.persisted==1,"unsafe quote advanced or valid delivery failed: "+id+" expected refusal="+reason);
        var items=cloud.lastBody.getAsJsonArray("items");var line=items.get(0).getAsJsonObject();
        check(items.size()==1 && line.get("looseOnly").getAsBoolean() && line.get("itemKey").equals(material.get("itemKey")) && line.get("amount").getAsLong()==amount,"wrong withdrawal (source box instead of material?): "+line);
        return supply.checkpoint();
    }
    private static void refuseBoth(JsonObject material,JsonObject bad,String reason){
        var good=quote(material);replay(material,bad,good,"stock",reason);replay(material,good,bad,"quote",reason);
    }
    private static JsonObject read(Path fixtures,String file)throws Exception{return JsonParser.parseString(Files.readString(fixtures.resolve(file))).getAsJsonObject();}

    static void run(Path fixtures)throws Exception{
        var full=read(fixtures,"withdraw-4393-box.json");var meta=JsonParser.parseString(full.get("metaJson").getAsString()).getAsJsonObject();
        var container=meta.getAsJsonArray("components").get(0).getAsJsonObject();var contents=container.getAsJsonObject("data").getAsJsonArray("contents");
        check(full.get("requestItemId").equals(full.get("itemId")) && !full.has("shulkerContents") && !full.has("containedAmountPerBox")
            && container.get("type").getAsString().equals("container") && contents.size()==27 && contents.asList().stream().allMatch(slot->
            slot.getAsJsonObject().get("itemId").getAsString().equals("minecraft:cobblestone") && slot.getAsJsonObject().get("itemCount").getAsInt()==64),"line 4393 fixture lost its 1,728 cobblestone");
        var empty=full.deepCopy();empty.addProperty("metaJson","{\"components\":null,\"metadata\":null}");
        var good=quote(empty);
        cloud.cached=new HubWarehouse.Item(empty.get("itemKey").getAsString(),"minecraft:shulker_box","","",0,0,empty);
        refuseBoth(empty,quote(full),"空潜影盒");
        cloud.cached=new HubWarehouse.Item(full.get("itemKey").getAsString(),"minecraft:shulker_box","","",0,0,full);
        replay(empty,good,good,null,null);cloud.cached=null;
        var conflicting=good.deepCopy();conflicting.getAsJsonArray("requests").get(0).getAsJsonObject().add("metaJson",full.get("metaJson"));refuseBoth(empty,conflicting,"请求明细");
        for(String field:List.of("metaJson","nbtJson")){
            var missing=empty.deepCopy();missing.remove(field);refuseBoth(empty,quote(missing),"空潜影盒");
            for(String invalid:List.of("","broken","{", "{unquoted:1}","{} false","{\"unknown\":1}")){
                var damaged=empty.deepCopy();damaged.addProperty(field,invalid);refuseBoth(empty,quote(damaged),"空潜影盒");
            }
        }
        for(String raw:List.of("{\"components\":{\"minecraft:container\":[{}]}}","{\"components\":[{\"type\":\"custom_name\",\"data\":\"纪念盒\"}]}","{\"components\":[{}],\"components\":[]}")){
            var custom=empty.deepCopy();custom.addProperty("metaJson",raw);refuseBoth(empty,quote(custom),"空潜影盒");
        }
        var nbt=empty.deepCopy();nbt.addProperty("nbtJson","{\"BlockEntityTag\":{\"Items\":[{\"id\":\"minecraft:diamond\",\"Count\":64}]}}");refuseBoth(empty,quote(nbt),"空潜影盒");
        for(String field:List.of("shulkerContents","containedAmountPerBox","requestItemId")){
            var wrong=empty.deepCopy();wrong.add(field,new JsonObject());refuseBoth(empty,quote(wrong),field.equals("requestItemId")?field:"空潜影盒");
        }
        for(String field:List.of("allocations","requests","shortages","shortage")){
            var missing=good.deepCopy();missing.remove(field);refuseBoth(empty,missing,field);
            for(JsonElement wrong:List.of(JsonNull.INSTANCE,new JsonObject(),new JsonPrimitive("[]"))){
                var malformed=good.deepCopy();malformed.add(field,wrong);refuseBoth(empty,malformed,field);
            }
        }
        for(String field:List.of("allocations","requests")){
            var absent=good.deepCopy();absent.getAsJsonArray(field).remove(0);replay(empty,good,absent,"quote",field);
            var excess=good.deepCopy();excess.getAsJsonArray(field).add(excess.getAsJsonArray(field).get(0).deepCopy());replay(empty,good,excess,"quote",field);
            var swapped=good.deepCopy();var line=swapped.getAsJsonArray(field).get(0).getAsJsonObject();line.addProperty("itemKey","minecraft:shulker_box|"+"f".repeat(40));line.remove("requestItemKey");replay(empty,good,swapped,"quote",field);
        }
        for(JsonElement amount:List.of(new JsonPrimitive(0),new JsonPrimitive(-1),new JsonPrimitive(0.5),new JsonPrimitive("1"),JsonNull.INSTANCE)){
            var invalid=good.deepCopy();invalid.getAsJsonArray("allocations").get(0).getAsJsonObject().add("amount",amount);refuseBoth(empty,invalid,"amount");
        }
        var saved=replay(empty,good,good,null,null);saved.addProperty("stage","uncertain");saved.addProperty("trackedRequest",true);
        cloud.trackedStatus="not_found";cloud.offlineRequote=quote(full);cloud.mutations=GhastBuilder.persisted=0;
        var original=GhastSupply.recover(saved);original.tick();
        try{original.tick();throw new AssertionError("unsafe original replay advanced");}catch(IllegalStateException refusal){
            check(refusal.getMessage().contains("空潜影盒") && original.pending() && cloud.mutations==0 && GhastBuilder.persisted==0
                && original.checkpoint().get("requestId").equals(saved.get("requestId")),"unsafe recovery lost or resubmitted original: "+refusal);
        }
        var dyed=empty.deepCopy();String red="minecraft:red_shulker_box";dyed.addProperty("itemId",red);dyed.addProperty("requestItemId",red);dyed.addProperty("itemKey",red+"|"+"a".repeat(40));dyed.remove("requestItemKey");
        replay(dyed,quote(dyed),quote(dyed),null,null);
        var extract=read(fixtures,"stock-1319-extract.json");var split=quote(extract);
        check(extract.get("withdrawMode").getAsString().equals("shulker_extract") && extract.get("sourceContainedAmountPerBox").getAsInt()==1728,"line 1319 lost source-box evidence");
        var loose=split.getAsJsonArray("requests").get(0).getAsJsonObject().deepCopy();loose.addProperty("amount",78);
        var unknownLoose=loose.deepCopy();refuseBoth(extract,quote(unknownLoose),"普通散料");
        loose.addProperty("metaJson","{\"components\":[],\"metadata\":0}");loose.addProperty("nbtJson","null");
        split.getAsJsonArray("allocations").get(0).getAsJsonObject().addProperty("amount",500);split.getAsJsonArray("allocations").add(loose);
        replay(extract,quote(extract),split,null,null);
        var sourceOrder=extract.deepCopy();sourceOrder.add("itemKey",sourceOrder.get("sourceShulkerItemKey"));refuseBoth(extract,quote(sourceOrder),"itemKey");
        var ambiguous=extract.deepCopy();ambiguous.remove("withdrawMode");refuseBoth(extract,quote(ambiguous),"拆盒");
        var mixed=extract.deepCopy();var source=JsonParser.parseString(mixed.get("sourceShulkerMetaJson").getAsString()).getAsJsonObject();
        source.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("data").getAsJsonArray("contents").get(1).getAsJsonObject().addProperty("addedComponentCount",1);
        mixed.addProperty("sourceShulkerMetaJson",source.toString());refuseBoth(extract,quote(mixed),"普通散料");
        looseEvidence(loose);
        System.out.println("QUOTE_SAFETY_OK 4393 full box and malformed quotes: zero intents/withdrawals at both gates; empty, dyed and 1319 extracted material: exact withdrawals");
    }
    private static void looseEvidence(JsonObject loose){
        String key=loose.get("itemKey").getAsString(),id=loose.get("itemId").getAsString();
        var poison=new JsonObject();
        for(String field:List.of("itemKey","itemId","available","amount","nbtJson","metaJson","shulkerContents","containedAmountPerBox","requestItemId","requestItemKey","sourceShulkerItemKey","withdrawMode","unexpected"))poison.addProperty(field,"poison");
        cloud.cached=new HubWarehouse.Item(key,id,"UI only","",0,0,poison);
        loose.addProperty("available",1000);
        var snapshot=GhastStock.snapshot(quote(loose),cloud,true).getAsJsonArray("items").get(0).getAsJsonObject();
        var expected=loose.deepCopy();expected.addProperty("displayName","UI only");check(snapshot.equals(expected),"cache changed quote facts: "+snapshot);
        loose.addProperty("displayName","server name");check(GhastStock.snapshot(quote(loose),cloud,true).getAsJsonArray("items").get(0).equals(loose),"cache replaced server name");
        cloud.cached=new HubWarehouse.Item(key,id,"ordinary","",0,0,loose);
        var custom=loose.deepCopy();custom.addProperty("metaJson","{\"components\":[{\"type\":\"unknown:server_only\",\"data\":1}]}");
        var icon=dev.cloudflight.ui.warehouse.WarehouseItemInfo.get(new HubWarehouse.Item(key,id,"","",0,0,custom)).icon();
        check(net.minecraft.world.item.ItemStack.isSameItemSameComponents(icon,BuiltInRegistries.ITEM.getValue(Identifier.parse(id)).getDefaultInstance()),"fixture did not exercise default-icon fallback");
        refuseBoth(loose,quote(custom),"普通散料");
        for(String field:List.of("metaJson","nbtJson")){
            var damaged=loose.deepCopy();damaged.remove(field);refuseBoth(loose,quote(damaged),"普通散料");
            for(String raw:List.of("broken","{} []","{\"unknown\":1}","{\"removeComponents\":[\"minecraft:damage\"]}")){
                damaged.addProperty(field,raw);refuseBoth(loose,quote(damaged),"普通散料");
            }
        }
        var badContents=loose.deepCopy();badContents.addProperty("shulkerContents","[]");refuseBoth(loose,quote(badContents),"普通散料");
        cloud.cached=null;
    }
}
