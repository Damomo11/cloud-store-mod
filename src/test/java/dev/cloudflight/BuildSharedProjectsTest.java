package dev.cloudflight;

import com.google.gson.*;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class BuildSharedProjectsTest {
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static JsonObject json(String value){return JsonParser.parseString(value).getAsJsonObject();}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("shared-building");var store=new BuildProjectData(root.resolve("projects.json"));
        String server="a".repeat(24),scopeA=server+"/11111111-1111-4111-8111-111111111111",scopeB=server+"/22222222-2222-4222-8222-222222222222",owner="c".repeat(64);
        var placement=json("{\"name\":\"Palace\",\"schematic\":\"/private/palace.litematic\",\"origin\":[10,64,20],\"rotation\":\"NONE\",\"mirror\":\"NONE\",\"placements\":[]}");
        var original=store.create("Palace",scopeA,"minecraft:overworld","/private/palace.litematic|origin:NONE",placement,"b".repeat(64),UUID.randomUUID().toString());
        var cached=json("{\"scanComplete\":true,\"materialsComplete\":true,\"unknown\":0,\"unknownCost\":0,\"materials\":{\"minecraft:stone\":80},\"totalTargets\":100,\"remaining\":80,\"warehouseQuote\":{\"secret\":\"private-stock\"},\"inventoryBaseline\":{\"minecraft:diamond\":64}}");cached.addProperty("scanAt",Instant.now().toString());
        store.check(original.id(),cached);store.action(original.id(),json("{\"pending\":true,\"requestId\":\"original-account-order\"}"));
        cached.addProperty("scope",scopeA);cached.addProperty("sourceSha256",original.sourceSha256());cached.addProperty("sceneKey",BuildCheckCache.sceneKey(original));
        var rules=json("{\"minecraft:diamond_ore\":\"minecraft:air\",\"minecraft:stone\":\"minecraft:cobblestone\"}");
        try{store.materialRules(original.id(),rules);throw new AssertionError("changed materials during a craft order");}
        catch(IllegalStateException expected){}
        var exported=BuildSharedProjects.snapshot(original,cached,new JsonObject(),List.of("minecraft:stone"));
        check(HubCloudApi.flag(exported.getAsJsonObject("cache"),"scanComplete"),"valid scene cache was not exported as complete");
        var zoned=cached.deepCopy();zoned.addProperty("materialScope","zones");zoned.addProperty("materialZoneCount",2);
        var sharedScope=BuildSharedProjects.snapshot(original,zoned,new JsonObject(),List.of("minecraft:stone")).getAsJsonObject("cache");
        check(!HubCloudApi.flag(sharedScope,"scanComplete")&&sharedScope.getAsJsonObject("materials").isEmpty(),"local two-zone demand was exported as a full project cache");
        for(String key:List.of("sceneInvalid","sceneKey")){
            var invalid=cached.deepCopy();if(key.equals("sceneInvalid"))invalid.addProperty(key,true);else invalid.addProperty(key,"older-progress");
            check(!HubCloudApi.flag(BuildSharedProjects.snapshot(original,invalid,new JsonObject(),List.of()).getAsJsonObject("cache"),"scanComplete"),"invalid geometry became complete when copied to another account: "+key);
        }
        check(!exported.toString().contains("/private/")&&!exported.toString().contains("private-stock")&&!exported.toString().contains("minecraft:diamond")&&!exported.toString().contains("original-account-order"),"private files, stock, inventory or orders were exported");
        check(exported.get("transform").getAsString().equals("|origin:NONE"),"local file path entered the shared transform");
        var reordered=new JsonObject();var keys=new ArrayList<>(exported.keySet());Collections.reverse(keys);for(String key:keys)reordered.add(key,exported.get(key));
        check(BuildSharedProjects.stamp(exported).equals(BuildSharedProjects.stamp(reordered)),"JSON member order created a false local edit");
        var row=new JsonObject();row.add("project",exported);row.addProperty("revision",1);row.addProperty("writer",scopeA.substring(25));row.addProperty("writerName","BuilderA");row.addProperty("updatedAt",Instant.now().toString());row.addProperty("activeMillis",3000);row.addProperty("active",false);
        var preparedLocal=store.create("Palace",scopeB,"minecraft:overworld","/private/palace.litematic|origin:NONE",placement,"b".repeat(64),"");check(store.firstStart(preparedLocal.id()),"new local building was not marked unstarted");
        var imported=BuildSharedProjects.receive(store,root,scopeB,owner,row,false);
        check(imported.id().equals(preparedLocal.id()),"a previously created matching building was not adopted during handoff");
        var isolated=new BuildProjectData(root.resolve("material-test.json"));
        var edited=BuildSharedProjects.receive(isolated,root,scopeB,owner,row,false);
        isolated.materialRules(edited.id(),rules);
        var changed=isolated.get(edited.id());
        var out=BuildSharedProjects.snapshot(changed,isolated.check(edited.id()),isolated.shared(edited.id()),List.of());
        check(!BuildCheckCache.sceneKey(changed).equals(BuildCheckCache.sceneKey(edited))&&out.getAsJsonObject("placement").get("materialRules").equals(rules),"adjustments lost on export");
        var adjustedRow=row.deepCopy();adjustedRow.add("project",out);
        check(BuildSharedProjects.receive(isolated,root,scopeA,owner,adjustedRow,false).materialRules().equals(rules),"adjustments lost on account handoff");
        check(!imported.id().equals(original.id())&&imported.scope().equals(scopeB)&&imported.mount().isEmpty()&&imported.journals().isEmpty()&&!imported.unresolvedOrder(),"another account inherited a mount, journal or order");
        check(store.action(imported.id()).isEmpty()&&store.action(original.id()).get("pending").getAsBoolean(),"shared import changed either account's original order");
        var localCheck=store.check(imported.id());
        check(BuildCheckCache.geometry(imported,localCheck,scopeB)&&!BuildCheckCache.stock(localCheck,scopeB,"owner-a"),"shared cache was unusable or reused another warehouse allocation");
        check(imported.remaining()==80&&imported.confirmed()==20&&!store.firstStart(imported.id()),"handoff lost progress or reset the resumed inventory rule");
        check(store.shared(imported.id()).get("id").getAsString().equals(original.id()),"shared building ID was not retained separately from account-local ID");
        exported.getAsJsonObject("cache").addProperty("remaining",50);exported.getAsJsonObject("cache").addProperty("confirmed",50);exported.getAsJsonObject("cache").add("materials",json("{\"minecraft:stone\":50}"));row.addProperty("revision",2);
        var next=BuildSharedProjects.receive(store,root,scopeB,owner,row,false);
        check(next.id().equals(imported.id())&&store.list(scopeB).size()==1&&next.remaining()==50,"a remote update duplicated the building or lost the new demand");
        store.update(next.id(),"paused","original pending",50,50,65,true,"","");store.action(next.id(),json("{\"pending\":true,\"requestId\":\"keep-local\"}"));
        exported.getAsJsonObject("cache").addProperty("remaining",35);exported.getAsJsonObject("cache").add("materials",json("{\"minecraft:stone\":35}"));row.addProperty("revision",3);
        BuildSharedProjects.receive(store,root,scopeB,owner,row,false);
        check(store.get(next.id()).remaining()==50&&store.get(next.id()).unresolvedOrder()&&store.action(next.id()).get("requestId").getAsString().equals("keep-local")&&store.shared(next.id()).get("pendingLocal").getAsBoolean(),"remote progress overwrote a local unresolved order");
        store.update(next.id(),"paused","settled",50,50,65,false,"","");store.action(next.id(),json("{\"pending\":false}"));
        var settled=BuildSharedProjects.receive(store,root,scopeB,owner,row,false);
        check(settled.remaining()==35&&!HubCloudApi.flag(store.shared(next.id()),"pendingLocal"),"settled account could not accept the latest shared cache");
        var otherGroup=BuildSharedProjects.receive(store,root,scopeB,"d".repeat(64),row,false);
        check(!otherGroup.id().equals(settled.id())&&store.list(scopeB).size()==2,"changing QQ reused another QQ's private local link");
        var broken=row.deepCopy();broken.getAsJsonObject("project").addProperty("fileName","../secret.litematic");
        try{BuildSharedProjects.receive(store,root,server+"/33333333-3333-4333-8333-333333333333",owner,broken,false);throw new AssertionError("shared path traversal accepted");}catch(IllegalArgumentException expected){}
        broken=row.deepCopy();broken.getAsJsonObject("project").getAsJsonObject("cache").addProperty("unknown",4);var partial=BuildSharedProjects.receive(store,root,scopeB,owner,broken,false);
        check(!BuildCheckCache.geometry(partial,store.check(partial.id()),scopeB),"partial shared scan became a complete material cache");
        row.addProperty("deleted",true);BuildSharedProjects.receive(store,root,scopeB,owner,row,false);check(HubCloudApi.flag(store.shared(next.id()),"deleted"),"shared deletion was lost");
        store.delete(next.id());var reloaded=new BuildProjectData(root.resolve("projects.json"));check(reloaded.warning().isEmpty()&&reloaded.get(next.id())==null,"deleted sync metadata corrupted the next startup");
        check(reloaded.action(original.id()).get("requestId").getAsString().equals("original-account-order"),"deleting a shared alias touched the original account's order");
        System.out.println("SHARED_PROJECTS_OK QQ cache handoff, local order isolation, no files/tokens/stock transfer, conflict-safe cache, resume capacity, tombstones and persistent reload");
    }
}
