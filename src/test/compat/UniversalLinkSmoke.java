import com.google.gson.JsonParser;import java.nio.file.*;import java.util.*;import java.lang.reflect.*;
import net.fabricmc.api.EnvType;import net.fabricmc.loader.api.FabricLoader;import net.fabricmc.loader.impl.launch.knot.Knot;
/** Verify the production namespace, selected module and required mixins without starting a client. */
public final class UniversalLinkSmoke {
 public static void main(String[] args)throws Exception {
  ClassLoader loader=new Knot(EnvType.CLIENT).init(args);var fabric=FabricLoader.getInstance();
  String game=fabric.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString();
  var runtime=fabric.getModContainer("flight_console_runtime").orElseThrow();
  String selected=(String)Class.forName("dev.cloudflight.BuildTarget",true,loader).getField("MINECRAFT").get(null);
  if(!game.equals(selected))throw new AssertionError("Wrong runtime: "+selected+" in "+game);
  String source=(String)Class.forName("dev.cloudflight.BuildTarget",true,loader).getField("UPDATE_SOURCE").get(null);
  if(!source.equals("https://101.42.109.219/tsl-hub/universal/latest.json"))throw new AssertionError("Runtime uses another update server: "+game);
  int count=0;
  for(Path root:runtime.getRootPaths())try(var paths=Files.walk(root.resolve("dev/cloudflight"))) {
   for(Path file:paths.filter(p->p.toString().endsWith(".class")).toList()) {
    String name=root.relativize(file).toString().replace('/','.');name=name.substring(0,name.length()-6);
    if(name.contains(".mixin.")||name.contains(".building."))continue;
    Class<?> type=Class.forName(name,false,loader);type.getDeclaredMethods();type.getDeclaredFields();type.getDeclaredConstructors();count++;
   }
  }
  if(count<100)throw new AssertionError("Incomplete runtime: "+count);
  java.util.function.Function<String,Class<?>> nativeClass=name->{try {
   if(game.startsWith("1.")) {
    try(var input=loader.getResourceAsStream("assets/flight_console/reflection-map.json")) {
     var aliases=JsonParser.parseString(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("classes");
     if(aliases.has(name))name=fabric.getMappingResolver().mapClassName("intermediary",aliases.get(name).getAsString());
    }
   }
   return Class.forName(name,false,loader);
  }catch(Exception e){throw new RuntimeException(e);}};
  Class<?> listener=nativeClass.apply("net.minecraft.client.multiplayer.ClientPacketListener");
  if(Arrays.stream(listener.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightTime")))throw new AssertionError("Flight packet mixin did not apply");
  Class<?> connect=nativeClass.apply("net.minecraft.client.gui.screens.ConnectScreen");
  if(Arrays.stream(connect.getDeclaredMethods()).noneMatch(m->m.getName().contains("rememberTarget")))throw new AssertionError("Reconnect mixin did not apply");
  for(var entry:Map.of("net.minecraft.client.Minecraft",List.of("freecamUse","freecamAttack","freecamContinue"),
      "net.minecraft.world.entity.Entity",List.of("freecamTurn"),"net.minecraft.client.player.LocalPlayer",List.of("keepBodyTicking"),
      "net.minecraft.client.multiplayer.MultiPlayerGameMode",List.of("freecamPlace","freecamBreak","freecamContinue")).entrySet()) {
   var methods=nativeClass.apply(entry.getKey()).getDeclaredMethods();
   for(String hook:entry.getValue())if(Arrays.stream(methods).noneMatch(m->m.getName().contains(hook)))throw new AssertionError("Freecam guard missing: "+entry.getKey()+"/"+hook);
  }
  var pick=nativeClass.apply(game.startsWith("1.")?"net.minecraft.client.renderer.GameRenderer":"net.minecraft.client.Minecraft");
  if(Arrays.stream(pick.getDeclaredMethods()).noneMatch(m->m.getName().contains("freecamPick")))throw new AssertionError("Freecam ray mixin missing");
  if(fabric.isModLoaded("tweakeroo")) {
   var camera=Class.forName("fi.dy.masa.tweakeroo.util.CameraUtils",false,loader);
   if(Arrays.stream(camera.getDeclaredMethods()).noneMatch(m->m.getName().contains("allowReachableBlockInput")))throw new AssertionError("Tweakeroo input bridge missing");
   var feature=Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle",false,loader);
   feature.getField("TWEAK_FREE_CAMERA");feature.getMethod("getBooleanValue");feature.getMethod("setBooleanValue",boolean.class);
   Class.forName("fi.dy.masa.tweakeroo.util.CameraEntity",false,loader).getMethod("getCamera");
  }
  if(game.startsWith("1.")) {
   Class<?> access=Class.forName("dev.cloudflight.ClientAccess",true,loader);
   Method field=access.getDeclaredMethod("findField",Class.class,String.class);field.setAccessible(true);
   Class<?> mc=nativeClass.apply("net.minecraft.client.Minecraft");
   for(String name:List.of("player","level","gui","rightClickDelay"))field.invoke(null,mc,name);
   Method named=access.getDeclaredMethod("named",Method.class,String.class);named.setAccessible(true);
   if(Arrays.stream(((Field)field.invoke(null,mc,"player")).getType().getMethods()).noneMatch(m->{try{return (boolean)named.invoke(null,m,"getX");}catch(Exception e){throw new RuntimeException(e);}}))throw new AssertionError("Mapped controller method not found");
  }
  if(game.equals("26.1.2")||game.equals("26.3"))for(String name:List.of("KeyboardHandler","MouseHandler")) {
   Class<?> input=nativeClass.apply("net.minecraft.client."+name);
   if(Arrays.stream(input.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightConsole$build")))throw new AssertionError("Building input lock missing: "+name);
  }
  boolean printerSupported=(boolean)Class.forName("dev.cloudflight.compat.PrinterCapabilities",true,loader).getMethod("supported").invoke(null);
  if(fabric.isModLoaded("litematica-printer") && !game.startsWith("1.") && !game.equals("26.2")) {
   if(!printerSupported)throw new AssertionError("Verified printer was disabled: "+game);
   Class<?> handler=Class.forName("me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",false,loader);
   if(Arrays.stream(handler.getDeclaredMethods()).noneMatch(m->m.getName().contains("buildingTargetWorld")))throw new AssertionError("Printer did not bind to building target data");
   for(String name:List.of("handler.handlers.GuiHandler","handler.ClientPlayerTickHandler","printer.PrintTaskController","printer.PrintOrderController","enums.BlockPrintState"))
    Class.forName("me.aleksilassila.litematica.printer."+name,false,loader).getDeclaredMethods();
   for(Path root:runtime.getRootPaths())try(var paths=Files.walk(root.resolve("dev/cloudflight/building"))) {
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
   if(game.equals("26.1.2") || game.equals("26.3"))
    Class.forName("dev.cloudflight.GhastPrinterStopTest",true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[0]);
  } else if(printerSupported)throw new AssertionError("Unsupported printer incorrectly enabled");
  System.out.println("UNIVERSAL_LINK_OK game="+game+" runtime="+runtime.getMetadata().getVersion()+" classes="+count+"; no Minecraft client started");System.exit(0);
 }
}
