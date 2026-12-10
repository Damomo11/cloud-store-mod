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
                return "net/minecraft/world/item/BlockItem".equals(type)?apply(bytes):null;
            }
        });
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
