package dev.cloudflight.building;
public final class BuildAutoResume {
    public static boolean enabled(String id){var config=BuildProjects.data().continuation(id);return config.has("enabled")&&config.get("enabled").getAsBoolean();}
    public static void toggle(String id)throws Exception{var config=BuildProjects.data().continuation(id);config.addProperty("enabled",!enabled(id));BuildProjects.data().continuation(id,config);}
public static void configure(String scope,boolean enabled)throws Exception{BuildProjects.store.autoResume(scope,enabled);}
}
