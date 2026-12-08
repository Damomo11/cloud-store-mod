package dev.cloudflight.building;
public final class BuildProjects {
    public static BuildProjectData store;public static String id;public static int resumes,verifies;public static boolean pending;
    public static boolean supported(){return true;}public static BuildProjectData data(){return store;}
    public static java.util.List<BuildProjectData.Project> list(){return java.util.List.of(store.get(id));}
    public static BuildProjectData.Project running(){return store.get(id);}public static void select(String value){if(!value.equals(id))throw new AssertionError("wrong project");}
    public static boolean materialPending(String value){return pending;}public static boolean materialBusy(){return false;}
    public static void verifyMaterial(String value){verifies++;pending=false;}public static java.util.List<String> blockers(){return java.util.List.of();}
    public static void resume(String value){if(!value.equals(id))throw new AssertionError("wrong project");resumes++;GhastBuilder.active=true;}
}
