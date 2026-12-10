package dev.cloudflight.building;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.nio.file.Files;
import net.minecraft.client.Minecraft;

public final class BuildProtocolCapabilityTest {
    public static void main(String[] args)throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
        var unsafe=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");unsafe.setAccessible(true);
        var client=(Minecraft)((sun.misc.Unsafe)unsafe.get(null)).allocateInstance(Minecraft.class);
        var instance=Minecraft.class.getDeclaredField("instance");instance.setAccessible(true);instance.set(null,client);
        var directory=Minecraft.class.getDeclaredField("gameDirectory");directory.setAccessible(true);directory.set(client,Files.createTempDirectory("build-protocol-").toFile());
        var option=Configs.Generic.EASY_PLACE_PROTOCOL;option.setOptionListValue(EasyPlaceProtocol.V3);
        for(boolean advertised:new boolean[]{false,true,false}){
            DataManager.setHasServuxServer(advertised);
            if(GhastPlacement.serverSupportsV3()!=advertised || option.getOptionListValue()!=EasyPlaceProtocol.V3)throw new AssertionError("local override substituted for server negotiation");
        }
        System.out.println("Passed negotiated V3 capability independent of forced client option");
    }
}
