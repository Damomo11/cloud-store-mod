import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Normal-restart and UI verification only; no class redefinition, no flight execution. */
public final class MuyuCheckAgent {
    private static final Path PROJECT=Path.of("/Users/kaijimima1234/Minecraft/flight-console");
    private static final Path INSTANCE=Path.of("/Users/kaijimima1234/Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft");
    private static Object client;
    private static ClassLoader loader;
    public static void agentmain(String mode,Instrumentation instrumentation)throws Exception{
        if(!Set.of("prepare","stop","verify","open-v","snapshot","shot","ui-test","restore-draft","options").contains(mode))throw new IllegalArgumentException("Unknown check");
        Class<?> minecraft=Arrays.stream(instrumentation.getAllLoadedClasses()).filter(c->c.getName().equals("net.minecraft.client.Minecraft")).findFirst().orElseThrow();
        loader=minecraft.getClassLoader();client=minecraft.getMethod("getInstance").invoke(null);
        if(!((java.io.File)field(client,"gameDirectory")).getCanonicalFile().toPath().equals(INSTANCE))throw new SecurityException("Unexpected Minecraft instance");
        Files.createDirectories(PROJECT.resolve("build/live"));
        CompletableFuture<Void> done=new CompletableFuture<>();
        call(client,"execute",(Runnable)()->{
            try{
                if(mode.equals("prepare")||mode.equals("stop")){
                    Object app=type("dev.cloudflight.FlightClient").getMethod("instance").invoke(null);
                    Object player=field(client,"player");
                    if(player==null||!(boolean)call(player,"onGround")||(boolean)call(app,"flying")||(boolean)call(player,"isUsingItem"))throw new IllegalStateException("Restart requires an idle, grounded player");
                    Properties handoff=new Properties();
                    Object server=call(client,"getCurrentServer");
                    if(server==null)throw new IllegalStateException("No multiplayer server to reconnect");
                    handoff.setProperty("server",(String)field(server,"ip"));
                    handoff.setProperty("profile",(String)call(call(player,"getName"),"getString"));
                    handoff.setProperty("position",call(player,"getX")+","+call(player,"getY")+","+call(player,"getZ"));
                    Object previous=call(field(client,"gui"),"screen");
                    if(previous!=null&&previous.getClass().getName().equals("net.minecraft.client.gui.screens.ChatScreen"))handoff.setProperty("chatDraft",(String)call(field(previous,"input"),"getValue"));
                    Path transfer=PROJECT.resolve("build/restart.properties");
                    try(var stream=Files.newOutputStream(transfer)){handoff.store(stream,"Temporary local restart handoff");}
                    Files.setPosixFilePermissions(transfer,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
                    if(mode.equals("stop"))call(client,"stop");
                }else if(mode.equals("verify")){
                    Object fabric=type("net.fabricmc.loader.api.FabricLoader").getMethod("getInstance").invoke(null);
                    Object metadata=call(call(call(fabric,"getModContainer","flight_console"),"get"),"getMetadata");
                    Path jar=INSTANCE.resolve("mods/muyu-hub-"+call(call(metadata,"getVersion"),"getFriendlyString")+"+mc26.3.jar");int count=0;
                    try(var archive=new java.util.jar.JarFile(jar.toFile())){
                        for(var entry:java.util.Collections.list(archive.entries()))if(entry.getName().startsWith("dev/cloudflight/")&&!entry.getName().startsWith("dev/cloudflight/mixin/")&&entry.getName().endsWith(".class")){
                            type(entry.getName().substring(0,entry.getName().length()-6).replace('/','.'));count++;
                        }
                    }
                    Map<String,Object> report=new LinkedHashMap<>(snapshot());report.put("mod_name",call(metadata,"getName"));report.put("mod_version",call(call(metadata,"getVersion"),"getFriendlyString"));report.put("loaded_mod_classes",count);write("verify",report);
                }else if(mode.equals("options")){
                    Object app=type("dev.cloudflight.FlightClient").getMethod("instance").invoke(null);
                    if((boolean)call(app,"flying"))throw new IllegalStateException("No settings during flight");
                    call(app,"open");Object parent=call(field(client,"gui"),"screen");
                    Object panel=type("dev.cloudflight.FlightOptionsScreen").getConstructor(type("dev.cloudflight.FlightClient"),type("dev.cloudflight.FlightScreen")).newInstance(app,parent);
                    call(field(client,"gui"),"setScreen",panel);
                }else if(mode.equals("restore-draft")){
                    Path transfer=PROJECT.resolve("build/restart.properties");
                    if(Files.exists(transfer)){
                        Properties handoff=new Properties();try(var stream=Files.newInputStream(transfer)){handoff.load(stream);}
                        String draft=handoff.getProperty("chatDraft","");
                        if(!draft.isEmpty())call(call(field(field(client,"gui"),"hud"),"getChat"),"saveAsDraft",draft);
                    }
                }else if(mode.equals("open-v")){
                    Object gui=field(client,"gui");call(gui,"setScreen",(Object)null);
                    Object key=type("com.mojang.blaze3d.platform.InputConstants").getMethod("getKey",String.class).invoke(null,"key.keyboard.v");
                    type("net.minecraft.client.KeyMapping").getMethod("click",key.getClass()).invoke(null,key);
                    afterTicks(3,()->{try{write("open-v",snapshot());}catch(Exception e){throw new RuntimeException(e);}});
                }else if(mode.equals("shot")){
                    Object target=call(field(client,"gameRenderer"),"mainRenderTarget");
                    Consumer<Object> callback=result->{try{Files.writeString(PROJECT.resolve("build/live/shot-complete.txt"),String.valueOf(result));}catch(Exception e){throw new RuntimeException(e);}};
                    for(Method method:type("net.minecraft.client.Screenshot").getMethods())if(method.getName().equals("grab")&&method.getParameterCount()==5){method.invoke(null,PROJECT.resolve("build/live").toFile(),"flight-console.png",target,1,callback);break;}
                }else if(mode.equals("ui-test")){
                    Object launcher=type("net.fabricmc.loader.impl.launch.FabricLauncherBase").getMethod("getLauncher").invoke(null);
                    call(launcher,"addToClassPath",PROJECT.resolve("build/ui-check.jar"),new String[0]);
                    Object report=type("dev.cloudflight.check.UiCheck").getMethod("run").invoke(null);
                    write("ui-test",report);
                }
                if(!mode.equals("ui-test")&&!mode.equals("verify"))write(mode,snapshot());
                done.complete(null);
            }catch(Throwable failure){done.completeExceptionally(failure);}
        });
        done.get(20,TimeUnit.SECONDS);
    }
    private static void afterTicks(int ticks,Runnable action)throws Exception{
        Class<?> callback=type("net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents$EndTick");int[] left={ticks};
        Object listener=Proxy.newProxyInstance(loader,new Class<?>[]{callback},(proxy,method,args)->{
            if(method.getName().equals("onEndTick")){if(left[0]>0&&--left[0]==0)action.run();return null;}
            if(method.getName().equals("hashCode"))return System.identityHashCode(proxy);
            if(method.getName().equals("equals"))return proxy==args[0];
            return "FlightConsoleFiniteUiCheck";
        });
        call(type("net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents").getField("END_CLIENT_TICK").get(null),"register",listener);
    }
    private static Map<String,Object> snapshot()throws Exception{
        Map<String,Object> report=new LinkedHashMap<>();
        Object player=field(client,"player"),screen=call(field(client,"gui"),"screen"),window=call(client,"getWindow");
        report.put("screen",screen==null?null:screen.getClass().getName());
        report.put("gui_width",call(window,"getGuiScaledWidth"));report.put("gui_height",call(window,"getGuiScaledHeight"));
        if(player!=null){report.put("position",List.of(call(player,"getX"),call(player,"getY"),call(player,"getZ")));report.put("health",call(player,"getHealth"));report.put("using_item",call(player,"isUsingItem"));report.put("ground",call(player,"onGround"));}
        Object app=type("dev.cloudflight.FlightClient").getMethod("instance").invoke(null);
        report.put("initialized",app!=null);
        if(app!=null){report.put("flying",call(app,"flying"));report.put("equipment",call(app,"equipment"));}
        if(screen!=null&&screen.getClass().getName().startsWith("dev.cloudflight.")){
            List<Map<String,Object>> widgets=new ArrayList<>();
            for(Object child:(Iterable<?>)call(screen,"children")){
                Map<String,Object> widget=new LinkedHashMap<>();widget.put("class",child.getClass().getSimpleName());widget.put("label",call(call(child,"getMessage"),"getString"));
                for(String value:List.of("getX","getY","getWidth","getHeight"))widget.put(value,call(child,value));
                widget.put("active",field(child,"active"));widgets.add(widget);
            }
            report.put("widgets",widgets);
        }
        return report;
    }
    private static void write(String name,Object data)throws Exception{
        Object gson=type("com.google.gson.Gson").getConstructor().newInstance();
        Files.writeString(PROJECT.resolve("build/live/"+name+".json"),(String)call(gson,"toJson",data));
    }
    private static Class<?> type(String name)throws Exception{return Class.forName(name,true,loader);}
    private static Object field(Object object,String name)throws Exception{
        for(Class<?> cls=object.getClass();cls!=null;cls=cls.getSuperclass())try{Field field=cls.getDeclaredField(name);field.setAccessible(true);return field.get(object);}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(name);
    }
    private static Object call(Object object,String name,Object...arguments)throws Exception{
        outer:for(Method method:object.getClass().getMethods()){
            if(!method.getName().equals(name)||method.getParameterCount()!=arguments.length)continue;
            Class<?>[] types=method.getParameterTypes();
            for(int i=0;i<types.length;i++){
                Class<?> expected=types[i];if(expected.isPrimitive())expected=expected==int.class?Integer.class:expected==boolean.class?Boolean.class:expected==double.class?Double.class:expected==long.class?Long.class:expected==float.class?Float.class:expected;
                if(arguments[i]!=null&&!expected.isInstance(arguments[i]))continue outer;
            }
            method.setAccessible(true);return method.invoke(object,arguments);
        }
        throw new NoSuchMethodException(object.getClass().getName()+"."+name);
    }
}
