package dev.cloudflight.building;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.nio.file.Files;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;

public final class BuildProtocolCapabilityTest {
    public static void main(String[] args)throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        var unsafe=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");unsafe.setAccessible(true);
        var memory=(sun.misc.Unsafe)unsafe.get(null);var client=(Minecraft)memory.allocateInstance(Minecraft.class);
        var instance=Minecraft.class.getDeclaredField("instance");instance.setAccessible(true);instance.set(null,client);
        var directory=Minecraft.class.getDeclaredField("gameDirectory");directory.setAccessible(true);directory.set(client,Files.createTempDirectory("build-protocol-").toFile());
        var printer=(GhastPrinter)memory.allocateInstance(GhastPrinter.class);
        var option=Configs.Generic.EASY_PLACE_PROTOCOL;
        for(boolean advertised:new boolean[]{false,true})for(var protocol:EasyPlaceProtocol.values()){
            DataManager.setHasServuxServer(advertised);
            option.setOptionListValue(protocol);
            if(printer.continuous()!=(protocol==EasyPlaceProtocol.AUTO || protocol==EasyPlaceProtocol.V3)
                    || option.getOptionListValue()!=protocol)throw new AssertionError("client protocol="+protocol+", Servux="+advertised);
        }
        var pos=new BlockPos(-79078,146,-37763);
        var stairs=Blocks.COBBLESTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST).setValue(StairBlock.HALF,Half.TOP);
        var hit=BuildProtocol.hit(pos,stairs);
        if(!hit.getLocation().equals(Vec3.atLowerCornerOf(pos).add(12,0,0)) || hit.getDirection()!=Direction.DOWN
                || !pos.equals(hit.getBlockPos()) || hit.isInside())throw new AssertionError("#370 V3 hit: "+hit);
        for(var block:new Block[]{Blocks.STONE,Blocks.OAK_LOG,Blocks.ANDESITE_WALL,Blocks.STONE_SLAB})
            if(BuildProtocol.face(block.defaultBlockState())!=Direction.DOWN)throw new AssertionError(block);
        if(BuildProtocol.face(Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF,Half.BOTTOM))!=Direction.UP
                || BuildProtocol.face(Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF,Half.TOP))!=Direction.DOWN
                || BuildProtocol.face(Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.NORTH))!=Direction.SOUTH
                || BuildProtocol.face(Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING,Direction.WEST))!=Direction.WEST)throw new AssertionError("side-specific V3 hit");
        System.out.println("Passed #370 V3 packet golden and client capability matrix with/without Servux");
    }
}
