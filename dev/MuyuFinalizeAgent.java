import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reapply the current server's resource packs during this authorized reconnect; no saved preference changes. */
public final class MuyuFinalizeAgent {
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
        Path project=Path.of("/Users/kaijimima1234/Minecraft/flight-console");
        Path expected=Path.of("/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft");
        if(!((java.io.File)field(client,"gameDirectory")).getCanonicalFile().toPath().equals(expected))throw new SecurityException("Unexpected instance");
        CompletableFuture<Void> done=new CompletableFuture<>();
        call(client,"execute",(Runnable)()->{
            try{
                Properties handoff=new Properties();try(var input=Files.newInputStream(project.resolve("build/restart.properties"))){handoff.load(input);}
                Object server=call(client,"getCurrentServer");
                Class<?> addresses=Class.forName("net.minecraft.client.multiplayer.resolver.ServerAddress",true,cls.getClassLoader());
                Object original=addresses.getMethod("parseString",String.class).invoke(null,handoff.getProperty("server"));
                Object actual=addresses.getMethod("parseString",String.class).invoke(null,(String)field(server,"ip"));
                if(!original.equals(actual))throw new SecurityException("Reconnected server differs from original");
                Field ip=server.getClass().getField("ip");ip.setAccessible(true);ip.set(server,handoff.getProperty("server"));
                Class<?> appClass=Class.forName("dev.cloudflight.FlightClient",true,cls.getClassLoader());
                Object app=appClass.getMethod("instance").invoke(null);Field scope=appClass.getDeclaredField("lastScope");scope.setAccessible(true);scope.set(app,"");
                String draft=handoff.getProperty("chatDraft","");
                if(!draft.isEmpty())call(call(field(field(client,"gui"),"hud"),"getChat"),"saveAsDraft",draft);
                Files.writeString(project.resolve("build/live/reconnect-finalized.txt"),"Original server identity preserved; existing coordinates remain in the same scope; chat draft preserved if present");
                done.complete(null);
            }catch(Throwable failure){done.completeExceptionally(failure);}
        });
        done.get(20,TimeUnit.SECONDS);
    }
}
