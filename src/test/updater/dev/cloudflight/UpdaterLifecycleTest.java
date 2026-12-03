package dev.cloudflight;
import java.nio.file.*;import java.lang.reflect.*;import java.util.*;import java.util.concurrent.*;
import net.fabricmc.loader.api.FabricLoader;
public class UpdaterLifecycleTest {
 private static int checks;
 private static void check(boolean ok,String reason){checks++;if(!ok)throw new AssertionError(reason);}
 private static Field field(String name)throws Exception{var f=HubUpdater.class.getDeclaredField(name);f.setAccessible(true);return f;}
 private static Path pending(Path root,String version)throws Exception{
  var p=root.resolve("updates/pending.properties");Files.createDirectories(p.getParent());Files.writeString(p,"version="+version+"\nnotes=fixture\n");return p;
 }
 private static final class Queue extends AbstractExecutorService {
  int submitted;public void execute(Runnable r){submitted++;}
  public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
 }
 private static Queue queue(HubUpdater updater)throws Exception{
  ((ExecutorService)field("worker").get(updater)).shutdownNow();var queue=new Queue();field("worker").set(updater,queue);return queue;
 }
 public static void main(String[] args)throws Exception{
  Path base=Path.of(args[0]);FabricLoader.origin=base.resolve("mods/current.jar");Files.createDirectories(FabricLoader.origin.getParent());Files.writeString(FabricLoader.origin,"fixture");
  for(String version:List.of("0.8.9","0.8.8")){
   Path root=base.resolve("applied-"+version);Path p=pending(root,version);var updater=new HubUpdater(new FlightClient(),root);
   check(!Files.exists(p),"Applied update must clear its plan at the main menu");
   check(!updater.hasPendingUpdate(),"Completed update must not block future checks without a player");
   var work=queue(updater);updater.tick();check(work.submitted==1,"Main-menu startup must automatically check even after an update");
  }
  Path root=base.resolve("pending-newer");Path p=pending(root,"0.8.10");int launches=HubUpdateInstaller.launches;var waiting=new HubUpdater(new FlightClient(),root);
  check(Files.exists(p)&&waiting.hasPendingUpdate(),"A newer pending update must stay intact");
  check(HubUpdateInstaller.launches==launches+1,"Newer update installer is armed without joining a server");
  check(waiting.status().contains("完全退出")&&waiting.status().contains("客户端"),"Pending status must explain a full client restart");
  try{waiting.check();throw new AssertionError("Pending update should remain guarded");}catch(IllegalStateException e){check(e.getMessage().contains("重新进入服务器不会生效"),"Manual check must explain reconnecting is insufficient");}
  var waitingWork=queue(waiting);waiting.tick();check(waitingWork.submitted==0,"Pending installer must not race a second download");
  var fresh=new HubUpdater(new FlightClient(),base.resolve("fresh"));var work=queue(fresh);long before=System.currentTimeMillis();fresh.tick();long next=field("nextCheck").getLong(fresh);
  check(work.submitted==1,"First main-menu tick triggers the first check");
  check(next>=before+60_000&&next<=System.currentTimeMillis()+60_000,"Checks are scheduled one minute apart");
  field("busy").setBoolean(fresh,false);fresh.tick();check(work.submitted==1,"Ticks before the deadline must not flood the server");
  field("nextCheck").setLong(fresh,System.currentTimeMillis()-1);fresh.tick();check(work.submitted==2,"A due one-minute timer triggers another check");
  var method=HubUpdater.class.getDeclaredMethod("installedJar");method.setAccessible(true);
  check(method.invoke(fresh).equals(FabricLoader.origin.toRealPath()),"Existing mod origins remain valid update targets");
  Files.delete(FabricLoader.origin);
  try{method.invoke(fresh);throw new AssertionError("Missing origin must be rejected");}catch(InvocationTargetException e){check(e.getCause().getMessage().contains("运行中的插件文件已被移动或替换"),"Moved origins must report the actual cause");}
  check(HubUpdater.UPDATE_SOURCE.equals("https://github.com/Damomo11/cloud-store-mod/releases/download/tslhub-updates/latest.json"),"All supported game versions use the GitHub release update channel");
  var validate=HubUpdater.class.getDeclaredMethod("validateJar",Path.class,String.class);validate.setAccessible(true);
  for(String game:List.of("26.1.2","26.3")) {
   var jar=base.resolve("target-"+game+".jar");
   try(var zip=new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
    zip.putNextEntry(new java.util.zip.ZipEntry("fabric.mod.json"));
    String json="{\"id\":\"flight_console\",\"version\":\"0.9.1\",\"depends\":{\"minecraft\":\""+game+"\"}}";
    zip.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
   }
   if(game.equals(BuildTarget.MINECRAFT)){validate.invoke(null,jar,"0.9.1");check(true,"Matching game update is accepted");}
   else try{validate.invoke(null,jar,"0.9.1");throw new AssertionError("Cross-version update was accepted");}
    catch(InvocationTargetException e){check(e.getCause() instanceof java.io.IOException,"Cross-version update is rejected before installation");}
  }
  System.out.println("Passed "+checks+" main-menu update lifecycle and one-minute timer checks");
 }
}
