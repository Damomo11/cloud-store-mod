package dev.cloudflight;

import dev.cloudflight.building.GhastFlight;
import java.lang.invoke.MethodHandles;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.phys.*;
import org.objectweb.asm.*;

/** Production swept-volume checks; only the world's collision/loaded answers are isolated. */
public final class GhastFlightClearanceTest {
    private static List<AABB> obstacles=List.of();
    private static boolean loaded=true;
    private static int queries;
    public static boolean loaded(){return loaded;}
    public static boolean empty(AABB box){queries++;return obstacles.stream().noneMatch(box::intersects);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void set(Object owner,Class<?> type,String name,Object value)throws Exception{
        while(type!=null)try{var f=type.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);return;}catch(NoSuchFieldException e){type=type.getSuperclass();}
        throw new NoSuchFieldException(name);
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var access=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");access.setAccessible(true);var memory=(sun.misc.Unsafe)access.get(null);
        var writer=new ClassWriter(0);String owner="dev/cloudflight/GhastFlightClearanceWorld";
        writer.visit(Opcodes.V21,Opcodes.ACC_PUBLIC|Opcodes.ACC_SUPER,owner,null,"net/minecraft/client/multiplayer/ClientLevel",null);
        var collision=writer.visitMethod(Opcodes.ACC_PUBLIC,"noCollision","(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z",null,null);
        collision.visitCode();collision.visitVarInsn(Opcodes.ALOAD,2);collision.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastFlightClearanceTest","empty","(Lnet/minecraft/world/phys/AABB;)Z",false);
        collision.visitInsn(Opcodes.IRETURN);collision.visitMaxs(1,3);collision.visitEnd();
        var chunks=writer.visitMethod(Opcodes.ACC_PUBLIC,"hasChunksAt","(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Z",null,null);
        chunks.visitCode();chunks.visitMethodInsn(Opcodes.INVOKESTATIC,"dev/cloudflight/GhastFlightClearanceTest","loaded","()Z",false);chunks.visitInsn(Opcodes.IRETURN);chunks.visitMaxs(1,3);chunks.visitEnd();writer.visitEnd();
        var previous=Minecraft.getInstance();var client=(Minecraft)memory.allocateInstance(Minecraft.class);
        client.level=(net.minecraft.client.multiplayer.ClientLevel)memory.allocateInstance(MethodHandles.lookup().defineClass(writer.toByteArray()));
        client.player=(LocalPlayer)memory.allocateInstance(LocalPlayer.class);
        client.player.setBoundingBox(new AABB(-.3,.8,-.3,.3,2.6,.3));
        var mount=(HappyGhast)memory.allocateInstance(HappyGhast.class);set(mount,HappyGhast.class,"position",Vec3.ZERO);
        mount.setBoundingBox(new AABB(-.7,0,-.7,.7,1.4,.7));
        set(null,Minecraft.class,"instance",client);
        try{
            var flight=new GhastFlight();var end=new Vec3(0,0,10);set(flight,GhastFlight.class,"goal",end);
            var checkRoute=GhastFlight.class.getDeclaredMethod("checkRoute",HappyGhast.class);checkRoute.setAccessible(true);
            var wide=GhastFlight.class.getDeclaredField("wideRoute");wide.setAccessible(true);
            var corner=GhastFlight.class.getDeclaredMethod("turnRoom",HappyGhast.class,Vec3.class,Vec3.class,double.class);corner.setAccessible(true);
            check((double)corner.invoke(flight,mount,Vec3.ZERO,end,5)==5,"an open bend lost its fast turning room");
            obstacles=List.of(new AABB(-2,-1,-2,-1,5,12),new AABB(1,-1,-2,2,5,12));
            check((double)corner.invoke(flight,mount,Vec3.ZERO,end,5)==.25,"narrow bend ignored the mount width");
            check(flight.clearPath(mount,Vec3.ZERO,end),"a two-block corridor lost its original narrow route");
            checkRoute.invoke(flight,mount);check(!wide.getBoolean(flight),"fast tracking was enabled without its additional lateral clearance");
            obstacles=List.of(new AABB(-3,-1,-2,-1.6,5,12),new AABB(1.6,-1,-2,3,5,12));
            checkRoute.invoke(flight,mount);check(wide.getBoolean(flight),"an open checked corridor retained the narrow tracking limit");
            obstacles=List.of(new AABB(-.5,2.8,4,.5,3.1,6));
            check((double)corner.invoke(flight,mount,Vec3.ZERO,end,5)==0,"the fast corner clipped the rider's head");
            checkRoute.invoke(flight,mount);check(!wide.getBoolean(flight)&&!flight.clearPath(mount,Vec3.ZERO,end),"standing rider headroom was omitted from the faster sweep");
            var entry=GhastFlight.class.getDeclaredMethod("clearEntry",HappyGhast.class,Vec3.class);entry.setAccessible(true);
            var exit=new Vec3(-1,0,0);
            obstacles=List.of(new AABB(.8,-1,-2,2,5,2));
            check(!flight.clearPath(mount,Vec3.ZERO,exit)&&(boolean)entry.invoke(flight,mount,exit),"physically clear exit beside a wall was rejected");
            obstacles=List.of(new AABB(-.8,1.9,-.2,-.6,3,.2));
            check(!(boolean)entry.invoke(flight,mount,exit),"entry sweep clipped the standing rider");
            obstacles=List.of();loaded=false;queries=0;
            check((double)corner.invoke(flight,mount,Vec3.ZERO,end,5)==0 && queries==0,"an unloaded bend permitted a fast turn");
            check(!(boolean)entry.invoke(flight,mount,exit)&&queries==0,"entry sweep entered an unloaded chunk");
            checkRoute.invoke(flight,mount);check(!wide.getBoolean(flight)&&!flight.pathLoaded()&&queries==0,"unloaded space was accepted as fast clearance");
            loaded=true;obstacles=List.of();set(client.player,LocalPlayer.class,"vehicle",mount);
            var forward=new net.minecraft.world.entity.player.Input(true,false,false,false,false,false,false);
            set(flight,GhastFlight.class,"lastCommand",forward);flight.route(List.of(end,end.add(0,0,10)));
            var advance=GhastFlight.class.getDeclaredMethod("nextWaypoint");advance.setAccessible(true);
            var command=GhastFlight.class.getDeclaredField("lastCommand");command.setAccessible(true);
            check((boolean)advance.invoke(flight) && command.get(flight)==forward && flight.goal().equals(end.add(0,0,10)),
                "switching an intermediate waypoint released the riding input");
        }finally{set(null,Minecraft.class,"instance",previous);}
        System.out.println("Passed production fast-route clearance: wide sweep, retained two-block corridor, standing rider headroom and unloaded chunks");
    }
}
