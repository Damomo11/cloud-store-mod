package dev.cloudflight.building;
public final class BuildProjects {
    public static BuildProjectData store;public static String currentScope="",runningId="";
    public static boolean supported(){return true;}public static String scope(){return currentScope;}
    public static BuildProjectData data(){return store;}public static java.util.List<BuildProjectData.Project> list(){return store.list(scope());}
    public static BuildProjectData.Project running(){return store.get(runningId);}
    public static boolean materialPending(String id){return dev.cloudflight.HubCloudApi.flag(store.action(id),"pending");}
    public static void log(BuildProjectData.Project p,String type,String message,java.util.Map<String,?> details){}
}
