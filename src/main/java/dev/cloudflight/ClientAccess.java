package dev.cloudflight;

import com.google.gson.Gson;
import java.lang.reflect.Field;

/** Small bridge retained for the tested controller's native-client accesses. */
final class ClientAccess {
    private static final Gson GSON = new Gson();
    static Class<?> type(String name) throws ClassNotFoundException { return Class.forName(name, true, FlightClient.class.getClassLoader()); }
    static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> cls = target.getClass(); cls != null; cls = cls.getSuperclass()) {
            try { Field field = cls.getDeclaredField(name); field.setAccessible(true); return field.get(target); }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(target.getClass().getName() + "." + name);
    }
    static Object pos(int x, int y, int z) throws ReflectiveOperationException {
        return type("net.minecraft.core.BlockPos").getConstructor(int.class, int.class, int.class).newInstance(x, y, z);
    }
    static String json(Object value) { return GSON.toJson(value); }
}
