#!/usr/bin/env python3
"""Exercise the compiled builder's retry exits without a window, network, player or active printer."""
from pathlib import Path
import os
import subprocess

root = Path(__file__).resolve().parent
target = os.environ.get('HUB_MC_TARGET', '26.3')
compiled = root / ('build' if target == '26.3' else 'build/26.1.2')
classpath = str(compiled / 'classes') + ':' + (compiled / 'classpath.txt').read_text()
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
work = root / 'build/test-builder-control' / target
classes = work / 'classes'
classes.mkdir(parents=True, exist_ok=True)
source = work / 'GhastRetryControlTest.java'
source.write_text(r'''
package dev.cloudflight;
import dev.cloudflight.building.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

public final class GhastRetryControlTest {
    static Object get(Object owner,String key)throws Exception{var f=owner.getClass().getDeclaredField(key);f.setAccessible(true);return f.get(owner);}
    static void set(Object owner,String key,Object value)throws Exception{var f=owner.getClass().getDeclaredField(key);f.setAccessible(true);f.set(owner,value);}
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var uf=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");uf.setAccessible(true);var memory=(sun.misc.Unsafe)uf.get(null);
        var client=(Minecraft)memory.allocateInstance(Minecraft.class);
        var singleton=Minecraft.class.getDeclaredField("instance");singleton.setAccessible(true);singleton.set(null,client);
        // Reuse the existing headless vanilla world; only block reads are implemented.
        var world=GhastPlacementTest.class.getDeclaredMethod("world");world.setAccessible(true);client.level=(net.minecraft.client.multiplayer.ClientLevel)world.invoke(null);
        var holder=Items.STONE.builtInRegistryHolder();
        try{if(!(boolean)holder.getClass().getMethod("areComponentsBound").invoke(holder))holder.getClass().getMethod("bindComponents",net.minecraft.core.component.DataComponentMap.class).invoke(holder,net.minecraft.core.component.DataComponentMap.builder().set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE,64).build());}catch(NoSuchMethodException older){}
        var constructor=GhastBuilder.class.getDeclaredConstructor();constructor.setAccessible(true);
        var next=GhastBuilder.class.getDeclaredMethod("nextStop");next.setAccessible(true);
        var instance=GhastBuilder.class.getDeclaredField("instance");instance.setAccessible(true);
        if(instance.get(null)!=null)throw new AssertionError("fixture unexpectedly installed a controller");
        var cells=GhastPlacementTest.class.getDeclaredField("cells");cells.setAccessible(true);
        @SuppressWarnings("unchecked")var blocks=(Map<BlockPos,BlockState>)cells.get(null);
        for(boolean predicted:new boolean[]{false,true}){
            blocks.clear();var p=new BlockPos(-79038,239,-37829);var wanted=Blocks.STONE.defaultBlockState();if(predicted)blocks.put(p,wanted);
            var builder=constructor.newInstance();var journal=new GhastBuildJournal(Files.createTempDirectory("retry-control-test-"));
            var printer=new GhastPrinter();
            set(builder,"journal",journal);set(builder,"plan",memory.allocateInstance(GhastProjectionPlan.class));set(builder,"printer",printer);
            set(builder,"retryingLayer",true);set(builder,"continuous",true);set(builder,"layer",240);set(builder,"current",new LinkedHashMap<>(Map.of(p,wanted)));
            @SuppressWarnings("unchecked")var targets=(NavigableMap<Integer,Map<BlockPos,BlockState>>)get(builder,"targets");targets.put(239,new LinkedHashMap<>(Map.of(p,wanted)));
            @SuppressWarnings("unchecked")var work=(Map<BlockPos,GhastWorkMaterials.Requirement>)get(builder,"workMaterials");work.put(p,GhastWorkMaterials.observe(Blocks.AIR.defaultBlockState(),new Item[]{Items.STONE}));
            var machine=(GhastBuildMachine)get(builder,"machine");
            for(var state:List.of(GhastBuildMachine.State.SCAN,GhastBuildMachine.State.BACK,GhastBuildMachine.State.PREFLIGHT,GhastBuildMachine.State.CHOOSE,GhastBuildMachine.State.ARM,GhastBuildMachine.State.FLY))machine.move(state,false,"captured retry",java.time.Instant.now(),System.nanoTime());
            next.invoke(builder);journal.flush();if(!journal.failure().isEmpty())throw new AssertionError(journal.failure());
            var expected=predicted?GhastBuildMachine.State.CONFIRM:GhastBuildMachine.State.CHOOSE;
            if(machine.state()!=expected || printer.pauses!=1)throw new AssertionError("Expected paused printer and "+expected+", actual "+machine.state());
            if(!((Map<?,?>)get(builder,"current")).containsKey(p) || ((GhastDeferredWork)get(builder,"deferred")).failures()!=0 || get(builder,"supply")!=null)
                throw new AssertionError("no material or pending server echo discarded work or created a replacement order");
        }
        System.out.println("Passed actual compiled builder: fly retry without material chooses before refill; predicted placement awaits server echo; work/order guards preserved");
    }
}
''')
# Only the printer side effect is replaced. The controller and state machine are actual compiled code.
printer = work / 'GhastPrinter.java'
printer.write_text('package dev.cloudflight.building; public final class GhastPrinter { public int pauses; public void pause(){pauses++;} }\n')
subprocess.run([str(java / 'javac'), '--release', '25', '-cp', classpath, '-d', str(classes), str(root / 'src/test/java/dev/cloudflight/GhastPlacementTest.java')], check=True)
runtime = str(classes) + ':' + classpath
subprocess.run([str(java / 'javac'), '--release', '25', '-cp', runtime, '-d', str(classes), str(printer), str(source)], check=True)
subprocess.run([str(java / 'java'), '-Djava.awt.headless=true', '-cp', runtime, 'dev.cloudflight.GhastRetryControlTest'], check=True)
