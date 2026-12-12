package dev.cloudflight;

import com.google.gson.*;import java.io.*;import java.lang.reflect.*;import java.nio.file.*;import java.util.*;import java.util.concurrent.*;import java.util.jar.*;
import net.fabricmc.loader.api.FabricLoader;

/** Exercise real checks, bounded downloads, metadata verification and plan commits with controlled scheduling. */
public final class UpdaterReplacementTest {
 static int checks;static final String URL="https://101.42.109.219/tsl-hub/fixture.jar";static Path base;
 static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
 static Field field(String name)throws Exception{var f=HubUpdater.class.getDeclaredField(name);f.setAccessible(true);return f;}
 static final class Queue extends AbstractExecutorService {
  final Deque<Runnable> tasks=new ArrayDeque<>();public void execute(Runnable task){tasks.add(task);}void next(){tasks.remove().run();}void all(){while(!tasks.isEmpty())next();}
  public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
 }
 static byte[] jar(String version,String game)throws Exception{
  var bytes=new ByteArrayOutputStream();try(var out=new JarOutputStream(bytes)){out.putNextEntry(new JarEntry("fabric.mod.json"));out.write(("{\"id\":\"flight_console\",\"version\":\""+version+"\",\"depends\":{\"minecraft\":\""+game+"\"}}").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();}return bytes.toByteArray();
 }
 static Properties properties(Path file)throws Exception{var p=new Properties();try(var reader=Files.newBufferedReader(file)){p.load(reader);}return p;}
 static void prepared(Path root,String version)throws Exception{
  var dir=root.resolve("updates");Files.createDirectories(dir);var source=dir.resolve("prepared-"+version+".jar");Files.write(source,jar(version,BuildTarget.MINECRAFT));
  var p=new Properties();p.setProperty("version",version);p.setProperty("notes","prepared "+version);p.setProperty("source",source.toString());p.setProperty("target",FabricLoader.origin.toRealPath().toString());p.setProperty("sha256",HubUpdater.sha256(Files.readAllBytes(source)));p.setProperty("previousSha256",HubUpdater.sha256(Files.readAllBytes(FabricLoader.origin)));
  var text=new StringWriter();p.store(text,"fixture");HubCloudSettings.write(dir.resolve("pending.properties"),text.toString());
 }
 static final class Fixture {
  final Path root,plan;final HubUpdater updater;final Queue work=new Queue();final UpdateHttpFixture http=new UpdateHttpFixture();final byte[] oldPlan;final int launches;
  Fixture(String name,boolean pending)throws Exception{
   root=base.resolve(name).toAbsolutePath();plan=root.resolve("updates/pending.properties");FabricLoader.origin=root.resolve("mods/current.jar");Files.createDirectories(FabricLoader.origin.getParent());Files.writeString(FabricLoader.origin,"running fixture jar");
   if(pending)prepared(root,"0.8.10");oldPlan=pending?Files.readAllBytes(plan):new byte[0];updater=new HubUpdater(new FlightClient(),root);launches=HubUpdateInstaller.launches;
   ((ExecutorService)field("worker").get(updater)).shutdownNow();field("worker").set(updater,work);field("http").set(updater,http);
  }
  void offer(String version,byte[] payload)throws Exception{
   var json=new JsonObject();json.addProperty("modId","flight_console");json.addProperty("minecraft",BuildTarget.MINECRAFT);json.addProperty("version",version);json.addProperty("url",URL);json.addProperty("bytes",payload.length);json.addProperty("sha256",HubUpdater.sha256(payload));json.addProperty("notes","new "+version);
   http.bodies.put(updater.source(),json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));http.bodies.put(URL,payload);
  }
  void preserved()throws Exception{
   check(Arrays.equals(oldPlan,Files.readAllBytes(plan)),"failed/same/older release preserves pending plan byte for byte");var p=properties(plan);check(HubUpdater.sha256(Files.readAllBytes(Path.of(p.getProperty("source")))).equals(p.getProperty("sha256")),"original prepared artifact intact");check(HubUpdateInstaller.launches==launches,"existing waiting installer reused");
  }
 }
 public static void main(String[] args)throws Exception{
  base=Path.of(args[0]);byte[] next=jar("0.8.11",BuildTarget.MINECRAFT);
  var f=new Fixture("replace",true);f.offer("0.8.11",next);f.updater.check();f.preserved();f.work.next();f.preserved();check(f.updater.busy()&&f.work.tasks.size()==1,"new download queued while old plan stays installed");
  try{f.updater.check();throw new AssertionError("concurrent check accepted");}catch(IllegalStateException expected){check(true,"duplicate check blocked while busy");}
  f.work.next();var p=properties(f.plan);check(p.getProperty("version").equals("0.8.11"),"new validated release replaces pending version");check(HubUpdater.sha256(Files.readAllBytes(Path.of(p.getProperty("source")))).equals(HubUpdater.sha256(next)),"replacement references fully verified artifact");
  check(Files.readString(FabricLoader.origin).equals("running fixture jar"),"running JAR never modified");check(Files.exists(f.root.resolve("updates/prepared-0.8.10.jar")),"old artifact retained");check(HubUpdateInstaller.launches==f.launches,"replacement does not spawn a second installer");check(!f.updater.busy()&&f.updater.latestVersion().isEmpty()&&f.updater.hasPendingUpdate(),"no duplicate download offered after commit");f.updater.stopping();check(HubUpdateInstaller.launches==f.launches,"exit hook reuses same waiting helper");
  for(String version:List.of("0.8.10","0.8.9","0.8.8")){
   f=new Fixture("same-or-older-"+version,true);f.offer(version,jar(version,BuildTarget.MINECRAFT));f.updater.check();f.work.all();f.preserved();check(f.http.requests.size()==1,"same/older manifest never downloads a JAR");check(f.updater.status().contains("0.8.10")&&f.updater.notes().equals("prepared 0.8.10"),"pending version and notes stay accurate");
  }
  for(String mode:List.of("digest","metadata","network","installed-changed","manifest")){
   f=new Fixture("failure-"+mode,true);f.offer("0.8.11",mode.equals("metadata")?jar("0.8.11","unsupported-game"):next);
   if(mode.equals("digest")){byte[] bad=next.clone();bad[bad.length-1]^=1;f.http.bodies.put(URL,bad);}
   if(mode.equals("network"))f.http.fail=URL;
   if(mode.equals("installed-changed")){Path target=FabricLoader.origin;f.http.beforeJar=()->{try{Files.writeString(target,"manually changed running file");}catch(IOException e){throw new AssertionError(e);}};}
   if(mode.equals("manifest"))f.http.fail=HubUpdater.UPDATE_SOURCE;
   f.updater.check();f.work.all();f.preserved();check(!f.updater.busy()&&f.updater.status().contains("保留"),"failure visible while preserving original install plan: "+mode);check(!f.updater.status().contains("安装程序启动失败"),"download/check error not misreported as installer error");
   if(mode.equals("network")){f.http.fail="";f.updater.download();f.work.all();check(properties(f.plan).getProperty("version").equals("0.8.11"),"manual retry succeeds while older pending update exists");}
  }
  f=new Fixture("pending-advanced-during-download",true);f.offer("0.8.11",next);final var race=f;byte[][] advanced={null};f.http.beforeJar=()->{try{prepared(race.root,"0.8.12");advanced[0]=Files.readAllBytes(race.plan);}catch(Exception e){throw new AssertionError(e);}};
  f.updater.check();f.work.all();check(Arrays.equals(advanced[0],Files.readAllBytes(f.plan)),"late older download cannot overwrite a newer prepared version");check(f.updater.status().contains("0.8.12"),"reports newer prepared version");try(var files=Files.list(f.root.resolve("updates"))){check(files.noneMatch(file->file.getFileName().toString().endsWith(".tmp")),"unused temporary download removed");}
  f=new Fixture("fresh",false);f.offer("0.8.11",next);f.updater.check();f.work.all();check(properties(f.plan).getProperty("version").equals("0.8.11"),"first download still stages normally");check(HubUpdateInstaller.launches==f.launches+1,"first download arms one installer");
  completeHistory();
  updateChannels();
  System.out.println("UpdaterReplacementTest: "+checks+" replacement, failure, downgrade and scheduling checks passed");
 }
 static void updateChannels()throws Exception{
  String beta="0.8.11-beta.2",stable="0.8.11";
  var jar=jar(beta,BuildTarget.MINECRAFT);
  var f=new Fixture("stable-default",false);
  check(!f.updater.betaEnabled() && f.updater.source().equals(HubUpdater.UPDATE_SOURCE),"default must be stable");
  f.offer(beta,jar);f.updater.check();f.work.all();
  check(!f.http.requests.contains(URL) && !Files.exists(f.plan),"reject a beta even if the stable feed is misconfigured");
  f.updater.setBetaEnabled(true);
  check(f.updater.source().equals("https://101.42.109.219/tsl-hub/beta/latest.json") &&
      new HubUpdater(new FlightClient(),f.root).betaEnabled(),"opt-in survives restart");
  f.offer(beta,jar);
  var feed=JsonParser.parseString(new String(f.http.bodies.get(f.updater.source()),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
  var history=new JsonArray();var row=new JsonObject();row.addProperty("version",beta);history.add(row);feed.add("history",history);
  f.http.bodies.put(f.updater.source(),feed.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  f.updater.tick();f.work.all();
  check(properties(f.plan).getProperty("version").equals(beta) && f.updater.history().stream().anyMatch(x->x.version().equals(beta)),"opt-in stages beta with history");
  f.updater.setBetaEnabled(false);
  check(!Files.exists(f.plan) && f.updater.history().stream().noneMatch(x->x.version().equals(beta))
      && !new HubUpdater(new FlightClient(),f.root).betaEnabled(),"opt-out cancels staged beta and hides beta history");
  f.offer(stable,jar(stable,BuildTarget.MINECRAFT));f.updater.tick();f.work.all();
  check(properties(f.plan).getProperty("version").equals(stable),"stable check immediately after opt-out");
  var all=new Fixture("both-releases",false);all.updater.setBetaEnabled(true);
  all.offer(beta,jar);all.updater.check();all.work.all();
  all.offer(stable,jar(stable,BuildTarget.MINECRAFT));all.updater.check();all.work.all();all.updater.setBetaEnabled(false);
  check(properties(all.plan).getProperty("version").equals(stable),"stable succeeds beta with same base and survives opt-out");
  var race=new Fixture("beta-switch-race",true);race.updater.setBetaEnabled(true);race.offer(beta,jar);
  race.http.beforeJar=()->{try{race.updater.setBetaEnabled(false);}catch(IOException error){throw new AssertionError(error);}};
  race.updater.check();race.work.all();race.preserved();
  check(!race.updater.busy() && race.updater.latestVersion().isBlank(),"late beta did not overwrite pending stable or leave retry button");
  var orphan=new Fixture("disabled-on-startup",false);prepared(orphan.root,beta);int launches=HubUpdateInstaller.launches;
  var reboot=new HubUpdater(new FlightClient(),orphan.root);
  check(!reboot.hasPendingUpdate() && HubUpdateInstaller.launches==launches,"orphan beta disarmed on startup");
  FabricLoader.version=beta;
  try{
   var installed=new Fixture("installed-beta",false);installed.offer("0.8.10",jar("0.8.10",BuildTarget.MINECRAFT));
   installed.updater.check();installed.work.all();
   check(!Files.exists(installed.plan) && !installed.http.requests.contains(URL),"opt-out must not downgrade an installed beta");
   installed.offer(stable,jar(stable,BuildTarget.MINECRAFT));installed.updater.check();installed.work.all();
   check(properties(installed.plan).getProperty("version").equals(stable),"installed beta can move to matching stable");
  }finally{FabricLoader.version="0.8.9";}
 }
 static void completeHistory()throws Exception{
  final String archive="https://101.42.109.219/tsl-hub/history.json";
  var complete=new JsonArray();var recent=new JsonArray();
  for(int i=119;i>=0;i--){var row=new JsonObject();row.addProperty("version","9.0."+i);row.addProperty("date","2026-12-09");row.addProperty("notes","完整历史说明".repeat(80));complete.add(row);if(recent.size()<64){var summary=row.deepCopy();summary.addProperty("notes","历史摘要");recent.add(summary);}}
  byte[] full=complete.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);check(full.length>64000,"archive fixture did not exceed the old manifest byte limit");
  for(String mode:List.of("complete","legacy","network","oversized","foreign")){
   var f=new Fixture("history-"+mode,true);int bundled=f.updater.history().size();check(bundled>64,"bundled history was still truncated to 64 versions");
   f.offer("0.8.10",jar("0.8.10",BuildTarget.MINECRAFT));var json=JsonParser.parseString(new String(f.http.bodies.get(HubUpdater.UPDATE_SOURCE),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();json.add("history",recent);
   if(!mode.equals("legacy"))json.addProperty("historyUrl",mode.equals("foreign")?"https://other.invalid/history.json":archive);
   f.http.bodies.put(HubUpdater.UPDATE_SOURCE,json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
   f.http.bodies.put(archive,mode.equals("oversized")?new byte[512*1024+1]:full);if(mode.equals("network"))f.http.fail=archive;
   f.updater.check();f.work.all();f.preserved();
   check(f.updater.history().stream().anyMatch(r->r.version().equals("0.8.0")),"archive refresh discarded older bundled history: "+mode);
   check(f.updater.history().size()==bundled+(mode.equals("complete")?120:64),"history count lost older releases or ignored archive bounds: "+mode);
   if(mode.equals("complete"))check(f.updater.history().stream().anyMatch(r->r.version().equals("9.0.0")),"complete archive stopped at the 64th release");
   if(mode.equals("foreign"))check(f.http.requests.stream().noneMatch(u->u.contains("other.invalid")),"history refresh requested a foreign update origin");
   check(!f.updater.status().contains("检查更新失败"),"optional history failure broke normal update checks: "+mode);
  }
 }
}
