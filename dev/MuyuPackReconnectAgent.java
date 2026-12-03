import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reapply the current server's resource packs during this authorized reconnect; no saved preference changes. */
public final class MuyuPackReconnectAgent {
    static Object field(Object target,String name)throws Exception{
        for(Class<?> cls=target.getClass();cls!=null;cls=cls.getSuperclass())try{Field f=cls.getDeclaredField(name);f.setAccessible(true);return f.get(target);}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(name);
    }
    static Object call(Object target,String name,Object...args)throws Exception{
        outer:for(Method m:target.getClass().getMethods()){
            if(!m.getName().equals(name)||m.getParameterCount()!=args.length)continue;
            for(int i=0;i<args.length;i++)if(args[i]!=null&&!m.getParameterTypes()[i].isInstance(args[i]))continue outer;
            m.setAccessible(true);return m.invoke(target,args);
        }
        throw new NoSuchMethodException(name);
    }
    public static void agentmain(String unused,Instrumentation instrumentation)throws Exception{
        Class<?> cls=Arrays.stream(instrumentation.getAllLoadedClasses()).filter(c->c.getName().equals("net.minecraft.client.Minecraft")).findFirst().orElseThrow();
        Object client=cls.getMethod("getInstance").invoke(null);
        Path expected=Path.of("/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft");
        if(!((java.io.File)field(client,"gameDirectory")).getCanonicalFile().toPath().equals(expected))throw new SecurityException("Unexpected instance");
        CompletableFuture<Void> done=new CompletableFuture<>();
        call(client,"execute",(Runnable)()->{
            try{
                Object gui=field(client,"gui"),screen=call(gui,"screen");
                if(screen==null||!screen.getClass().getName().equals("net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl$PackConfirmScreen"))throw new IllegalStateException("No server resource-pack request");
                Properties handoff=new Properties();try(var input=Files.newInputStream(Path.of("/Users/kaijimima1234/Minecraft/flight-console/build/restart.properties"))){handoff.load(input);}
                Object listener=field(screen,"this$0"),server=field(listener,"serverData");
                Class<?> addresses=Class.forName("net.minecraft.client.multiplayer.resolver.ServerAddress",true,cls.getClassLoader());
                Object expectedAddress=addresses.getMethod("parseString",String.class).invoke(null,handoff.getProperty("server"));
                Object actualAddress=addresses.getMethod("parseString",String.class).invoke(null,(String)field(server,"ip"));
                if(!expectedAddress.equals(actualAddress))throw new SecurityException("Request is not from the original server after address normalization");
                Object source=call(client,"getDownloadedPackSource");call(source,"allowServerPacks");int count=0;
                for(Object request:(Iterable<?>)field(screen,"requests")){
                    call(source,"pushPack",field(request,"id"),field(request,"url"),field(request,"hash"));count++;
                }
                call(gui,"setScreen",field(screen,"parentScreen"));
                Files.writeString(Path.of("/Users/kaijimima1234/Minecraft/flight-console/build/live/resource-packs.txt"),"Current server resource packs resumed: "+count+"; saved preferences unchanged");
                done.complete(null);
            }catch(Throwable failure){done.completeExceptionally(failure);}
        });
        done.get(20,TimeUnit.SECONDS);
    }
}
