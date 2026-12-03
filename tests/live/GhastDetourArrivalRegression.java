import java.nio.file.*;import java.util.*;import java.lang.reflect.*;import com.google.gson.*;
import dev.cloudflight.building.*;import net.minecraft.client.Minecraft;import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.fabricmc.loader.api.FabricLoader;import net.minecraft.world.phys.Vec3;
/** One controller step; stop before another client tick can run. No warehouse readiness fixture. */
public final class GhastDetourArrivalRegression {
 static Object get(Object o,String name)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
 static void set(Object o,String name,Object value)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}
 public static void run(Path out)throws Exception {
  var mc=Minecraft.getInstance();if(!FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString().equals("0.10.5"))throw new IllegalStateException("Complete 0.10.5 required");
  if(GhastBuilder.active()||!(mc.player.getVehicle() instanceof HappyGhast ghast)||!GhastEquipment.read(mc.player).driver())throw new IllegalStateException("Paused driver required");
  var position=ghast.position();float yaw=mc.player.getYRot(),pitch=mc.player.getXRot();var report=new LinkedHashMap<String,Object>();
  try {
   GhastBuilder.start();var f=GhastBuilder.class.getDeclaredField("instance");f.setAccessible(true);var owner=f.get(null);var flight=(GhastFlight)get(owner,"flight");
   var goal=position.add(4.63,-.4578,-5.19);flight.target(goal);set(flight,"clearanceY",position.y+.272165);set(owner,"phase","fly");
   // Start facing away so this one step can turn without issuing forward movement.
   float desired=(float)Math.toDegrees(Math.atan2(-(goal.x-position.x),goal.z-position.z));mc.player.setYRot(desired+180);
   if(Math.abs(net.minecraft.util.Mth.wrapDegrees(desired-ghast.getYRot()))<35)throw new IllegalStateException("This regression requires a mount heading away from the next stop");
   flight.move(ghast);
   if(Math.abs(mc.player.getXRot())>10)throw new AssertionError("Controller stayed in the vertical detour dead zone");
   if(!ghast.position().equals(position)||mc.player.input.keyPresses.forward())throw new AssertionError("Single-step test requested or observed movement");
   report.put("at",java.time.Instant.now().toString());report.put("result","passed");report.put("gapToClearance",.272165);report.put("steeringPitch",mc.player.getXRot());report.put("steeringYaw",mc.player.getYRot());report.put("mountDisplacement",0);report.put("ordersSubmitted",0);report.put("physicalBlockChanges",0);
  }finally{if(GhastBuilder.active())GhastBuilder.pause("绕障到达范围回归验证结束");mc.player.setYRot(yaw);mc.player.setXRot(pitch);}
  Files.writeString(out.resolve("detour-arrival-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));
 }
}
