package dev.cloudflight;

import com.google.gson.JsonObject;
import dev.cloudflight.building.BuildProjectData;
import java.nio.file.*;

public final class BuildProjectDataTest {
    private static final String SCOPE="a".repeat(24)+"/11111111-1111-4111-8111-111111111111";
    private static final String OTHER="b".repeat(24)+"/11111111-1111-4111-8111-111111111111";
    private static BuildProjectData.Project create(BuildProjectData data,String name,String scope)throws Exception {
        var placement=new JsonObject();placement.addProperty("schematic","/test/pagoda.litematic");
        return data.create(name,scope,"minecraft:overworld",name+"|0,66,0",placement,"a".repeat(64),"");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("build-projects-test");Path file=root.resolve("projects.json");var data=new BuildProjectData(file);
        var a=create(data,"宝塔",SCOPE);var b=create(data,"城堡",SCOPE);var other=create(data,"另一服务器",OTHER);
        data.update(a.id(),"paused","未结清订单",123,456,72,true,"",root.resolve("run-a").toString());data.save();
        var loaded=new BuildProjectData(file);
        check(loaded.warning().isEmpty(),"valid project index failed to load");
        check(loaded.list(SCOPE).size()==2 && loaded.list(OTHER).size()==1,"servers must remain isolated");
        check(loaded.selected(SCOPE).id().equals(b.id()) && loaded.selected(OTHER).id().equals(other.id()),"each server remembers its own selected building");
        var restored=loaded.get(a.id());
        check(restored.confirmed()==123 && restored.remaining()==456 && restored.layer()==72 && restored.unresolvedOrder(),"project progress and unresolved order were lost");
        check(restored.journal().equals(root.resolve("run-a").toString()),"project journal association was lost");
        loaded.select(a.id());check(new BuildProjectData(file).selected(SCOPE).id().equals(a.id()),"selection must survive restart");
        loaded.update(a.id(),"scan","继续施工",0,450,72,false,"",root.resolve("run-b").toString());loaded.save();
        check(new BuildProjectData(file).get(a.id()).journals().size()==2,"previous journals must remain associated with the same building");
        try{create(loaded,"\n",SCOPE);throw new AssertionError("invalid project name accepted");}catch(IllegalArgumentException expected){}
        Path broken=root.resolve("broken.json");Files.writeString(broken,"{broken");var invalid=new BuildProjectData(broken);
        check(!invalid.warning().isEmpty(),"corrupt project index must be visible");
        try{create(invalid,"不得覆盖",SCOPE);throw new AssertionError("corrupt index overwritten");}catch(java.io.IOException expected){}
        check(Files.readString(broken).equals("{broken"),"corrupt original must remain unchanged");
        Path blocking=root.resolve("parent-file");Files.writeString(blocking,"keep");var failure=new BuildProjectData(blocking.resolve("projects.json"));
        try{create(failure,"失败回滚",SCOPE);throw new AssertionError("write unexpectedly succeeded");}catch(java.io.IOException expected){}
        check(failure.list(SCOPE).isEmpty() && failure.selected(SCOPE)==null,"failed creation must not leave an unpersisted project selected");
        System.out.println("Passed building identity, scope isolation, restart recovery, journal history, corrupt-file preservation and failed-write rollback checks");
    }
}
