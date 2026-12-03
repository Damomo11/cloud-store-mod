import java.nio.file.*;import java.util.*;import java.lang.reflect.*;import com.google.gson.*;
import dev.cloudflight.building.*;import net.minecraft.client.Minecraft;import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.Vec3;import net.fabricmc.loader.api.FabricLoader;import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
public final class StationaryRefillRegression {
 static Object get(Object o,String n)throws Exception{var f=GhastBuilder.class.getDeclaredField(n);f.setAccessible(true);return f.get(o);}
 static void set(Object o,String n,Object v)throws Exception{var f=GhastBuilder.class.getDeclaredField(n);f.setAccessible(true);f.set(o,v);}
 static Object call(Object o,String n,Class<?>[] types,Object...args)throws Exception{var m=GhastBuilder.class.getDeclaredMethod(n,types);m.setAccessible(true);return m.invoke(o,args);}
 public static void run(Path out)throws Exception {
  var mc=Minecraft.getInstance();if(!FabricLoader.getInstance().getModContainer("flight_console").orElseThrow().getMetadata().getVersion().getFriendlyString().equals("0.10.4"))throw new IllegalStateException("Complete 0.10.4 package required");
  if(GhastBuilder.active()||!(mc.player.getVehicle() instanceof HappyGhast g)||!GhastEquipment.read(mc.player).driver())throw new IllegalStateException("Paused bound driver required");
  var report=new LinkedHashMap<String,Object>();var samples=new ArrayList<Object>();Object run;
  try{
   GhastBuilder.start();run=get(null,"instance");for(int i=0;i<3000&&get(run,"phase").equals("scan");i++)call(run,"scan",new Class<?>[0]);
   if(get(run,"phase").equals("scan"))throw new AssertionError("Scan did not finish");int layer=(int)get(run,"layer");
   var physical=new LinkedHashMap<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState>();
   for(var pos:((Map<net.minecraft.core.BlockPos,?>)get(run,"current")).keySet())physical.put(pos,mc.level.getBlockState(pos));
   var start=g.position();set(run,"supplyPosition",start);set(run,"supplyLayer",layer);set(run,"printAfterSupply",true);set(run,"reconciling",true);
   call(run,"scan",new Class<?>[0]);
   if(!start.equals(get(run,"supplyPosition"))||!(boolean)get(run,"printAfterSupply")||(int)get(run,"layer")!=layer)throw new AssertionError("Cold reconciliation discarded the stationary anchor");
   report.put("coldReconciliationPreservesAnchor",true);set(run,"reconciling",false);
   set(run,"supplyPosition",start.add(1,0,0));boolean rejected=false;
   try{call(run,"checkSupplyPosition",new Class<?>[0]);}catch(InvocationTargetException e){if(e.getCause() instanceof IllegalStateException)rejected=true;else throw e;}
   if(!rejected)throw new AssertionError("Changed refill position was accepted");report.put("movedAnchorRejected",true);
   var route=List.of(new LayerRoute.Point(start.x,start.z),new LayerRoute.Point(start.x+2,start.z));set(run,"route",route);set(run,"stop",1);set(run,"workY",layer+1.3);set(run,"phase","print");
   call(run,"back",new Class<?>[]{String.class},"supply");
   if(!(boolean)get(run,"printAfterSupply"))throw new AssertionError("Print continuation was lost");
   var ready=new GhastSupply(Map.of(),false);var rf=GhastSupply.class.getDeclaredField("ready");rf.setAccessible(true);rf.set(ready,true);set(run,"supply",ready);
   GhastBuilder.record("development_stationary_refill_test",Map.of("readiness","test fixture only; no warehouse order or delivery receipt","layer",layer));
   boolean[] done={false};long began=System.currentTimeMillis();float health=mc.player.getHealth();Object owner=run;
   ClientTickEvents.END_CLIENT_TICK.register(client->{if(done[0])return;String result=null;try{
    if(!GhastBuilder.active())throw new IllegalStateException("Test interrupted");if(mc.player.getHealth()<health||g.position().distanceToSqr(start)>.04)throw new AssertionError("Health or stationary position changed");
    var phase=(String)get(owner,"phase");samples.add(Map.of("phase",phase,"pose",GhastEquipment.read(mc.player).pose(),"mount",List.of(g.getX(),g.getY(),g.getZ())));
    if(phase.equals("print")){
     if((int)get(owner,"layer")!=layer||get(owner,"route")!=route||(int)get(owner,"stop")!=1||((GhastFlight)get(owner,"flight")).goal()!=null||(double)get(owner,"workY")!=layer+1.3)throw new AssertionError("Refill changed the construction route, stop, height or layer");
     if(!GhastEquipment.read(mc.player).driver())throw new AssertionError("Printing resumed before confirmed driver seat");
     if(physical.entrySet().stream().anyMatch(e->!mc.level.getBlockState(e.getKey()).equals(e.getValue())))throw new AssertionError("Physical target blocks changed during transition test");result="passed";
    }else if(phase.equals("fly")||phase.equals("scan"))throw new AssertionError("Refill replanned or moved");
    if(System.currentTimeMillis()-began>20000)throw new IllegalStateException("Refill transition timeout");
   }catch(Throwable e){result=e.toString();}
   if(result!=null){done[0]=true;GhastBuilder.pause("原地补货回归验证结束 · "+result);report.put("at",java.time.Instant.now().toString());report.put("result",result);report.put("samples",samples);report.put("layer",layer);report.put("mountDisplacement",g.position().distanceTo(start));report.put("ordersSubmitted",0);report.put("readinessSimulated",true);report.put("physicalBlockChanges",0);try{Files.writeString(out.resolve("stationary-refill-regression.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception ignored){}}
   });
  }catch(Throwable e){if(GhastBuilder.active())GhastBuilder.pause("原地补货验证准备失败");throw e;}
 }
}
