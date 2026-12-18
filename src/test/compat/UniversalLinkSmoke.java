import com.google.gson.JsonParser;import java.nio.file.*;import java.util.*;import java.lang.reflect.*;
import net.fabricmc.api.EnvType;import net.fabricmc.loader.api.FabricLoader;import net.fabricmc.loader.impl.launch.knot.Knot;
/** Verify the production namespace, selected module and required mixins without starting a client. */
public final class UniversalLinkSmoke {
 public static void main(String[] args)throws Exception {
  ClassLoader loader=new Knot(EnvType.CLIENT).init(args);var fabric=FabricLoader.getInstance();
  String game=fabric.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString();
  var runtime=fabric.getModContainer("flight_console_runtime").orElseThrow();
  var roots=new ArrayList<>(runtime.getRootPaths());
  String commonVersion="exploded";
  if(Boolean.getBoolean("tslhub.explodedTest")){
   // The backend fixtures compile a single directory via fabric.addMods.
   if(roots.size()!=1 || !Files.isDirectory(roots.getFirst()) || System.getProperty("fabric.addMods")==null
      || fabric.isModLoaded("flight_console") || fabric.isModLoaded("flight_console_common"))
    throw new AssertionError("Expected only the direct test classes");
  }else{
   var common=fabric.getModContainer("flight_console_common").orElseThrow();
   String version=fabric.getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString();
   commonVersion=common.getMetadata().getVersion().getFriendlyString();
   if(!commonVersion.equals(version+(game.startsWith("1.")?".1":".2")))
    throw new AssertionError("Wrong common module for "+game);
   roots.addAll(common.getRootPaths());
  }
  var classes=new HashSet<String>();
  String selected=(String)Class.forName("dev.cloudflight.BuildTarget",true,loader).getField("MINECRAFT").get(null);
  if(!game.equals(selected))throw new AssertionError("Wrong runtime: "+selected+" in "+game);
  String source=(String)Class.forName("dev.cloudflight.BuildTarget",true,loader).getField("UPDATE_SOURCE").get(null);
  if(!source.equals("https://101.42.109.219/tsl-hub/universal/latest.json"))throw new AssertionError("Runtime uses another update server: "+game);
  int count=0;
  for(Path root:roots)try(var paths=Files.walk(root.resolve("dev/cloudflight"))) {
   for(Path file:paths.filter(p->p.toString().endsWith(".class")).toList()) {
    String name=root.relativize(file).toString().replace('/','.');name=name.substring(0,name.length()-6);
    if(!classes.add(name))throw new AssertionError("Duplicate runtime class: "+name);
    if(name.contains(".freecam.")||name.contains("FreecamFeature")||name.contains("Freecam")&&name.contains(".mixin."))throw new AssertionError("Removed freecam class packaged: "+name);
    if(name.contains(".mixin.")||name.contains(".building."))continue;
    Class<?> type=Class.forName(name,false,loader);type.getDeclaredMethods();type.getDeclaredFields();type.getDeclaredConstructors();count++;
   }
  }
  if(game.startsWith("26."))journal(loader);
  if(count<100)throw new AssertionError("Incomplete runtime: "+count);
  java.util.function.Function<String,Class<?>> nativeClass=name->{try {
   if(game.startsWith("1.")) {
    {
     var aliases=JsonParser.parseString(Files.readString(Path.of(System.getProperty("tslhub.smokeClassMap")))).getAsJsonObject().getAsJsonObject("classes");
     if(aliases.has(name))name=fabric.getMappingResolver().mapClassName("intermediary",aliases.get(name).getAsString());
    }
   }
   return Class.forName(name,false,loader);
  }catch(Exception e){throw new RuntimeException(e);}};
  Class<?> listener=nativeClass.apply("net.minecraft.client.multiplayer.ClientPacketListener");
  if(Arrays.stream(listener.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightTime")))throw new AssertionError("Flight packet mixin did not apply");
  Class<?> connect=nativeClass.apply("net.minecraft.client.gui.screens.ConnectScreen");
  if(Arrays.stream(connect.getDeclaredMethods()).noneMatch(m->m.getName().contains("rememberTarget")))throw new AssertionError("Reconnect mixin did not apply");
  for(String owner:List.of("net.minecraft.client.Minecraft","net.minecraft.client.renderer.GameRenderer","net.minecraft.world.entity.Entity","net.minecraft.client.player.LocalPlayer","net.minecraft.client.multiplayer.MultiPlayerGameMode")) {
   if(Arrays.stream(nativeClass.apply(owner).getDeclaredMethods()).anyMatch(m->m.getName().contains("flightConsole$freecam")||m.getName().contains("flightConsole$keepBodyTicking")))throw new AssertionError("Removed freecam hook still installed: "+owner);
  }
  if(fabric.isModLoaded("tweakeroo")) {
   var camera=Class.forName("fi.dy.masa.tweakeroo.util.CameraUtils",false,loader);
   if(Arrays.stream(camera.getDeclaredMethods()).anyMatch(m->m.getName().contains("flightConsole$allowReachableBlockInput")))throw new AssertionError("Removed Tweakeroo input override still installed");
  }
  if(game.startsWith("1.")) {
   Class<?> access=Class.forName("dev.cloudflight.ClientAccess",true,loader);
   Method field=access.getDeclaredMethod("findField",Class.class,String.class);field.setAccessible(true);
   Class<?> mc=nativeClass.apply("net.minecraft.client.Minecraft");
   for(String name:List.of("player","level","gui"))field.invoke(null,mc,name);
   Method named=access.getDeclaredMethod("named",Method.class,String.class);named.setAccessible(true);
   if(Arrays.stream(((Field)field.invoke(null,mc,"player")).getType().getMethods()).noneMatch(m->{try{return (boolean)named.invoke(null,m,"getX");}catch(Exception e){throw new RuntimeException(e);}}))throw new AssertionError("Mapped controller method not found");
  }
  if(game.equals("26.1.2")||game.equals("26.3"))for(String name:List.of("KeyboardHandler","MouseHandler")) {
   Class<?> input=nativeClass.apply("net.minecraft.client."+name);
   if(Arrays.stream(input.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightConsole$build")))throw new AssertionError("Building input lock missing: "+name);
  }
  boolean printerSupported=(boolean)Class.forName("dev.cloudflight.compat.PrinterCapabilities",true,loader).getMethod("supported").invoke(null);
  if(game.equals("26.1.2")||game.equals("26.3")){
   boolean sendHook=Arrays.stream(nativeClass.apply("net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl").getDeclaredMethods()).anyMatch(method->method.getName().contains("flightConsole$sentUse"));
   if(sendHook!=printerSupported)throw new AssertionError("Wrong placement send hook selection: "+game);
  }
  if(!printerSupported && (game.equals("26.1.2") || game.equals("26.3"))) {
   var controls=Class.forName("dev.cloudflight.building.BuildInput",true,loader);
   var background=controls.getDeclaredField("background");background.setAccessible(true);boolean previous=background.getBoolean(null);
   try {
    background.setBoolean(null,true);
    if((boolean)controls.getMethod("background").invoke(null))throw new AssertionError("Inactive background launch still captures manual mouse input: "+game);
   } finally {background.setBoolean(null,previous);}
  }
  if(game.equals("26.3")) {
   var window=nativeClass.apply("com.mojang.blaze3d.platform.Window");
   var flagsMethod=Arrays.stream(window.getDeclaredMethods()).filter(m->m.getName().contains("flightConsole$backgroundFlags")).findFirst().orElseThrow();flagsMethod.setAccessible(true);
   var unsafe=Class.forName("sun.misc.Unsafe");var field=unsafe.getDeclaredField("theUnsafe");field.setAccessible(true);
   Object receiver=unsafe.getMethod("allocateInstance",Class.class).invoke(field.get(null),window);
   var sdl=Class.forName("org.lwjgl.sdl.SDLVideo",true,loader);String previous=System.getProperty("flight_console.backgroundLaunch");
   try {
    System.setProperty("flight_console.backgroundLaunch","true");long flags=(long)flagsMethod.invoke(receiver,0L);
    if((flags&sdl.getField("SDL_WINDOW_NOT_FOCUSABLE").getLong(null))!=0)throw new AssertionError("Background launch created a window that cannot accept manual input");
    if((flags&sdl.getField("SDL_WINDOW_MINIMIZED").getLong(null))==0)throw new AssertionError("Background launch must still start minimized");
    System.clearProperty("flight_console.backgroundLaunch");
    if((long)flagsMethod.invoke(receiver,123L)!=123L)throw new AssertionError("Normal launch changed the original window flags");
   } finally {if(previous==null)System.clearProperty("flight_console.backgroundLaunch");else System.setProperty("flight_console.backgroundLaunch",previous);}
  }
  boolean printerInstalled=fabric.isModLoaded("litematica-printer");
  if(game.equals("26.3") && !printerInstalled)manualFocus(loader);
  if(printerInstalled && !game.startsWith("1.") && !game.equals("26.2")) {
   if(!printerSupported)throw new AssertionError("Verified printer was disabled: "+game);
   var renderer=Class.forName("fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo",false,loader);
   if(Arrays.stream(renderer.getDeclaredMethods()).noneMatch(m->m.getName().contains("visibleWork")))throw new AssertionError("Projection mesh did not bind to the active route batch");
   Class<?> handler=Class.forName("me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",false,loader);
   if(Arrays.stream(handler.getDeclaredMethods()).noneMatch(m->m.getName().contains("buildingTargetWorld")))throw new AssertionError("Printer did not bind to building target data");
   if(Arrays.stream(handler.getDeclaredMethods()).noneMatch(m->m.getName().contains("carriedMaterialPriority")))throw new AssertionError("Printer did not release depleted-material priority");
   if(Arrays.stream(handler.getDeclaredMethods()).noneMatch(m->m.getName().contains("workMaterials")))throw new AssertionError("Printer action inputs did not reach the coordinator");
   for(String name:List.of("handler.handlers.GuiHandler","handler.ClientPlayerTickHandler","printer.PrintTaskController","printer.PrintOrderController","enums.BlockPrintState"))
    Class.forName("me.aleksilassila.litematica.printer."+name,false,loader).getDeclaredMethods();
   for(Path root:roots)try(var paths=Files.walk(root.resolve("dev/cloudflight/building"))) {
    for(Path file:paths.filter(p->p.toString().endsWith(".class")).toList()) {
     String name=root.relativize(file).toString().replace('/','.');name=name.substring(0,name.length()-6);
     Class<?> type=Class.forName(name,false,loader);type.getDeclaredMethods();type.getDeclaredFields();type.getDeclaredConstructors();
    }
   }
   if(game.equals("26.3"))for(String name:List.of("PrinterGate","PrinterAccess","MiningGuard"))Class.forName("me.aleksilassila.litematica.printer.compat26_3."+name,false,loader).getDeclaredMethods();
   else for(String name:List.of("utils.ConfigUtils","utils.LitematicaUtils","printer.ActionManager","utils.CloudStoreUtils","utils.BreakUtils")) {
    Class<?> type=Class.forName("me.aleksilassila.litematica.printer."+name,false,loader);
    if(Arrays.stream(type.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightConsole$")))throw new AssertionError("Printer guard missing: "+name);
   }
   if(game.equals("26.1.2") || game.equals("26.3")) {
    Class.forName("dev.cloudflight.GhastPrinterStopTest",true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[0]);
    Class.forName("dev.cloudflight.GhastPlacementTest",true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[]{"printer"});
    releasedMouse(loader);
    Class.forName("dev.cloudflight.building.BuildObserverInputTest",true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[0]);
   }
  } else if(printerSupported)throw new AssertionError("Unsupported printer incorrectly enabled");
  System.out.println("UNIVERSAL_LINK_OK game="+game+" printerInstalled="+printerInstalled+" runtime="+runtime.getMetadata().getVersion()+" common="+commonVersion+" classes="+count+"; no Minecraft client started");System.exit(0);
 }
 static void journal(ClassLoader loader)throws Exception{
  var type=Class.forName("dev.cloudflight.building.GhastBuildJournal",true,loader);
  Path dir=Files.createTempDirectory(Path.of("."),"journal-");
  var journal=type.getConstructor(Path.class).newInstance(dir);
  try{
   type.getMethod("event",String.class,Map.class).invoke(journal,"probe",Map.of("count",1));
   type.getMethod("checkpoint",Map.class,List.class).invoke(journal,Map.of("phase","test"),List.of());
  }finally{type.getMethod("close").invoke(journal);}
  Path run=(Path)type.getMethod("directory").invoke(journal);
  if(!type.getMethod("failure").invoke(journal).equals("")||!Files.exists(run.resolve("checkpoint.json"))
     ||Files.size(run.resolve("events.tsl"))==0||Files.size(run.resolve("events.idx"))==0||Files.exists(run.resolve("index.sqlite")))
   throw new AssertionError("Packaged journal failed");
  try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}
 }
 // macOS skips this call during grabMouse. Exercise the Windows focus path explicitly.
 static void manualFocus(ClassLoader loader)throws Exception {
  Class.forName("net.minecraft.SharedConstants",true,loader).getMethod("tryDetectVersion").invoke(null);
  Class.forName("net.minecraft.server.Bootstrap",true,loader).getMethod("bootStrap").invoke(null);
  var mc=Class.forName("net.minecraft.client.Minecraft",true,loader);
  var singleton=mc.getDeclaredField("instance");singleton.setAccessible(true);Object previous=singleton.get(null);
  var unsafe=Class.forName("sun.misc.Unsafe");var access=unsafe.getDeclaredField("theUnsafe");access.setAccessible(true);
  try {
   singleton.set(null,unsafe.getMethod("allocateInstance",Class.class).invoke(access.get(null),mc));
   var hub=Class.forName("dev.cloudflight.FlightClient",true,loader);Object app=hub.getConstructor().newInstance();
   hub.getMethod("onInitializeClient").invoke(app);
   var mapping=Class.forName("net.minecraft.client.KeyMapping",true,loader);
   var input=Class.forName("com.mojang.blaze3d.platform.InputConstants",true,loader);
   var parse=input.getMethod("getKey",String.class);
   var set=mapping.getMethod("setKey",parse.getReturnType());var save=mapping.getMethod("saveString");
   var migrate=hub.getDeclaredMethod("migrateUnboundKeys");migrate.setAccessible(true);
   var focus=mapping.getMethod("setAll");
   var bindings=List.of(hub.getMethod("comeKey").invoke(app),hub.getMethod("travelKey").invoke(app),hub.getMethod("repairKey").invoke(app));
   for(Object binding:bindings)if(!(boolean)mapping.getMethod("isUnbound").invoke(binding))throw new AssertionError("Invalid default "+save.invoke(binding));
   focus.invoke(null);
   for(int i=0;i<bindings.size();i++) {
    for(Object binding:bindings)set.invoke(binding,parse.invoke(null,"key.keyboard.-1"));
    Object custom=bindings.get(i);String name=i==0?"key.mouse.4":"key.keyboard.r";set.invoke(custom,parse.invoke(null,name));
    if(!(boolean)migrate.invoke(app) || (boolean)migrate.invoke(app))throw new AssertionError("Expected exactly one migration");
    for(Object binding:bindings)if(!(binding==custom?name:"key.keyboard.unknown").equals(save.invoke(binding)))
     throw new AssertionError("Unexpected migrated binding "+save.invoke(binding));
    focus.invoke(null);
   }
   System.out.println("Passed SDL focus restoration with fresh, legacy and user-defined keyboard/mouse bindings");
  } finally {singleton.set(null,previous);}
 }
 static void releasedMouse(ClassLoader loader)throws Exception {
  var unsafe=Class.forName("sun.misc.Unsafe");var access=unsafe.getDeclaredField("theUnsafe");access.setAccessible(true);Object memory=access.get(null);
  var allocate=unsafe.getMethod("allocateInstance",Class.class);
  var mc=Class.forName("net.minecraft.client.Minecraft",true,loader);
  var singleton=mc.getDeclaredField("instance");singleton.setAccessible(true);Object previous=singleton.get(null);
  var builder=Class.forName("dev.cloudflight.building.GhastBuilder",true,loader);
  var running=builder.getDeclaredField("running");running.setAccessible(true);boolean wasRunning=running.getBoolean(null);
  var controls=Class.forName("dev.cloudflight.building.BuildInput",true,loader);
  var background=controls.getDeclaredField("background");background.setAccessible(true);boolean wasBackground=background.getBoolean(null);
  if(!wasBackground)throw new AssertionError("Building does not release the mouse by default");
  try {
   Object client=allocate.invoke(memory,mc);
   mc.getField("player").set(client,allocate.invoke(memory,Class.forName("net.minecraft.client.player.LocalPlayer",true,loader)));
   singleton.set(null,client);running.setBoolean(null,true);
   var mouse=Class.forName("net.minecraft.client.MouseHandler",true,loader);Object receiver=allocate.invoke(memory,mouse);
   var callback=Class.forName("org.spongepowered.asm.mixin.injection.callback.CallbackInfo",true,loader);
   for(boolean active:List.of(true,false)) {
    running.setBoolean(null,active);
    if((boolean)controls.getMethod("background").invoke(null)!=active)throw new AssertionError("Released mouse state leaked outside automation");
    for(String suffix:List.of("flightConsole$buildClick","flightConsole$buildScroll","flightConsole$buildLook","flightConsole$buildPointer","flightConsole$backgroundCapture","flightConsole$keepCapture")) {
     var method=Arrays.stream(mouse.getDeclaredMethods()).filter(m->m.getName().endsWith(suffix)).findFirst().orElseThrow();method.setAccessible(true);
     var ci=callback.getConstructor(String.class,boolean.class).newInstance("released-mouse-test",true);
     Object[] arguments=new Object[method.getParameterCount()];var types=method.getParameterTypes();
     for(int i=0;i<types.length;i++){
      if(types[i]==callback)arguments[i]=ci;
      else if(types[i]==long.class)arguments[i]=0L;
      else if(types[i]==double.class)arguments[i]=0d;
      else if(types[i]==int.class)arguments[i]=0;
      else if(types[i].getName().endsWith("MouseButtonInfo"))arguments[i]=types[i].getConstructor(int.class,int.class).newInstance(0,0);
     }
     method.invoke(receiver,arguments);
     boolean expected=active&&!suffix.equals("flightConsole$keepCapture");
     if((boolean)callback.getMethod("isCancelled").invoke(ci)!=expected)throw new AssertionError("Mouse isolation/capture mismatch: "+suffix+" active="+active);
    }
    var key=controls.getMethod("key",int.class,Class.forName("net.minecraft.client.input.KeyEvent",true,loader));
    var event=key.getParameterTypes()[1].getConstructor(int.class,int.class,int.class).newInstance(67,0,0);
    if((boolean)key.invoke(null,0,event)!=active)throw new AssertionError("Manual key release remained locked after pause");
   }
  } finally {running.setBoolean(null,wasRunning);background.setBoolean(null,wasBackground);singleton.set(null,previous);}
  System.out.println("Passed transformed free-mouse isolation: pointer, click, scroll, look and capture guards; manual controls restored after pause; no window or world");
 }
}
