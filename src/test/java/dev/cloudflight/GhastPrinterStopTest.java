package dev.cloudflight;

import dev.cloudflight.building.GhastBuilder;
import dev.cloudflight.building.GhastPrinter;
import fi.dy.masa.litematica.render.schematic.ChunkCacheSchematic;
import fi.dy.masa.litematica.world.WorldSchematic;
import java.lang.invoke.MethodHandles;
import java.util.*;
import me.aleksilassila.litematica.printer.config.Configs;
import me.aleksilassila.litematica.printer.printer.SchematicBlockContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.objectweb.asm.*;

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
    private static final List<BlockPos> meshReads=new ArrayList<>();
    public static BlockState meshAt(BlockPos pos){meshReads.add(pos.immutable());return Blocks.AIR.defaultBlockState();}
    public static BlockState dirtAt(BlockPos pos){return Blocks.DIRT.defaultBlockState();}
    private static <T> T blockReader(sun.misc.Unsafe memory,Class<T> parent,String reader)throws Exception{
        var w=new ClassWriter(0);String owner="dev/cloudflight/BatchReader"+parent.getSimpleName();
        w.visit(Opcodes.V21,Opcodes.ACC_PUBLIC|Opcodes.ACC_SUPER,owner,null,Type.getInternalName(parent),null);
        String signature="(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;";
        var m=w.visitMethod(Opcodes.ACC_PUBLIC,"getBlockState",signature,null,null);m.visitCode();m.visitVarInsn(Opcodes.ALOAD,1);
        m.visitMethodInsn(Opcodes.INVOKESTATIC,Type.getInternalName(GhastPrinterStopTest.class),reader,signature,false);
        m.visitInsn(Opcodes.ARETURN);m.visitMaxs(1,2);m.visitEnd();w.visitEnd();
        return parent.cast(memory.allocateInstance(MethodHandles.lookup().defineClass(w.toByteArray())));
    }
    private static void projectionMask(sun.misc.Unsafe memory)throws Exception{
        var builder=GhastBuilder.class;
        var run=memory.allocateInstance(builder);var instance=builder.getDeclaredField("instance");
        var running=builder.getDeclaredField("running");var mask=builder.getDeclaredField("visibleBatch");
        for(var field:List.of(instance,running,mask))field.setAccessible(true);
        var old=instance.get(null);boolean active=running.getBoolean(null);
        var first=new BlockPos(-79018,144,-37715);var second=first.east();var dirt=Blocks.DIRT.defaultBlockState();
        var real=blockReader(memory,ClientLevel.class,"dirtAt");var source=blockReader(memory,WorldSchematic.class,"dirtAt");
        try{
            instance.set(null,run);running.setBoolean(null,true);
            var type=Class.forName("fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo");
            var method=Arrays.stream(type.getDeclaredMethods()).filter(m->m.getName().equals("renderBlocksAndOverlay")).findFirst().orElseThrow();
            method.setAccessible(true);
            var mesh=memory.allocateInstance(type);var cache=blockReader(memory,ChunkCacheSchematic.class,"meshAt");
            for(String key:List.of("schematicWorldView","clientWorldView")){var f=type.getDeclaredField(key);f.setAccessible(true);f.set(mesh,cache);}
            for(var selected:List.of(Map.of(first,dirt),Map.<BlockPos,BlockState>of(),Map.of(second,dirt))){
                mask.set(run,selected);meshReads.clear();
                for(var pos:List.of(second,first)){
                    var args=new Object[method.getParameterCount()];args[2]=pos;method.invoke(mesh,args);
                    var target=new SchematicBlockContext(null,real,source,pos);
                    var expected=selected.getOrDefault(pos,Blocks.AIR.defaultBlockState());
                    if(!target.requiredState.equals(expected))throw new AssertionError("native printer target leaked outside its batch at "+pos);
                    if(!target.currentState.equals(dirt)||!target.schematic.getBlockState(pos).equals(dirt))throw new AssertionError("batch filtering changed physical or support state");
                    if(dev.cloudflight.BuildTarget.MINECRAFT.equals("26.3")){
                        var api=Class.forName("me.aleksilassila.litematica.printer.compat26_3.PrinterAccess");
                        if(!api.getMethod("desired",BlockPos.class).invoke(null,pos).equals(expected))throw new AssertionError("native desired state ignored the batch");
                    }
                }
                if(!Set.copyOf(meshReads).equals(selected.keySet()))throw new AssertionError("native mesh read outside the current batch: "+meshReads);
            }
            running.setBoolean(null,false);
            if(!GhastBuilder.visibleInProjection(first) || !new SchematicBlockContext(null,real,source,first).requiredState.equals(dirt))throw new AssertionError("stopped printer kept its batch");
            System.out.println("BATCH_PROJECTION_OK same-layer identical dirt across batch A, empty handoff, batch B, and original projection after stop");
        }finally{running.setBoolean(null,active);instance.set(null,old);}
    }
}
