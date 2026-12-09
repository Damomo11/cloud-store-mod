package dev.cloudflight.building;
import java.util.*;
public final class GhastBuilder {public static final List<String> events=new ArrayList<>();public static boolean allowNewIntent;public static int persisted;public static boolean onBack(){return true;}public static void record(String type,Map<String,?> data){events.add(type);}public static void warning(String text){}public static void report(String text){events.add("notice:"+text);}public static void persistIntent(){if(!allowNewIntent)throw new AssertionError("Original order must not be resubmitted");persisted++;}}
