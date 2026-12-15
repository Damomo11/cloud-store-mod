package dev.cloudflight.building;
public final class GhastBuilder {
    public static boolean running;public static String message="";public static int pauses;
    public static boolean active(){return running;}
    public static void pause(String why){running=false;message=why;pauses++;}
    public static void report(String why){message=why;}
    public static void record(String type,java.util.Map<String,?> data){}
    public static void sharedSceneChanged(String id){}
}
