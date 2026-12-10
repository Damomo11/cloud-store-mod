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
    private static Class<?> noOpOverride(Class<?> parent,String method,String descriptor)throws IllegalAccessException{
        var writer=new ClassWriter(0);
        writer.visit(Opcodes.V21,Opcodes.ACC_PUBLIC,"dev/cloudflight/ExitTest"+parent.getSimpleName(),null,org.objectweb.asm.Type.getInternalName(parent),null);
        var m=writer.visitMethod(Opcodes.ACC_PUBLIC,method,descriptor,null,null);m.visitCode();m.visitInsn(Opcodes.RETURN);m.visitMaxs(0,2);m.visitEnd();
        writer.visitEnd();return MethodHandles.lookup().defineClass(writer.toByteArray());
    }
    public static boolean loaded(){return loaded;}
    public static boolean empty(AABB box){queries++;return obstacles.stream().noneMatch(box::intersects);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void set(Object owner,Class<?> type,String name,Object value)throws Exception{
        while(type!=null)try{var f=type.getDeclaredField(name);f.setAccessible(true);f.set(owner,value);return;}catch(NoSuchFieldException e){type=type.getSuperclass();}
        throw new NoSuchFieldException(name);
    }
    private static int flyExit(GhastFlight flight,Minecraft client,HappyGhast mount,List<Vec3> path,int delay)throws Exception{
        var position=mount.position();var velocity=mount.getDeltaMovement();var stand=path.getLast();
        var inputs=new ArrayDeque<net.minecraft.world.entity.player.Input>();
        for(int i=0;i<delay;i++)inputs.addLast(net.minecraft.world.entity.player.Input.EMPTY);
        flight.route(path);
        for(int tick=1;tick<=240;tick++){
            boolean arrived;
            try{arrived=flight.glide(mount,.34,stand.equals(flight.goal()));}
            catch(RuntimeException e){throw new AssertionError("Y149 motor rejected at tick "+tick+" delay="+delay+" goal="+flight.goal()+" position="+position+" velocity="+velocity+" path="+path,e);}
            if(arrived){
                check(position.distanceTo(stand)<.2,"motor reported arrival outside the interaction stand");
                return tick;
            }
            inputs.addLast(client.player.input.keyPresses);var keys=inputs.removeFirst();
            int forward=(keys.forward()?1:0)-(keys.backward()?1:0);
            double x=((keys.left()?1:0)-(keys.right()?1:0))*(forward==0?1:Math.sqrt(.5)),z=forward<0?-.5:forward;
            double yaw=Math.toRadians(mount.getYRot());
            var inertia=new Vec3(Math.abs(velocity.x)<.003?0:velocity.x,0,Math.abs(velocity.z)<.003?0:velocity.z);
            var motion=inertia.add(new Vec3(x*Math.cos(yaw)-z*Math.sin(yaw),0,z*Math.cos(yaw)+x*Math.sin(yaw)).scale(.03348227));
            position=position.add(motion);velocity=motion.scale(.91);
            set(mount,HappyGhast.class,"position",position);set(mount,HappyGhast.class,"deltaMovement",velocity);
            mount.setBoundingBox(mount.getBoundingBox().move(motion));client.player.setBoundingBox(client.player.getBoundingBox().move(motion));
            check(empty(mount.getBoundingBox()) && empty(client.player.getBoundingBox()),"accepted Y149 movement clipped the wall: tick="+tick+" delay="+delay+" position="+position);
        }
        throw new AssertionError("actual motor did not reach the Y149 interaction stand, delay="+delay);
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
        client.player=(LocalPlayer)memory.allocateInstance(noOpOverride(LocalPlayer.class,"setShiftKeyDown","(Z)V"));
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
            // Y149, actual mounted dimensions and the server-confirmed north/east andesite wall next to the rider.
            var origin=new Vec3(-79020.89085264779,150.2320576047552,-37764.55000001192);
            var wallPos=new net.minecraft.core.BlockPos(-79022,149,-37766);
            var wall=net.minecraft.world.level.block.Blocks.ANDESITE_WALL.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.NORTH_WALL,net.minecraft.world.level.block.state.properties.WallSide.LOW)
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.EAST_WALL,net.minecraft.world.level.block.state.properties.WallSide.LOW);
            obstacles=wall.getCollisionShape(client.level,wallPos).toAabbs().stream().map(box->box.move(wallPos)).toList();
            double half=1.4f/2;set(mount,HappyGhast.class,"position",origin);
            mount.setYRot(-137.5434f);set(mount,HappyGhast.class,"deltaMovement",Vec3.ZERO);flight.fixedCamera(true);
            mount.setBoundingBox(new AABB(-half,0,-half,half,1.4f,half).move(origin));
            client.player.setBoundingBox(new AABB(.10164,.8,-.73898,.70164,2.6,-.13898).move(origin));
            var oldExit=new Vec3(-79023,150.3,-37764.5);
            check(!(boolean)entry.invoke(flight,mount,oldExit),"planner accepted the first step rejected 58 times beside the Y149 wall");
            var alternate=origin.add(-1,0,1);
            check((boolean)entry.invoke(flight,mount,alternate),"a clear diagonal departure from the same Y149 stand was lost");
            var search=new dev.cloudflight.building.GhastHorizontalRoute.Search(origin,origin.add(-4,0,-6),new AABB(origin.add(-12,-1,-12),origin.add(12,1,12)),2);
            for(int tick=0;tick<105&&!search.done();tick++)search.tick((a,b)->flight.clearPath(mount,a,b),p->p.distanceTo(origin.add(-4,0,-6))<=2,(a,b)->{
                try{return (boolean)entry.invoke(flight,mount,b);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
            });
            check(search.outcome()==dev.cloudflight.building.GhastHorizontalRoute.Outcome.FOUND &&
                (flight.clearPath(mount,origin,search.result().getFirst()) || (boolean)entry.invoke(flight,mount,search.result().getFirst())),
                "no executable exit to the original Y149 work remained");
            // Feed the actual planner output into the production motor, including its independent collision probe.
            var options=(net.minecraft.client.Options)memory.allocateInstance(net.minecraft.client.Options.class);
            set(client,Minecraft.class,"options",options);
            for(var name:List.of("keyUp","keyDown","keyLeft","keyRight","keyJump","keyShift"))
                set(options,net.minecraft.client.Options.class,name,memory.allocateInstance(net.minecraft.client.KeyMapping.class));
            var listener=net.minecraft.client.multiplayer.ClientPacketListener.class;
            set(client.player,LocalPlayer.class,"connection",memory.allocateInstance(noOpOverride(listener,"send","(Lnet/minecraft/network/protocol/Packet;)V")));
            client.player.input=new net.minecraft.client.player.ClientInput();set(client.player,LocalPlayer.class,"vehicle",mount);
            var bodyBox=mount.getBoundingBox();var riderBox=client.player.getBoundingBox();
            for(int delay=0;delay<=3;delay++){
                set(mount,HappyGhast.class,"position",origin);set(mount,HappyGhast.class,"deltaMovement",Vec3.ZERO);
                mount.setBoundingBox(bodyBox);client.player.setBoundingBox(riderBox);
                int ticks=flyExit(flight,client,mount,search.result(),delay);
                System.out.println("Y149_ROUTE_FLIGHT_OK ticks="+ticks+" delay="+delay+" points="+search.result().size());
            }
            set(flight,GhastFlight.class,"goal",end);
            set(mount,HappyGhast.class,"position",Vec3.ZERO);mount.setBoundingBox(new AABB(-.7,0,-.7,.7,1.4,.7));
            client.player.setBoundingBox(new AABB(-.3,.8,-.3,.3,2.6,.3));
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
