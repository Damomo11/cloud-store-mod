#!/usr/bin/env python3
"""TSL Hub 自动建造离线诊断，输出观察值，不把已知故障当成正确结果。"""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

root = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from test_targets import compiled_target, production_sources

target = '26.3'
compiled = compiled_target(target)
dependencies = (compiled / 'classpath.txt').read_text().strip()
java = Path(os.environ.get('JAVA_HOME', Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon')) / 'bin'
compiler = [java / 'javac', '--release', '25', '-proc:none', '-encoding', 'UTF-8']
src = root / 'src/main/java/dev/cloudflight/building'


def run(kind, body, production, args=(), package='dev.cloudflight'):
    if len(sys.argv) > 2 and kind not in sys.argv[2:]:
        return
    print('===', kind, '===', flush=True)
    with tempfile.TemporaryDirectory() as d:
        here = Path(d)
        probe = here / 'Probe.java'
        probe.write_text('package ' + package + ';\n' + body, encoding='utf-8')
        fixtures = sorted((root / 'src/test' / kind).rglob('*.java'))
        sources = [*fixtures, *(src / (f + '.java') for f in production), probe]
        classes = compiled / 'classes'
        opts = []
        if kind == 'sim':
            # 与 test-build-sim.py 一样从当前源码构建，在临时目录加载模拟世界。
            classes = here / 'production'
            build_target = Path('dev/cloudflight/BuildTarget.class')
            (classes / build_target.parent).mkdir(parents=True)
            shutil.copy2(compiled / 'classes' / build_target, classes / build_target)
            subprocess.run([*compiler, '-cp', str(classes) + os.pathsep + dependencies,
                            '-d', classes, *production_sources(target)], cwd=here, check=True)
            with zipfile.ZipFile(here / 'agent.jar', 'w') as arch:
                arch.writestr('META-INF/MANIFEST.MF',
                              'Manifest-Version: 1.0\nPremain-Class: dev.cloudflight.building.SimBlockItemAccessor\n\n')
            opts = ['-javaagent:agent.jar']
        cp = str(classes) + os.pathsep + dependencies
        subprocess.run([*compiler, '-cp', cp, '-d', here, *sources], cwd=here, check=True)
        runtime = os.pathsep.join([str(here), str(root / 'src/main/resources'), cp])
        for case in args or ['']:
            subprocess.run([java / 'java', '-ea', *opts, '-Djava.awt.headless=true', '-Djava.io.tmpdir=' + d,
                            '-cp', runtime, package + '.Probe', case], cwd=here, check=True)


run('auto-resume',r"""
import dev.cloudflight.building.*;
import com.google.gson.*;
public class Probe {
 public static void main(String[] args) throws Exception {
   BuildProjects.store=new BuildProjectData(java.nio.file.Path.of("resume.json").toAbsolutePath());
   var p=BuildProjects.store.create("fixture","a".repeat(24)+"/00000000-0000-0000-0000-000000000001","minecraft:overworld","fp",new JsonObject(),"b".repeat(64),"00000000-0000-0000-0000-000000000002");
   BuildProjects.id=p.id(); AutoResumeTest.arm();
   var mc=new net.minecraft.client.Minecraft();var cloud=FlightClient.instance().cloud;
   cloud.ready=true;cloud.defer=true;BuildAutoResume.tick(mc);AutoResumeTest.poll(mc);
   var level=mc.level;var ready=new JsonObject();ready.addProperty("ready",true);
   if(!args[0].equals("normal"))mc.level=null;
   cloud.callback.accept(ready);mc.level=level;cloud.defer=false;
   var field=BuildAutoResume.class.getDeclaredField("wait");field.setAccessible(true);
   var w=(BuildResumeWait)field.get(null);var t=BuildResumeWait.class.getDeclaredField("started");t.setAccessible(true);
   // 保持同一连接，只让就绪回调那一帧没有世界。
   if(args[0].equals("world-gap"))t.setLong(w,System.currentTimeMillis()-310_000);
   for(int n=0;n<3;n++)AutoResumeTest.poll(mc);
   if(BuildAutoResume.waiting()||BuildProjects.resumes!=(args[0].equals("world-gap")?0:1))throw new AssertionError("resume timeout");
   System.out.println(args[0]+" requests="+cloud.requests+" waiting="+BuildAutoResume.waiting()+" pastDeadline="+w.expired(System.currentTimeMillis())+" resumes="+BuildProjects.resumes+" status="+BuildAutoResume.status());
 }
}""",['BuildAutoResume','BuildResumeWait','BuildProjectData','BuildCheckCache'],['normal','world-gap','world-restored'])
run('material-work',r"""
import dev.cloudflight.building.*;
import com.google.gson.*;
import java.util.*;
import static dev.cloudflight.BuildMaterialWorkTest.*;
public class Probe {
 static boolean pending(){return BuildProjects.store.action(BuildProjects.project.id()).get("pending").getAsBoolean();}
 public static void main(String[] args) throws Exception {
   var cloud=FlightClient.instance().cloud;
   for(long held:new long[]{0,8}){
     var first=start();steps(first,2);assert pending()&&cloud.commands==1;
     GhastInventory.have=Map.of("minecraft:stone",held);cloud.readRoutes.clear();
     var check=savedCheck();
     var manual=BuildMaterialWork.verifyPending(BuildProjects.project,check,true);
     steps(manual,3);
     if(pending()||cloud.commands!=1)throw new AssertionError("manual acknowledgement");
     System.out.println("acknowledge held="+held+" done="+manual.done()+" pending="+pending()+" sent="+cloud.commands+" reads="+cloud.readRoutes+" status="+manual.status());
   }
   var original=start();steps(original,2);var check=savedCheck();check.add("materials",json("{\"minecraft:dirt\":1}"));
   var removed=BuildMaterialWork.verifyPending(BuildProjects.project,check,true);steps(removed,3);
   System.out.println("changed demand pending="+pending()+" commands="+cloud.commands);
   if(pending()||cloud.commands!=1)throw new AssertionError("old order lost when material list changed");
   var active=start();steps(active,2);cloud.active=true;
   var deadline=BuildMaterialWork.class.getDeclaredField("deadline");deadline.setAccessible(true);
   var poll=BuildMaterialWork.class.getDeclaredField("nextPoll");poll.setAccessible(true);
   int renewals=0;
   // 加速轮询。每次都从离截止时间一秒处检查，避免实际等待一小时。
   for(int i=0;i<12;i++){
     deadline.setLong(active,System.currentTimeMillis()+1000);poll.setLong(active,0);active.tick();
     if(deadline.getLong(active)>System.currentTimeMillis()+290000)renewals++;
   }
   if(renewals>1||cloud.commands!=1)throw new AssertionError("unchanged activity renewed indefinitely");
   System.out.println("unchanged active /me renewed="+renewals+" done="+active.done()+" pending="+pending()+" sent="+cloud.commands);
 }
}""",['BuildMaterialWork','BuildCraftDependencies','BuildMaterialReply','../HubCraftReply'])

run('sim',r"""
import java.util.*;
import static dev.cloudflight.building.SimClient.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
public class Probe {
 static void addCell(BlockPos p,boolean done){
   blueprint.put(p,Blocks.STONE.defaultBlockState());
   if(p.getY()==64)blocks.put(p.below(),Blocks.STONE.defaultBlockState());
   if(done)blocks.put(p,blueprint.get(p));
 }
 static void finish(BuildSimEngine sim)throws Throwable{
   while(time<sim.limit&&GhastBuilder.active())sim.tick();
   if(GhastBuilder.active())throw new AssertionError("tick limit: "+sim.scenario+" "+sim.run.status);
   var mismatches=blueprint.entrySet().stream().filter(e->e.getValue()!=sim.serverState(e.getKey())).toList();
   System.out.println(sim.scenario+" phase="+sim.run.phase()+" mismatches="+mismatches.size()+" confirmed="+sim.run.confirmed+"/"+sim.run.totalTargets+" failures="+sim.run.cells.deferred.failures()+" status="+sim.run.status);
 }
 static void revert(boolean zoned,boolean breakIt)throws Throwable{
   var sim=new BuildSimEngine("revert zone="+zoned+" mutate="+breakIt,1,6000);
   position(new Vec3(29.5,66,29.5));sim.add(Items.STONE,32);
   var a=new BlockPos(29,64,29);addCell(a,true);
   var b=new BlockPos(zoned?93:32,64,29);
   addCell(b,false);addCell(b.east(),false);sim.start();
   while(time<sim.limit && GhastBuilder.active() && (zoned?sim.run.verifiedBlocks==0:!sim.run.layerStarted))sim.tick();
   if(!GhastBuilder.active()||time>=sim.limit)throw new AssertionError("probe never reached boundary: "+sim.run.status);
   if(breakIt){
     if(!World.hasChunkAt(a))throw new AssertionError("unloaded mutation");
     sim.echo(a,Blocks.AIR.defaultBlockState());
     if(zoned){
       sim.echo(a,Blocks.AIR.defaultBlockState());sim.snapshot(a.getX()>>4,a.getZ()>>4);
       if(sim.run.cells.deferred.failures()!=1)throw new AssertionError("duplicate rollback");
       sim.echo(a,Blocks.STONE.defaultBlockState());
       if(sim.run.cells.deferred.failures()!=0)throw new AssertionError("restored cell remains missing");
       sim.echo(a,Blocks.AIR.defaultBlockState());
     }
   }
   finish(sim);
   if(zoned)sim.run.zoning().validate(sim.run.plan,sim.run.cells.deferred,sim.run.totalTargets);
   if(sim.run.confirmed!=(breakIt&&zoned?2:3)||sim.run.cells.deferred.failures()!=(breakIt&&zoned?1:0))throw new AssertionError("unreported rollback");
 }
 static void scope()throws Throwable{
   var sim=new BuildSimEngine("scope",1,6000);position(new Vec3(29.5,67,29.5));
   var low=new BlockPos(29,64,29);addCell(low,true);addCell(low.east(),true);addCell(low.above(),true);addCell(new BlockPos(93,65,29),false);
   sim.start();
   if(!World.hasChunkAt(low.above())||!World.hasChunkAt(new BlockPos(93,65,29)))throw new AssertionError("unloaded scope");
   var p=new GhastProjectionPlan(null,null,true,65);
   for(int i=0;i<6000&&!p.done();i++)p.tick();
   if(!p.done())throw new AssertionError("scope not ready");
   var window=p.materialSlice(2,65,null);
   var missing=blueprint.entrySet().stream().filter(e->e.getKey().getY()>=65&&e.getValue()!=sim.serverState(e.getKey())).count();
   if(missing!=1||p.preflightRemaining()!=1||p.previewDemand().get(Items.STONE)!=1||window.demand().get(Items.STONE)!=1)
     throw new AssertionError("scope mismatch");
   System.out.println("scope raw="+p.totalTargets()+" fromY65="+p.targetsFrom(65)+" checkRemaining="+p.preflightRemaining()+" fullDemand="+p.previewDemand().get(Items.STONE)+" sliceDemand="+window.demand().get(Items.STONE)+" actualMissing="+missing);
 }
 static void top(boolean zoned)throws Throwable{
   var sim=new BuildSimEngine("handoff zone="+zoned,1,6000);int x=zoned?63:29;position(new Vec3(x-4.5,66.7,29.5));sim.add(Items.STONE,32);
   var a=new BlockPos(x,64,29);addCell(a,false);addCell(a.east(),false);addCell(a.above(),true);

   sim.start();finish(sim);
   if(sim.run.confirmed!=1||sim.run.cells.deferred.failures()!=2)throw new AssertionError("start height differs across zone boundary");
 }
 static void switches(String hand)throws Throwable{
   var lever=Blocks.LEVER.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.ATTACH_FACE,net.minecraft.world.level.block.state.properties.AttachFace.FLOOR);
   for(var before:List.of(lever,Blocks.REPEATER.defaultBlockState(),Blocks.COMPARATOR.defaultBlockState())){
     var sim=new BuildSimEngine("switch "+before.getBlock()+" hand="+hand,1,6000);position(new Vec3(26.5,66,29.5));
     var pos=new BlockPos(29,64,29);
     var wanted=before==lever?lever.cycle(net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED):
         before.is(Blocks.REPEATER)?before.cycle(net.minecraft.world.level.block.RepeaterBlock.DELAY):
         before.cycle(net.minecraft.world.level.block.ComparatorBlock.MODE);
     blueprint.put(pos,wanted);blocks.put(pos,before);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
     for(int i=0;i<36;i++){
       if(hand.equals("space")&&i==6)continue;
       var item=hand.equals("stick")&&i==6?Items.STICK:Items.STONE;
       sim.inventory.stock(i,new net.minecraft.world.item.ItemStack(item,64));
     }
     sim.start();finish(sim);
     if(sim.toggles!=(hand.equals("full")?0:1)||sim.count("live_repair_planned")!=0
           ||hand.equals("full")&&!sim.run.status.contains("空手"))throw new AssertionError("unsafe or missing hand");
     System.out.println("switch toggles="+sim.toggles+" clicks="+sim.count("place_intent")+" repairs="+sim.count("live_repair_planned")+" ticks="+time);
   }
 }
 static void interruptedOrder(String mode)throws Throwable{
   var sim=new BuildSimEngine(mode,1,6000);var a=new BlockPos(29,64,29);addCell(a,false);position(new Vec3(29.5,66,29.5));sim.start();
   set(rider,"vehicle",null);position(ghast.position());sim.run.transition("back","original");
   // 用真实检查点格式构造一个带请求号、服务器暂时查不到的取货单。
   var order=sim.original(8).checkpoint();
   order.getAsJsonObject("order").remove("minecraft:stone|sim");
   order.getAsJsonObject("order").addProperty("minecraft:stone|"+"a".repeat(40),8);
   order.addProperty("requestId",UUID.randomUUID().toString());
   order.addProperty("trackedRequest",true);order.addProperty("stage","uncertain");
   order.addProperty("deliveryKind","OTHER");
   if(mode.equals("evidence")){
     sim.add(Items.STONE,3);
     var s=GhastSupply.recover(order);s.tick();
     // 保存时已观察到三件。丢弃旧连接未到的回包，在随身物品改变后恢复。
     order=s.checkpoint();sim.events.clear();
     System.out.println("evidence before restart "+order.get("verifiedDelta")+" first="+(order.get("firstItemAt").getAsLong()>0));
     rider.getInventory().clearContent();
   }
   if(mode.equals("three-zero")){
     order.addProperty("stage","receive");order.addProperty("partialBatches",2);
     order.addProperty("deliveryKind","UNAVAILABLE");order.add("serverDelivered",new com.google.gson.JsonObject());
   }
   var supply=GhastSupply.recover(order);
   sim.run.stock.supply=supply;sim.run.reconciling=true;sim.run.stock.supplyPosition=ghast.position();sim.run.stock.supplyLayer=sim.run.layer;
   sim.run.transition("supply","check");
   if(mode.equals("three-zero")){
     for(int i=0;i<260&&GhastBuilder.active();i++)sim.tick();
     var saved=supply.checkpoint();
     System.out.println("third no_delivery pending="+supply.pending()+" phase="+sim.run.phase()+" partialBatches="+saved.get("partialBatches")+" status="+sim.run.status);
     var review=GhastSupply.recover(saved);
     for(int i=0;i<220&&!review.ready();i++){time++;sim.drain();review.tick();}
     if(!review.ready()||review.pending()||sim.withdrawPosts!=0||!review.stopAfterReview())throw new AssertionError("read-only recovery");
     System.out.println("recovery allowed posts="+sim.withdrawPosts+" pending="+review.pending());
     return;
   }
   supply.tick();
   if(sim.withdrawPosts!=0)throw new AssertionError("unexpected early submission");
   if(mode.startsWith("pause")){
     if(!mode.equals("pause")){
       time++;sim.drain();supply.tick();
       if(sim.quotes!=1)throw new AssertionError("missing quote");
       if(mode.equals("pause-ready")){time++;sim.drain();}
     }
     GhastBuilder.pause("玩家按 Esc 退出自动搭建");
   }
   for(int i=0;i<12;i++){
     time++;sim.drain();
     if(GhastBuilder.active()&&mode.equals("live")&&sim.withdrawPosts==0)supply.tick();
   }
   if(sim.withdrawPosts!=(mode.equals("live")?1:0))throw new AssertionError("withdraw dispatch: "+mode);
   if(mode.equals("evidence")){
     int reads=sim.statusReads.size();
     var retry=GhastSupply.recover(supply.checkpoint());retry.tick();
     if(sim.statusReads.size()!=reads+1||sim.withdrawPosts!=0)throw new AssertionError("conflict prevents fresh read");
   }
   System.out.println(mode+" phase="+sim.run.phase()+" statusReads="+sim.statusReads.size()+" quote="+sim.quotes+" posts="+sim.withdrawPosts+" debited="+sim.debited);
 }
 public static void main(String[] args)throws Throwable{
   boot();
   scope();
   revert(true,false);revert(true,true);revert(false,true);
   top(false);top(true);
   for(String hand:List.of("space","stick","full"))switches(hand);
   for(String mode:List.of("live","pause","pause-quote","pause-ready","evidence","three-zero"))interruptedOrder(mode);
 }
}""", [], package="dev.cloudflight.building")
