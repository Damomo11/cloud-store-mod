package dev.cloudflight.building;

import java.lang.instrument.*;
import java.security.ProtectionDomain;
import java.util.Arrays;
import org.objectweb.asm.*;

/** Apply only the production accessor to the isolated headless classpath, without starting Fabric. */
public final class SimBlockItemAccessor {
    public static void premain(String args,Instrumentation instrumentation){
        instrumentation.addTransformer(new ClassFileTransformer(){
            @Override public byte[] transform(ClassLoader loader,String type,Class<?> redef,ProtectionDomain domain,byte[] bytes){
                if("fi/dy/masa/litematica/world/WorldSchematic".equals(type) && Boolean.getBoolean("sim.realProjection"))return worldUpdates(loader,bytes);
                return "net/minecraft/world/item/BlockItem".equals(type)?apply(bytes):null;
            }
        });
    }
    private static byte[] worldUpdates(ClassLoader loader,byte[] bytes){
        String modern="fi/dy/masa/litematica/util/invoker/IWorldUpdateSuppressor";
        String suppressor=loader.getResource(modern+".class")!=null?modern:"fi/dy/masa/litematica/util/IWorldUpdateSuppressor";
        var writer=new ClassWriter(0);
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9,writer){
            public void visit(int version,int flags,String type,String signature,String parent,String[] interfaces){
                var next=Arrays.copyOf(interfaces,interfaces.length+1);
                next[interfaces.length]=suppressor;
                super.visit(version,flags,type,signature,parent,next);
            }
            public void visitEnd(){
                var getter=visitMethod(Opcodes.ACC_PUBLIC,"litematica_getShouldPreventBlockUpdates","()Z",null,null);
                getter.visitCode();getter.visitInsn(Opcodes.ICONST_1);getter.visitInsn(Opcodes.IRETURN);getter.visitMaxs(1,1);getter.visitEnd();
                var setter=visitMethod(Opcodes.ACC_PUBLIC,"litematica_setShouldPreventBlockUpdates","(Z)V",null,null);
                setter.visitCode();setter.visitInsn(Opcodes.RETURN);setter.visitMaxs(0,2);setter.visitEnd();super.visitEnd();
            }
        },0);
        return writer.toByteArray();
    }
    private static byte[] apply(byte[] bytes){
        String name="net/minecraft/world/item/BlockItem",access="dev/cloudflight/mixin/NativePrinterBlockItemAccessor";
        var reader=new ClassReader(bytes);var writer=new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9,writer){
            public void visit(int version,int flags,String type,String signature,String parent,String[] interfaces){
                var next=Arrays.copyOf(interfaces,interfaces.length+1);next[interfaces.length]=access;
                super.visit(version,flags,type,signature,parent,next);
            }
            public void visitEnd(){
                String desc="(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/level/block/state/BlockState;";
                var method=visitMethod(Opcodes.ACC_PUBLIC,"flightConsole$placementState",desc,null,null);
                method.visitCode();method.visitVarInsn(Opcodes.ALOAD,0);method.visitVarInsn(Opcodes.ALOAD,1);
                method.visitMethodInsn(Opcodes.INVOKEVIRTUAL,name,"getPlacementState",desc,false);
                method.visitInsn(Opcodes.ARETURN);method.visitMaxs(2,2);method.visitEnd();super.visitEnd();
            }
        },0);
        return writer.toByteArray();
    }
}
