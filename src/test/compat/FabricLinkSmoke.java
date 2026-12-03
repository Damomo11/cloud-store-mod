import java.nio.file.*;import java.util.*;import java.util.zip.ZipFile;
import net.fabricmc.api.EnvType;import net.fabricmc.loader.impl.launch.knot.Knot;
/** Initialize Fabric and apply mixins without starting Minecraft, creating a window, or joining a world. */
public final class FabricLinkSmoke {
 public static void main(String[] args)throws Exception {
  Path jar=Path.of(args[0]);boolean printer=Boolean.parseBoolean(args[1]);
  ClassLoader loader=new Knot(EnvType.CLIENT).init(Arrays.copyOfRange(args,2,args.length));
  int count=0;
  try(var zip=new ZipFile(jar.toFile())) {
   for(var entry:Collections.list(zip.entries())) {
    String name=entry.getName();
    if(!name.startsWith("dev/cloudflight/")||!name.endsWith(".class")||name.contains("/mixin/"))continue;
    if(!printer&&(name.contains("/building/")||name.endsWith("/GhastBuildModal.class")))continue;
    Class<?> type=Class.forName(name.substring(0,name.length()-6).replace('/','.'),false,loader);
    type.getDeclaredMethods();type.getDeclaredFields();type.getDeclaredConstructors();count++;
   }
  }
  Class<?> listener=Class.forName("net.minecraft.client.multiplayer.ClientPacketListener",false,loader);
  if(Arrays.stream(listener.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightTime")))throw new AssertionError("Flight packet mixin did not apply");
  Class<?> connect=Class.forName("net.minecraft.client.gui.screens.ConnectScreen",false,loader);
  if(Arrays.stream(connect.getDeclaredMethods()).noneMatch(m->m.getName().contains("rememberTarget")))throw new AssertionError("Reconnect target mixin did not apply");
  for(String name:List.of("KeyboardHandler","MouseHandler")) {
   Class<?> input=Class.forName("net.minecraft.client."+name,false,loader);
   if(Arrays.stream(input.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightConsole$build")))throw new AssertionError("Building input lock mixin did not apply: "+name);
  }
  if(!printer && (boolean)Class.forName("dev.cloudflight.building.BuildInput",true,loader).getMethod("locked").invoke(null))
      throw new AssertionError("Input lock must remain inactive without optional building mods");
  String target=(String)Class.forName("dev.cloudflight.BuildTarget",true,loader).getField("MINECRAFT").get(null);
  if(printer&&target.equals("26.1.2"))for(String simple:List.of("utils.ConfigUtils","utils.LitematicaUtils","printer.ActionManager","utils.CloudStoreUtils","utils.BreakUtils")) {
   Class<?> type=Class.forName("me.aleksilassila.litematica.printer."+simple,false,loader);
   if(Arrays.stream(type.getDeclaredMethods()).noneMatch(m->m.getName().contains("flightConsole$")))throw new AssertionError("Printer guard did not apply: "+simple);
  }
  if(printer&&target.equals("26.3"))for(String name:List.of("PrinterGate","PrinterAccess","MiningGuard")) {
   Class.forName("me.aleksilassila.litematica.printer.compat26_3."+name,false,loader).getDeclaredMethods();
  }
  if(printer) {
   var handler=Class.forName("me.aleksilassila.litematica.printer.handler.handlers.PrintHandler",false,loader);
   if(Arrays.stream(handler.getDeclaredMethods()).noneMatch(m->m.getName().contains("buildingTargetWorld")))throw new AssertionError("Printer did not bind to building target data");
   for(String name:List.of("handler.handlers.GuiHandler","handler.ClientPlayerTickHandler","printer.PrintTaskController","printer.PrintOrderController","enums.BlockPrintState"))
    Class.forName("me.aleksilassila.litematica.printer."+name,false,loader).getDeclaredMethods();
  }
  if(target.equals("26.3")) {
   var field=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");field.setAccessible(true);
   var unsafe=(sun.misc.Unsafe)field.get(null);
   Class<?> game=Class.forName("net.minecraft.client.Minecraft",false,loader);
   Object initializingGame=unsafe.allocateInstance(game);
   Object screen=Class.forName("dev.cloudflight.compat.MinecraftCompat",true,loader).getMethod("screen",game).invoke(null,initializingGame);
   if(screen!=null)throw new AssertionError("Uninitialized game GUI must return no screen");
  }
  System.out.println("COMPATIBILITY_SMOKE_OK classes="+count+" printer="+printer+"; no Minecraft client started");
  System.exit(0);
 }
}
