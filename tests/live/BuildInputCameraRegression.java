import java.nio.file.*;import java.util.*;import java.lang.reflect.*;import com.google.gson.*;
import dev.cloudflight.building.*;import dev.cloudflight.compat.MinecraftCompat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
/** No world/order/container mutations. Observe real transfers; exercise only cancelled input handlers. */
public final class BuildInputCameraRegression {
 static boolean registered,guiChecked,finished;static long started;static int movingTicks;static final List<Map<String,Object>> frames=new ArrayList<>();
 static int tracked;static double trackingError;
 static Method handler(Object o,String suffix)throws Exception{return Arrays.stream(o.getClass().getDeclaredMethods()).filter(m->m.getName().endsWith(suffix)).findFirst().orElseThrow();}
 static void cancelled(Object mouse,String suffix,Object... args)throws Exception{
  var m=handler(mouse,suffix);m.setAccessible(true);var ci=new CallbackInfo("input-camera-regression",true);var all=new ArrayList<Object>(Arrays.asList(args));all.add(ci);m.invoke(mouse,all.toArray());
  if(!ci.isCancelled())throw new AssertionError("Manual input escaped: "+suffix);
 }
 static void write(Path out,String name,Object value)throws Exception{Files.writeString(out.resolve(name),new GsonBuilder().setPrettyPrinting().create().toJson(value));}
 public static void run(Path out)throws Exception{
  if(registered)throw new IllegalStateException("Already registered in this JVM");registered=true;started=System.nanoTime();Files.createDirectories(out);
  var mc=Minecraft.getInstance();
  ClientTickEvents.END_CLIENT_TICK.register(client->{if(finished)return;try{
   if(mc.player==null)return;boolean locked=BuildInput.locked();var screen=MinecraftCompat.screen(mc);
   if(locked && screen instanceof net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen && !guiChecked){
    var mouse=mc.mouseHandler;var counts=GhastInventory.counts(true);var cursor=mc.player.containerMenu.getCarried().copy();var menu=mc.player.containerMenu;
    double x=mouse.xpos(),y=mouse.ypos();float yaw=mc.player.getYRot(),pitch=mc.player.getXRot();
    cancelled(mouse,"flightConsole$buildClick",0L,new MouseButtonInfo(0,0),1);
    cancelled(mouse,"flightConsole$buildScroll",0L,0d,1d);cancelled(mouse,"flightConsole$buildLook",.05d);
    cancelled(mouse,"flightConsole$buildPointer");
    for(var m:mouse.getClass().getDeclaredMethods())if(m.getName().equals("onMove")){m.setAccessible(true);m.invoke(mouse,0L,x+400,y+300,400d,300d);}
    if(mc.isWindowActive()){
     if(BuildInput.background()){
      cancelled(mouse,"flightConsole$backgroundCapture");mouse.releaseMouse();mouse.grabMouse();
      if(mouse.isMouseGrabbed())throw new AssertionError("Automatic container recaptured the released cursor");
     }else{
      cancelled(mouse,"flightConsole$keepCapture");mouse.releaseMouse();mouse.grabMouse();
      if(!mouse.isMouseGrabbed())throw new AssertionError("Focused automatic container released cursor capture");
     }
    }
    if(screen!=MinecraftCompat.screen(mc)||menu!=mc.player.containerMenu||!net.minecraft.world.item.ItemStack.matches(cursor,menu.getCarried())||!counts.equals(GhastInventory.counts(true)))throw new AssertionError("Input check changed container contents or screen");
    if(mouse.xpos()!=x||mouse.ypos()!=y||mc.player.getYRot()!=yaw||mc.player.getXRot()!=pitch)throw new AssertionError("Pointer moved during automatic container");
    guiChecked=true;write(out,"input-gui-regression-0121.json",Map.of("at",java.time.Instant.now().toString(),"passed",true,"screen",screen.getClass().getName(),"windowActive",mc.isWindowActive(),"captured",mouse.isMouseGrabbed(),"clickScrollLookPointerCancelled",true,"containerAndCursorUnchanged",true,"worldMutations",0,"ordersSubmitted",0,"journal",GhastBuilder.logDirectory().toString()));
   }
   var motion=GhastBuilder.cameraMotion();var camera=mc.gameRenderer.mainCamera();
   if(locked && BuildInput.background() && motion!=null && screen==null && mc.options.getCameraType().isFirstPerson()){
    double t=(System.nanoTime()-started)/1e9;double speed=motion.horizontalDistance();double target=Math.toDegrees(Math.atan2(-motion.x,motion.z));
    var row=new LinkedHashMap<String,Object>();row.put("t",t);row.put("speed",speed);row.put("targetYaw",target);row.put("cameraYaw",camera.yRot());row.put("cameraPitch",camera.xRot());row.put("playerYaw",mc.player.getYRot());row.put("playerPitch",mc.player.getXRot());row.put("position",List.of(mc.player.getX(),mc.player.getY(),mc.player.getZ()));row.put("health",mc.player.getHealth());row.put("pose",GhastEquipment.read(mc.player).pose());
    if(movingTicks<2400)frames.add(row);if(speed>.1){movingTicks++;double error=Math.abs(net.minecraft.util.Mth.wrapDegrees(camera.yRot()-target));if(error<20){tracked++;trackingError+=error;}}
   }
   if(guiChecked && movingTicks>=600){finished=true;write(out,"camera-motion-regression-0121.json",Map.of("at",java.time.Instant.now().toString(),"movingTicks",movingTicks,"alignedTicks",tracked,"alignedMeanError",tracked==0?0:trackingError/tracked,"frames",frames,"readOnly",true,"journal",GhastBuilder.logDirectory().toString()));}
  }catch(Throwable e){finished=true;try{write(out,"input-camera-regression-error.json",Map.of("at",java.time.Instant.now().toString(),"error",e.toString()));}catch(Exception ignored){}}});
 }
}
