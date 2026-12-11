import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** Links the Hub entry points under real Fabric without running a game client. */
public final class OptionalModsLink {
    public static void main(String[] args) throws Throwable {
        ClassLoader loader = new Knot(EnvType.CLIENT).init(args);
        var fabric = FabricLoader.getInstance();
        for (String optional : List.of("malilib", "litematica", "litematica-printer", "tweakeroo")) {
            if (fabric.isModLoaded(optional)) throw new AssertionError("Unexpected optional mod in fixture: " + optional);
        }
        for (String path : List.of("FlightClient", "ui.shell.HubShellScreen", "ui.building.BuildView", "ui.mods.ModsView", "HubModManager")) {
            Class<?> type = Class.forName("dev.cloudflight." + path, false, loader);
            type.getDeclaredConstructors();
            type.getDeclaredMethods();
            type.getDeclaredFields();
        }
        var manager = Class.forName("dev.cloudflight.HubModManager", true, loader);
        var constructor = manager.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        Object instance = constructor.newInstance(fabric.getConfigDir().resolve("flight-console"));
        Class.forName("dev.cloudflight.ui.mods.ModsView", true, loader).getConstructor(manager).newInstance(instance);
        Class.forName("dev.cloudflight.ui.building.BuildView", true, loader).getConstructor().newInstance();
        var build = Class.forName("dev.cloudflight.building.BuildProjects", false, loader);
        var supported = MethodHandles.publicLookup().findStatic(build, "supported", MethodType.methodType(boolean.class));
        if ((boolean) supported.invokeExact()) throw new AssertionError("Building enabled without Litematica");
        System.out.println("HUB_LINK_WITHOUT_OPTIONAL_OK; no Minecraft client started");
        System.exit(0);
    }
}
