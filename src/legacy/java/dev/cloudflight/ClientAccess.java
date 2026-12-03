package dev.cloudflight;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;

/** Resolve only the controller's used native symbols across named and intermediary environments. */
final class ClientAccess {
    private static final Gson GSON = new Gson();
    private static final Map<String,Map<String,com.google.gson.JsonElement>> ALIASES = readAliases();
    private static Map<String,Map<String,com.google.gson.JsonElement>> readAliases() {
        try(var input=ClientAccess.class.getResourceAsStream("/assets/flight_console/reflection-map.json")) {
            if(input==null)throw new IllegalStateException("Missing version-specific reflection bindings");
            return GSON.fromJson(new InputStreamReader(input,StandardCharsets.UTF_8),new TypeToken<Map<String,Map<String,com.google.gson.JsonElement>>>(){}.getType());
        }catch(java.io.IOException e){throw new IllegalStateException("Cannot read reflection bindings",e);}
    }
    private static String owner(Class<?> type) {
        String name=type.getName();
        return name.startsWith("net.minecraft.")||name.startsWith("com.mojang.")
            ?FabricLoader.getInstance().getMappingResolver().unmapClassName("intermediary",name):name;
    }
    static Class<?> type(String name)throws ClassNotFoundException {
        var alias=ALIASES.get("classes").get(name);
        String intermediary=alias==null?null:alias.getAsString();
        String runtime=intermediary==null?name:FabricLoader.getInstance().getMappingResolver().mapClassName("intermediary",intermediary);
        return Class.forName(runtime,true,FlightClient.class.getClassLoader());
    }
    static Field findField(Class<?> type,String name)throws ReflectiveOperationException {
        for(Class<?> cls=type;cls!=null;cls=cls.getSuperclass()) {
            var alias=ALIASES.get("fields").get(owner(cls)+"#"+name);
            String intermediary=alias==null?name:alias.getAsString();
            for(Field field:cls.getDeclaredFields()) {
                String runtime=field.getName();
                if(runtime.equals(intermediary)||runtime.equals(name)){field.setAccessible(true);return field;}
            }
        }
        throw new NoSuchFieldException(type.getName()+"."+name);
    }
    static Object field(Object target,String name)throws ReflectiveOperationException{return findField(target.getClass(),name).get(target);}
    static Object staticField(Class<?> type,String name)throws ReflectiveOperationException{return findField(type,name).get(null);}
    static boolean named(Method method,String name) {
        if(method.getName().equals(name))return true;
        var aliases=ALIASES.get("methods").get(owner(method.getDeclaringClass())+"#"+name+"#"+method.getParameterCount());
        if(aliases!=null)for(var alias:aliases.getAsJsonArray())if(method.getName().equals(alias.getAsString()))return true;
        return false;
    }
    static Method method(Class<?> type,String name,Class<?>...parameters)throws ReflectiveOperationException {
        for(Method method:type.getMethods())if(named(method,name)&&Arrays.equals(method.getParameterTypes(),parameters)){method.setAccessible(true);return method;}
        throw new NoSuchMethodException(type.getName()+"."+name);
    }
    static Object pos(int x,int y,int z)throws ReflectiveOperationException{return type("net.minecraft.core.BlockPos").getConstructor(int.class,int.class,int.class).newInstance(x,y,z);}
    static String json(Object value){return GSON.toJson(value);}
}
