package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class NativeBackendTest {
    public static void main(String[] args)throws Exception{
        check(!dev.cloudflight.compat.PrinterCapabilities.supported() && dev.cloudflight.compat.PrinterCapabilities.buildingSupported(),"wrong 26.2 capability");
        try{Class.forName("me.aleksilassila.litematica.printer.printer.ActionManager");throw new AssertionError("EMT leaked into 26.2");}catch(ClassNotFoundException expected){}
        BackendTestFixture.start();
        fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.setOptionListValue(fi.dy.masa.litematica.util.EasyPlaceProtocol.NONE);
        var sim=new BuildSimEngine("native26.2",1,1000);
        var pos=new BlockPos(0,64,0);blueprint.put(pos,Blocks.STONE.defaultBlockState());blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
        sim.inventory.stock(0,new ItemStack(Items.STONE,16));sim.park(64);
        check(!sim.run.printer.usesEmt() && GhastBuilder.permits(),"26.2 did not enable native builder");
        sim.run.tick();check(sim.run.cells.placeAttempts.getOrDefault(pos,0)==1,"26.2 native executor did not dispatch");sim.run.printer.close();

        fi.dy.masa.litematica.config.Configs.Generic.EASY_PLACE_PROTOCOL.setOptionListValue(fi.dy.masa.litematica.util.EasyPlaceProtocol.V3);
        sim=new BuildSimEngine("native26.2_cruise",1,1000);sim.minDelay=sim.maxDelay=0;
        var chest=Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.EAST);
        var stack=new ItemStack(Items.CHEST,16);blueprint.put(pos,chest);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
        sim.inventory.stock(0,stack);BackendTestFixture.cruise(sim,64);
        rider.setYRot(17);rider.setXRot(-9);rider.setYHeadRot(22);var velocity=ghast.getDeltaMovement();
        var aim=GhastNativePlacement.click(rider,rider.getEyePosition(),pos,chest,(BlockItem)stack.getItem(),stack);
        check(aim!=null && aim.yaw()!=17 && GhastBuilder.contains(pos) && !sim.run.usesAirProtocol(pos,chest),"invalid native directional cruise fixture");
        var packets=new ArrayList<Packet<?>>();
        packetProbe=packet->{if(packet instanceof ServerboundMovePlayerPacket.Rot || packet instanceof ServerboundUseItemOnPacket)packets.add(packet);};
        try{sim.run.executor.tick();}finally{packetProbe=null;}
        check(packets.size()==3 && packets.get(1) instanceof ServerboundUseItemOnPacket,"26.2 native rotation did not bracket the click");
        BackendTestFixture.rotation(packets.getFirst(),aim.yaw(),aim.pitch());BackendTestFixture.rotation(packets.getLast(),17,-9);
        sim.drain();check(sim.serverState(pos)==chest && rider.getYRot()==17 && rider.getXRot()==-9 && rider.getYHeadRot()==22 && ghast.getDeltaMovement().equals(velocity),
            "26.2 directional cruise placement or restoration failed");
        sim.run.printer.close();System.out.println("NATIVE_ATOMIC_LOOK_OK packets="+packets.size());
    }
}
