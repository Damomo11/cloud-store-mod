package dev.cloudflight.building;
import java.util.*;
public final class BuildProjects {
    private static BuildProjectData.Project project;
    private static BuildProjectData store;
    public static void openCraftFixture()throws java.io.IOException{
        store=new BuildProjectData(java.nio.file.Files.createTempDirectory("craft-retry").resolve("projects.json"));
        project=store.create("灯笼补放","a".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","fixture",new com.google.gson.JsonObject(),"b".repeat(64),"");
    }
    public static BuildProjectData.Project running(){if(project==null)throw new AssertionError("Unexpected craft");return project;}
    public static BuildProjectData data(){if(store==null)throw new AssertionError("Unexpected project mutation");return store;}
    public static void log(BuildProjectData.Project p,String type,String message,Map<String,?> data){}
}
