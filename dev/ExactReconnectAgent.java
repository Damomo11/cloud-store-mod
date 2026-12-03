import java.lang.instrument.Instrumentation;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reconnect the selected idle test client to its existing private restart handoff only. */
public final class ExactReconnectAgent {
    public static void agentmain(String action,Instrumentation instrumentation)throws Exception{
        if(!action.equals("reconnect"))throw new IllegalArgumentException("Reconnect only");
        Class<?> minecraft=Arrays.stream(instrumentation.getAllLoadedClasses()).filter(c->c.getName().equals("net.minecraft.client.Minecraft")).findFirst().orElseThrow();
        ClassLoader loader=minecraft.getClassLoader();Object client=minecraft.getMethod("getInstance").invoke(null);
        Path instance=Path.of("/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft");
        if(!((java.io.File)minecraft.getField("gameDirectory").get(client)).getCanonicalFile().toPath().equals(instance))throw new SecurityException("Unexpected instance");
        Properties handoff=new Properties();try(var input=Files.newInputStream(Path.of("/Users/kaijimima1234/Minecraft/flight-console/build/restart.properties"))){handoff.load(input);}
        String address=handoff.getProperty("server");if(address==null||address.isBlank())throw new IllegalStateException("Missing existing server");
        CompletableFuture<Void> done=new CompletableFuture<>();
        minecraft.getMethod("execute",Runnable.class).invoke(client,(Runnable)()->{
            try{
                if(minecraft.getField("player").get(client)!=null||minecraft.getField("level").get(client)!=null)throw new IllegalStateException("Reconnect requires a disconnected client");
                Object gui=minecraft.getField("gui").get(client),screen=gui.getClass().getMethod("screen").invoke(gui);
                if(screen==null||!screen.getClass().getName().equals("net.minecraft.client.gui.screens.DisconnectedScreen"))throw new IllegalStateException("Exact disconnection screen required");
                Class<?> data=Class.forName("net.minecraft.client.multiplayer.ServerData",true,loader);
                Object server=minecraft.getMethod("getCurrentServer").invoke(client);
                if(server==null){
                    Class<?> type=Class.forName("net.minecraft.client.multiplayer.ServerData$Type",true,loader);
                    server=data.getConstructor(String.class,String.class,type).newInstance("Existing test server",address,type.getField("OTHER").get(null));
                }
                if(!address.equals(data.getField("ip").get(server)))throw new SecurityException("Server differs from the current handoff");
                Class<?> screenType=Class.forName("net.minecraft.client.gui.screens.Screen",true,loader),serverAddress=Class.forName("net.minecraft.client.multiplayer.resolver.ServerAddress",true,loader);
                Class<?> transfer=Class.forName("net.minecraft.client.multiplayer.TransferState",true,loader);
                Class.forName("net.minecraft.client.gui.screens.ConnectScreen",true,loader).getMethod("startConnecting",screenType,minecraft,serverAddress,data,boolean.class,transfer).invoke(null,screen,client,serverAddress.getMethod("parseString",String.class).invoke(null,address),server,false,null);
                done.complete(null);
            }catch(Throwable failure){done.completeExceptionally(failure);}
        });
        done.get(20,TimeUnit.SECONDS);
    }
}
