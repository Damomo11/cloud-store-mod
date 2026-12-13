package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;

public final class BuildCheckCacheTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static JsonObject json(String value){return JsonParser.parseString(value).getAsJsonObject();}
    public static void main(String[] args)throws Exception {
        var data=new BuildProjectData(Files.createTempDirectory("build-cache").resolve("projects.json"));
        String scope="a".repeat(24)+"/11111111-1111-4111-8111-111111111111";
        var p=data.create("Fixture",scope,"minecraft:overworld","fixture",new JsonObject(),"b".repeat(64),"");
        var saved=json("{\"materialsComplete\":true,\"scanComplete\":true,\"unknown\":0,\"unknownCost\":0,\"materials\":{\"minecraft:dirt\":56},\"inventoryBaseline\":{},\"warehouseQuote\":{\"allocated\":[{\"itemId\":\"minecraft:dirt\",\"amount\":45}]},\"owner\":\"owner-a\",\"materialsQueriedAt\":\"2026-12-05T16:40:00Z\",\"totalTargets\":56,\"remaining\":56}");
        saved.addProperty("scope",scope);saved.addProperty("sourceSha256",p.sourceSha256());saved.addProperty("sceneKey",BuildCheckCache.sceneKey(p));
        check(BuildCheckCache.geometry(p,saved,scope)&&BuildCheckCache.fresh(saved),"valid saved scene was not reusable");
        check(BuildCheckCache.stock(saved,scope,"owner-a")&&!BuildCheckCache.stock(saved,scope,"owner-b")&&!BuildCheckCache.stock(saved,"another-server","owner-a"),"cloud stock crossed warehouse or server boundaries");
        check(!BuildCheckCache.geometry(p,saved,"other"),"another server reused this scene");
        var changed=saved.deepCopy();changed.addProperty("sourceSha256","c".repeat(64));check(!BuildCheckCache.geometry(p,changed,scope),"another source reused geometry");
        changed=saved.deepCopy();changed.addProperty("unknown",1);check(!BuildCheckCache.geometry(p,changed,scope),"unloaded world was treated as complete");
        data.update(p.id(),"paused","placed",3,53,64,false,"","");check(!BuildCheckCache.geometry(data.get(p.id()),saved,scope),"construction progress reused an older material demand");
        var failed=json("{\"materialsComplete\":false,\"materials\":{\"minecraft:dirt\":5},\"warehouseQuote\":{},\"owner\":\"owner-a\",\"summary\":\"cloud timeout\"}");failed.addProperty("scope",scope);failed.addProperty("sourceSha256",p.sourceSha256());
        var preserved=BuildCheckCache.preserve(saved,failed);
        check(preserved.getAsJsonObject("materials").equals(saved.getAsJsonObject("materials"))&&preserved.getAsJsonObject("warehouseQuote").equals(saved.getAsJsonObject("warehouseQuote")),"failed refresh mixed old stock with new demand");
        check(!BuildCheckCache.fresh(preserved)&&preserved.get("materialsQueriedAt").equals(saved.get("materialsQueriedAt"))&&preserved.get("refreshError").getAsString().equals("cloud timeout"),"failed refresh lost freshness or timestamp");
        check(!BuildCheckCache.geometry(p,preserved,scope),"failed or changed scene was made reusable by the old snapshot");
        var cloudFailure=saved.deepCopy();cloudFailure.addProperty("materialsComplete",false);cloudFailure.addProperty("summary","cloud timeout");var retry=BuildCheckCache.preserve(saved,cloudFailure);
        check(BuildCheckCache.geometry(p,retry,scope)&&!BuildCheckCache.fresh(retry),"cloud-only failure needlessly invalidated unchanged scene geometry");
        var scanFailure=saved.deepCopy();scanFailure.addProperty("materialsComplete",false);scanFailure.addProperty("unknown",4);scanFailure.add("rows",json("{\"rows\":[{\"name\":\"完整现场核算\",\"state\":\"未通过\"}]}").get("rows"));
        check(!BuildCheckCache.geometry(p,BuildCheckCache.preserve(saved,scanFailure),scope),"unknown scan was laundered into a usable scene by cached complete data");
        var progressed=saved.deepCopy();progressed.addProperty("materialsComplete",false);progressed.addProperty("remaining",5);progressed.add("materials",json("{\"minecraft:dirt\":5}"));progressed.addProperty("summary","cloud timeout");
        var freshScene=BuildCheckCache.preserve(saved,progressed);
        check(freshScene.getAsJsonObject("materials").get("minecraft:dirt").getAsLong()==5&&freshScene.get("remaining").getAsLong()==5,"failed warehouse refresh reverted newly observed building progress");
        check(freshScene.getAsJsonObject("warehouseQuote").isEmpty()&&!BuildCheckCache.stock(freshScene,scope,"owner-a"),"fresh demand reused the previous larger stock/craft quote");
        failed=json("{\"materialsComplete\":false,\"owner\":\"owner-b\",\"summary\":\"cloud timeout\"}");failed.addProperty("scope",scope);failed.addProperty("sourceSha256",p.sourceSha256());var switched=BuildCheckCache.preserve(saved,failed);
        check(BuildCheckCache.geometry(p,switched,scope)&&!BuildCheckCache.stock(switched,scope,"owner-b")&&switched.getAsJsonObject("warehouseQuote").isEmpty(),"warehouse switch lost geometry or inherited another warehouse's stock");
        var shared=saved.deepCopy();shared.addProperty("materialsComplete",false);shared.remove("owner");failed=failed.deepCopy();var retained=BuildCheckCache.preserve(shared,failed);
        check(BuildCheckCache.geometry(p,retained,scope)&&!BuildCheckCache.fresh(retained),"a failed first stock query erased a complete shared geometry cache");
        failed.remove("materials");failed.addProperty("owner","owner-a");failed.addProperty("sourceSha256","d".repeat(64));check(!BuildCheckCache.preserve(saved,failed).has("materials"),"another projection inherited cached demand");
        changed=saved.deepCopy();changed.addProperty("cancelled",true);check(BuildCheckCache.fatal(changed),"cancelled check could authorize start");
        changed.add("rows",json("{\"rows\":[{\"name\":\"检测中断\",\"state\":\"未通过\"}]}").get("rows"));changed.addProperty("cancelled",false);check(BuildCheckCache.fatal(changed),"failed scan could authorize start");
        changed=saved.deepCopy();changed.addProperty("materialsFresh",true);check(BuildCheckCache.preserve(saved,changed).equals(changed),"successful refresh was replaced with old results");
        var cancelled=json("{\"materialsComplete\":false,\"cancelled\":true,\"summary\":\"取消查询\",\"rows\":[{\"state\":\"未通过\",\"name\":\"检测中断\",\"detail\":\"所选建筑已变化，请重新检测\"}]}");cancelled.addProperty("scope",scope);cancelled.addProperty("sourceSha256",p.sourceSha256());cancelled.addProperty("owner","owner-a");
        var stillCached=BuildCheckCache.preserve(saved,cancelled);
        check(BuildCheckCache.geometry(p,stillCached,scope)&&BuildCheckCache.fatal(stillCached),"UI cancellation erased good geometry or incorrectly authorized immediate construction");
        stillCached.addProperty("sceneInvalid",true);check(BuildCheckCache.geometry(p,stillCached,scope),"captured palace selection interruption could not recover its completed cache");
        var two=new BuildProjectData.ZonePolicy(true,2,true,0);var four=new BuildProjectData.ZonePolicy(true,4,true,0);
        check(!BuildCheckCache.stock(saved,scope,"owner-a",two),"legacy whole-build stock passed as zoned stock");
        var zoned=saved.deepCopy();zoned.addProperty("materialScope","zones");zoned.addProperty("materialZoneCount",2);zoned.addProperty("materialScopeSummary","接下来 2 个层区");
        check(BuildCheckCache.stock(zoned,scope,"owner-a",two)&&!BuildCheckCache.stock(zoned,scope,"owner-a",four)&&!BuildCheckCache.stock(zoned,scope,"owner-a"),"stock did not match scope and count exactly");
        var legacy=new com.google.gson.Gson().fromJson("{\"materialByZones\":true,\"materialZoneCount\":2,\"continuousZones\":true,\"buildZoneLimit\":0}",BuildProjectData.ZonePolicy.class);
        check(two.equals(legacy),"old zone policy did not load");
        var layerPolicy=two.withMaterials(false,true,2);
        var layers=zoned.deepCopy();layers.addProperty("materialScope","layers");
        check(BuildCheckCache.stock(layers,scope,"owner-a",layerPolicy)&&!BuildCheckCache.stock(layers,scope,"owner-a",two)
            &&!BuildCheckCache.stock(zoned,scope,"owner-a",layerPolicy),"layer and zone caches mixed");
        layers.addProperty("materialsComplete",false);layers.remove("materials");
        check(!BuildCheckCache.preserve(zoned,layers).has("materials"),"failed layer refresh borrowed zone materials");
        var wrongScope=zoned.deepCopy();wrongScope.addProperty("materialZoneCount",4);wrongScope.addProperty("materialsComplete",false);wrongScope.remove("materials");
        check(!BuildCheckCache.preserve(zoned,wrongScope).has("materials"),"failed range refresh borrowed a mismatched quote");
        var freshlyScoped=zoned.deepCopy();freshlyScoped.addProperty("materialZoneCount",4);
        check(BuildCheckCache.stock(BuildCheckCache.preserve(zoned,freshlyScoped),scope,"owner-a",four),"new scoped query was not adopted");
        var fallback=zoned.deepCopy();fallback.addProperty("materialScope","all");fallback.addProperty("materialScopeFallback",true);
        check(BuildCheckCache.stock(fallback,scope,"owner-a",two)&&!BuildCheckCache.stock(fallback,scope,"owner-a",new BuildProjectData.ZonePolicy(false,2,true,0)),"small projection fallback lost its explicit request scope");
        System.out.println("Passed scene reuse, progress/source/server isolation, coherent failed-refresh preservation and stale/cancel safety");
    }
}
