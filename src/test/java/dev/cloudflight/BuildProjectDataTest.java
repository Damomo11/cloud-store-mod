package dev.cloudflight;

import com.google.gson.JsonObject;
import dev.cloudflight.building.BuildCheckCache;
import dev.cloudflight.building.BuildProjectData;
import dev.cloudflight.building.BuildProjectData.ZonePolicy;
import java.nio.file.*;

public final class BuildProjectDataTest {
    private static final String SCOPE="a".repeat(24)+"/11111111-1111-4111-8111-111111111111";
    private static final String OTHER="b".repeat(24)+"/11111111-1111-4111-8111-111111111111";
    private static BuildProjectData.Project create(BuildProjectData data,String name,String scope)throws Exception {
        var placement=new JsonObject();placement.addProperty("schematic","/test/pagoda.litematic");
        return data.create(name,scope,"minecraft:overworld",name+"|0,66,0",placement,"a".repeat(64),"");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void zonePolicies(BuildProjectData data,Path file,String first,String second)throws Exception {
        var whole=new JsonObject();whole.addProperty("materialsFresh",true);whole.addProperty("materialsComplete",true);data.check(first,whole);
        data.setZonePolicy(first,new ZonePolicy(false,4,false,0));
        check(BuildCheckCache.fresh(data.check(first)),"changing only the work rhythm invalidated materials");
        var scoped=new ZonePolicy(true,256,true,256);data.setZonePolicy(first,scoped);
        var restored=new BuildProjectData(file);
        check(restored.zonePolicy(first).equals(scoped)&&restored.zonePolicy(second).equals(ZonePolicy.DEFAULT)&&restored.startLayer(first)==-12,"per-project policy failed round trip or changed start layer");
        check(!BuildCheckCache.fresh(restored.check(first))&&!BuildCheckCache.matchesMaterialScope(restored.check(first),scoped),"old whole quote survived the range change");
        for(var range:new int[][]{{0,0},{257,0},{1,-1},{1,257}}){
            try{new ZonePolicy(true,range[0],true,range[1]);throw new AssertionError("invalid range accepted");}catch(IllegalArgumentException expected){}
        }
        var pending=new JsonObject();pending.addProperty("pending",true);data.action(first,pending);
        try{data.setZonePolicy(first,ZonePolicy.DEFAULT);throw new AssertionError("policy changed during pending craft");}catch(IllegalStateException expected){}
        check(data.zonePolicy(first).equals(scoped)&&data.action(first).equals(pending),"pending action or policy mutated");
        data.action(first,new JsonObject());
    }
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("build-projects-test");Path file=root.resolve("projects.json");var data=new BuildProjectData(file);
        check(!data.buildDebug(SCOPE),"debug must default to off");
        data.buildDebug(SCOPE,true);
        check(new BuildProjectData(file).buildDebug(SCOPE)&&!data.buildDebug(OTHER),"debug account isolation");
        data.buildDebug(SCOPE,false);
        check(!new BuildProjectData(file).buildDebug(SCOPE),"debug switch did not persist");
        var a=create(data,"宝塔",SCOPE);var b=create(data,"城堡",SCOPE);var other=create(data,"另一服务器",OTHER);
        data.startLayer(a.id(),-12);
        check(new BuildProjectData(file).startLayer(a.id())==-12 && new BuildProjectData(file).startLayer(b.id())==null,"start layer did not persist per project");
        zonePolicies(data,file,a.id(),b.id());
        data.startLayer(a.id(),null);
        check(new BuildProjectData(file).startLayer(a.id())==null,"start layer could not be cleared");
        data.update(a.id(),"paused","未结清订单",123,456,72,true,"",root.resolve("run-a").toString());data.save();
        try{data.startLayer(a.id(),80);throw new AssertionError("edited start layer of a resumed project");}catch(IllegalStateException expected){}
        var stopped=dev.cloudflight.building.BuildFeedback.stopped("supply","等待机器人交货","原单尚未确认",72,true);
        data.interrupted(a.id(),stopped);data.save();
        var loaded=new BuildProjectData(file);
        check(loaded.warning().isEmpty(),"valid project index failed to load");
        check(loaded.interruption(a.id()).equals(stopped) && loaded.interruption(b.id())==null,"interruption context lost across restart or leaked to another building");
        var legacy=com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();legacy.remove("interruptions");legacy.remove("zonePolicies");
        Path legacyFile=root.resolve("legacy.json");Files.writeString(legacyFile,legacy.toString());
        var oldIndex=new BuildProjectData(legacyFile);
        check(oldIndex.warning().isEmpty()&&oldIndex.zonePolicy(a.id()).equals(ZonePolicy.DEFAULT),"legacy index did not get the default policy");
        check(loaded.get(a.id()).type()==BuildProjectData.Type.BUILDING,"old file must select ordinary building");
        loaded.type(b.id(),BuildProjectData.Type.MAP_ART);
        check(new BuildProjectData(file).get(b.id()).type()==BuildProjectData.Type.MAP_ART,"map type did not round trip");
        loaded.type(b.id(),BuildProjectData.Type.BUILDING);
        check(!loaded.directPlacement(SCOPE),"existing projects must retain automatic protocol until explicitly enabled");
        loaded.directPlacement(SCOPE,true);var protocol=new BuildProjectData(file);
        check(protocol.directPlacement(SCOPE) && !protocol.directPlacement(OTHER),"continuous protocol must persist only in the chosen server/player scope");
        loaded.directPlacement(SCOPE,false);
        check(!new BuildProjectData(file).directPlacement(SCOPE),"disabling continuous protocol must persist");
        try{loaded.directPlacement("bad/server",true);throw new AssertionError("invalid protocol scope accepted");}catch(IllegalArgumentException expected){}
        check(loaded.list(SCOPE).size()==2 && loaded.list(OTHER).size()==1,"servers must remain isolated");
        check(loaded.selected(SCOPE).id().equals(b.id()) && loaded.selected(OTHER).id().equals(other.id()),"each server remembers its own selected building");
        var restored=loaded.get(a.id());
        check(restored.confirmed()==123 && restored.remaining()==456 && restored.layer()==72 && restored.unresolvedOrder(),"project progress and unresolved order were lost");
        loaded.setZonePolicy(a.id(),new ZonePolicy(true,7,true,256));
        check(new BuildProjectData(file).get(a.id()).unresolvedOrder(),"changing a policy cleared an original withdrawal");
        check(restored.journal().equals(root.resolve("run-a").toString()),"project journal association was lost");
        loaded.select(a.id());check(new BuildProjectData(file).selected(SCOPE).id().equals(a.id()),"selection must survive restart");
        loaded.update(a.id(),"scan","继续施工",0,450,72,false,"",root.resolve("run-b").toString());loaded.save();
        check(new BuildProjectData(file).interruption(a.id())==null,"resolved interruption stayed active after successful resume");
        check(new BuildProjectData(file).get(a.id()).journals().size()==2,"previous journals must remain associated with the same building");
        var beforeMount=loaded.get(a.id());String replacement="74d09b1b-b3e4-4d8a-a742-482b67a6859e";
        loaded.bindMount(a.id(),replacement);var rebound=new BuildProjectData(file).get(a.id());
        check(rebound.mount().equals(replacement) && rebound.id().equals(beforeMount.id()),"replacement mount must persist on the same project");
        check(rebound.placement().equals(beforeMount.placement()) && rebound.sourceSha256().equals(beforeMount.sourceSha256())
            && rebound.journals().equals(beforeMount.journals()) && rebound.remaining()==beforeMount.remaining()
            && rebound.confirmed()==beforeMount.confirmed() && rebound.layer()==beforeMount.layer(),"mount replacement changed building progress or source");
        check(new BuildProjectData(file).get(b.id()).mount().isEmpty(),"replacement leaked to another building");
        loaded.update(a.id(),"paused","等待旧单",0,450,72,true,replacement,"");loaded.save();
        try{loaded.bindMount(a.id(),"11111111-1111-4111-8111-111111111111");throw new AssertionError("unresolved order allowed mount replacement");}catch(IllegalStateException expected){}
        check(new BuildProjectData(file).get(a.id()).mount().equals(replacement),"refused replacement changed persisted mount");
        try{create(loaded,"\n",SCOPE);throw new AssertionError("invalid project name accepted");}catch(IllegalArgumentException expected){}
        Path broken=root.resolve("broken.json");Files.writeString(broken,"{broken");var invalid=new BuildProjectData(broken);
        check(!invalid.warning().isEmpty(),"corrupt project index must be visible");
        try{create(invalid,"不得覆盖",SCOPE);throw new AssertionError("corrupt index overwritten");}catch(java.io.IOException expected){}
        check(Files.readString(broken).equals("{broken"),"corrupt original must remain unchanged");
        Path blocking=root.resolve("parent-file");Files.writeString(blocking,"keep");var failure=new BuildProjectData(blocking.resolve("projects.json"));
        try{create(failure,"失败回滚",SCOPE);throw new AssertionError("write unexpectedly succeeded");}catch(java.io.IOException expected){}
        check(failure.list(SCOPE).isEmpty() && failure.selected(SCOPE)==null,"failed creation must not leave an unpersisted project selected");
        Path bindParent=root.resolve("bind-parent"),bindFile=bindParent.resolve("projects.json");var binding=new BuildProjectData(bindFile);
        var bindProject=create(binding,"换绑失败回滚",SCOPE);String original=Files.readString(bindFile);
        Path preserved=root.resolve("bind-preserved");Files.move(bindParent,preserved);Files.writeString(bindParent,"blocked");
        try{binding.bindMount(bindProject.id(),replacement);throw new AssertionError("mount binding write unexpectedly succeeded");}catch(java.io.IOException expected){}
        check(binding.get(bindProject.id()).mount().isEmpty() && Files.readString(preserved.resolve("projects.json")).equals(original),"failed mount save must preserve original state and bytes");
        try{binding.directPlacement(SCOPE,true);throw new AssertionError("protocol save unexpectedly succeeded");}catch(java.io.IOException expected){}
        check(!binding.directPlacement(SCOPE) && Files.readString(preserved.resolve("projects.json")).equals(original),"failed protocol save must roll back configuration and preserve original bytes");
        var action=new JsonObject();action.addProperty("pending",true);action.addProperty("itemId","minecraft:stone");
        loaded.action(b.id(),action);try{loaded.delete(b.id());throw new AssertionError("pending craft allowed project deletion");}catch(IllegalStateException expected){}
        check(new BuildProjectData(file).action(b.id()).get("pending").getAsBoolean(),"unknown craft intent was lost after restart");
        try{binding.action(bindProject.id(),action);throw new AssertionError("craft intent persisted to blocked path");}catch(java.io.IOException expected){}
        check(binding.action(bindProject.id()).isEmpty(),"failed craft-intent persistence must not authorize dispatch");
        check(loaded.firstStart(b.id()),"new project must require 27 empty slots until preparation succeeds");loaded.prepared(b.id());check(!new BuildProjectData(file).firstStart(b.id()),"prepared project must retain resume capacity rule");
        var legacyCapacity=com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();legacyCapacity.remove("unstarted");Path oldCapacity=root.resolve("old-capacity.json");Files.writeString(oldCapacity,legacyCapacity.toString());check(!new BuildProjectData(oldCapacity).firstStart(a.id()),"existing projects cannot be reset to first start during upgrade");
        action.addProperty("pending",false);loaded.action(b.id(),action);loaded.select(b.id());loaded.delete(b.id());
        check(loaded.get(b.id())==null&&loaded.selected(SCOPE).id().equals(a.id()),"deletion must select a remaining project in the same scope");
        check(new BuildProjectData(file).get(b.id())==null&&loaded.get(other.id())!=null,"deletion leaked to another scope or reappeared on restart");
        try(var archives=Files.list(root.resolve("deleted-buildings"))){check(archives.anyMatch(p->p.getFileName().toString().startsWith(b.id())&&read(p).contains("lastMaterialAction")),"deleted project and diagnostics were not archived");}
        Path deleteParent=root.resolve("delete-parent"),deleteFile=deleteParent.resolve("projects.json");var deletion=new BuildProjectData(deleteFile);var d=create(deletion,"删除保存失败",SCOPE);
        Files.delete(deleteFile);Files.createDirectory(deleteFile);Files.writeString(deleteFile.resolve("keep"),"keep");
        try{deletion.delete(d.id());throw new AssertionError("delete index unexpectedly replaced nonempty directory");}catch(java.io.IOException expected){}
        check(deletion.get(d.id())!=null&&deletion.selected(SCOPE).id().equals(d.id())&&deletion.firstStart(d.id()),"failed deletion must restore project, selection and first-start state");
        var lifecycle=new BuildProjectData(root.resolve("lifecycle.json"));var life=create(lifecycle,"状态流转",SCOPE);check(life.buildingState()==BuildProjectData.BuildingState.UNSTARTED,"new project state");
        lifecycle.shelve(life.id());check(new BuildProjectData(root.resolve("lifecycle.json")).get(life.id()).buildingState()==BuildProjectData.BuildingState.SHELVED&&lifecycle.firstStart(life.id()),"shelving lost first-start inventory rule");
        lifecycle.update(life.id(),"print","范围打印",12,34,80,true,"",root.resolve("state-run").toString());lifecycle.save();var printing=lifecycle.get(life.id());check(printing.buildingState()==BuildProjectData.BuildingState.BUILDING,"worker state not building");String saved=Files.readString(root.resolve("lifecycle.json"));
        var interrupted=new BuildProjectData(root.resolve("lifecycle.json")).get(life.id());check(interrupted.buildingState()==BuildProjectData.BuildingState.SHELVED&&interrupted.unresolvedOrder()&&interrupted.confirmed()==12&&interrupted.remaining()==34&&interrupted.journals().equals(printing.journals())&&interrupted.updatedAt().equals(printing.updatedAt()),"restart claimed active construction or lost checkpoint metadata");check(Files.readString(root.resolve("lifecycle.json")).equals(saved),"read migrated file before next save");
        lifecycle.shelve(life.id());check(lifecycle.get(life.id()).unresolvedOrder(),"shelving erased unresolved delivery");try{lifecycle.delete(life.id());throw new AssertionError("shelving bypassed original-order deletion lock");}catch(IllegalStateException expected){}
        lifecycle.interrupted(life.id(),stopped);lifecycle.update(life.id(),"paused","迟到取货回执",13,33,80,true,"","");check(lifecycle.get(life.id()).phase().equals("shelved")&&lifecycle.get(life.id()).confirmed()==13&&lifecycle.get(life.id()).unresolvedOrder()&&lifecycle.interruption(life.id()).equals(stopped),"late receipt overwrote explicit shelving or lost progress/order/interruption");
        lifecycle.update(life.id(),"complete","完工",46,0,80,false,"","");lifecycle.save();check(new BuildProjectData(root.resolve("lifecycle.json")).get(life.id()).buildingState()==BuildProjectData.BuildingState.COMPLETE,"completion state lost on restart");try{lifecycle.shelve(life.id());throw new AssertionError("completed project could be shelved");}catch(IllegalStateException expected){}
        var migrated=create(data,"原单恢复计数",SCOPE);
        var orderRoot=root.resolve("build-runs").resolve(SCOPE).resolve("projects").resolve(migrated.id());
        var cp=new JsonObject();cp.addProperty("projectId",migrated.id());cp.addProperty("projection",migrated.fingerprint());
        cp.addProperty("mount","");cp.addProperty("unresolvedOrder",true);var supply=new JsonObject();supply.addProperty("requestId","esc-original");cp.add("supply",supply);
        for(int i=0;i<3;i++){
            var dir=Files.createDirectories(orderRoot.resolve("run-"+i));
            cp.addProperty("confirmed",i==0?1351:0);cp.addProperty("remainingBlocks",i==0?42141:0);Files.writeString(dir.resolve("checkpoint.json"),cp.toString());
            data.update(migrated.id(),"paused","原单待核对",0,0,144,true,"",dir.toString());
        }
        data.save();var realCounts=new BuildProjectData(file).get(migrated.id());
        check(realCounts.remaining()==42141 && realCounts.confirmed()==1351 && realCounts.unresolvedOrder(),"two interrupted recoveries overwrote the last real scan");
        supply.addProperty("requestId","different-order");Files.writeString(orderRoot.resolve("run-2/checkpoint.json"),cp.toString());
        check(new BuildProjectData(file).get(migrated.id()).remaining()==0,"counts were imported from a different order");
        String previousPhase=binding.get(bindProject.id()).phase();try{binding.shelve(bindProject.id());throw new AssertionError("shelving save unexpectedly succeeded");}catch(java.io.IOException expected){}check(binding.get(bindProject.id()).phase().equals(previousPhase),"failed shelving save did not roll back state");
        System.out.println("Passed building identity, scope isolation, restart recovery, journal history, corrupt-file preservation and failed-write rollback checks");
    }
    private static String read(Path path){try{return Files.readString(path);}catch(java.io.IOException e){throw new RuntimeException(e);}}
}
