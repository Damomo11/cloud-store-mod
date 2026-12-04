package dev.cloudflight.building;
import com.google.gson.*;import java.util.*;
public final class BuildProjects {
    public static BuildProjectData store;public static BuildProjectData.Project project;
    public static BuildProjectData data(){return store;}public static String scope(){return project.scope();}
    public static void log(BuildProjectData.Project p,String type,String message,Map<String,?> detail){}
    public static void materialQuote(BuildProjectData.Project p,JsonObject check){store.check(p.id(),check);}
}
