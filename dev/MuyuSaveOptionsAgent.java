import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Finish the settings UI check through the panel's own save action; never starts flight. */
public final class MuyuSaveOptionsAgent {
    public static void agentmain(String ignored,Instrumentation instrumentation)throws Exception{
        Class<?> mc=Arrays.stream(instrumentation.getAllLoadedClasses()).filter(c->c.getName().equals("net.minecraft.client.Minecraft")).findFirst().orElseThrow();
        Object client=mc.getMethod("getInstance").invoke(null);
        java.io.File directory=(java.io.File)mc.getField("gameDirectory").get(client);
        if(!directory.getCanonicalPath().equals("/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft"))throw new SecurityException("Unexpected instance");
        CompletableFuture<Void> done=new CompletableFuture<>();
        mc.getMethod("execute",Runnable.class).invoke(client,(Runnable)()->{
            try{
                Object gui=mc.getField("gui").get(client);Object screen=gui.getClass().getMethod("screen").invoke(gui);
                if(screen==null||!screen.getClass().getName().equals("dev.cloudflight.FlightOptionsScreen"))throw new IllegalStateException("Expected our numeric settings panel");
                Class<?> app=Class.forName("dev.cloudflight.FlightClient",true,mc.getClassLoader());Object instance=app.getMethod("instance").invoke(null);
                if((boolean)app.getMethod("flying").invoke(instance))throw new IllegalStateException("Cannot edit active flight parameters");
                Method save=screen.getClass().getDeclaredMethod("save");save.setAccessible(true);save.invoke(screen);
                done.complete(null);
            }catch(Throwable failure){done.completeExceptionally(failure);}
        });
        done.get(15,TimeUnit.SECONDS);
    }
}
