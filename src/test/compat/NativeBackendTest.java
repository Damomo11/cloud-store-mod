package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;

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
    }
}
