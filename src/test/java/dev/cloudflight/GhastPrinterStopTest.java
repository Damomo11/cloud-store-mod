package dev.cloudflight;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastPrinter;
import java.util.*;
import me.aleksilassila.litematica.printer.config.Configs;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/** Inject a settings-restore failure after the old work switch has been restored to true. */
public final class GhastPrinterStopTest {
    private static void field(Object owner,String name,Object value)throws Exception{
        var f=GhastPrinter.class.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        Class.forName("me.aleksilassila.litematica.printer.config.Configs");
        var f=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);
        var memory=(sun.misc.Unsafe)f.get(null);
        projectionMask(memory);
        var printer=(GhastPrinter)memory.allocateInstance(GhastPrinter.class);
        if(Arrays.stream(GhastPrinter.class.getDeclaredFields()).anyMatch(value->value.getName().equals("gate")))field(printer,"gate",Map.of());
        field(printer,"booleans",Map.of(Configs.Core.WORK_SWITCH,true));
        field(printer,"options",new LinkedHashMap<>(){
            @Override public void forEach(java.util.function.BiConsumer action){throw new IllegalStateException("injected restore failure");}
        });
        field(printer,"integers",Map.of());Configs.Core.WORK_SWITCH.setBooleanValue(true);
        try{printer.close();throw new AssertionError("restore failure was swallowed");}
        catch(IllegalStateException expected){if(!expected.getMessage().equals("injected restore failure"))throw expected;}
        if(Configs.Core.WORK_SWITCH.getBooleanValue())throw new AssertionError("printer stayed active after settings restore failed");
        printer.close();
        if(Configs.Core.WORK_SWITCH.getBooleanValue())throw new AssertionError("repeated stop restarted printer");
        System.out.println("Passed injected restore failure: original exception preserved, printer disabled, repeated stop safe");
    }
    private static void projectionMask(sun.misc.Unsafe memory)throws Exception{
        var builder=GhastBuilder.class;
        var run=memory.allocateInstance(builder);var instance=builder.getDeclaredField("instance");
        var running=builder.getDeclaredField("running");var mask=builder.getDeclaredField("visibleBatch");
        for(var field:List.of(instance,running,mask))field.setAccessible(true);
        var old=instance.get(null);boolean active=running.getBoolean(null);
        var allowed=net.minecraft.core.BlockPos.ZERO;var hidden=allowed.east();
        try{
            mask.set(run,Map.of(allowed,net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()));
            instance.set(null,run);running.setBoolean(null,true);
            var type=Class.forName("fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo");
            var method=Arrays.stream(type.getDeclaredMethods()).filter(m->m.getName().equals("renderBlocksAndOverlay")).findFirst().orElseThrow();
            method.setAccessible(true);
            var args=new Object[method.getParameterCount()];args[2]=hidden;
            // No world, buffers or graphics context. A hidden cell must return before using any of them.
            method.invoke(memory.allocateInstance(type),args);
            if(!GhastBuilder.visibleInProjection(allowed))throw new AssertionError("active work was hidden");
            running.setBoolean(null,false);
            if(!GhastBuilder.visibleInProjection(hidden))throw new AssertionError("stopped printer kept its render mask");
        }finally{running.setBoolean(null,active);instance.set(null,old);}
    }
}
