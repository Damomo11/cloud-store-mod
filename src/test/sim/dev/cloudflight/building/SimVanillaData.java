package dev.cloudflight.building;

import net.minecraft.SharedConstants;
import net.minecraft.commands.Commands;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.WorldDataConfiguration;

public final class SimVanillaData {
    public static RegistryAccess load(){
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var packs=new WorldLoader.PackConfig(ServerPacksSource.createVanillaTrustedRepository(),WorldDataConfiguration.DEFAULT,false,false);
        var config=new WorldLoader.InitConfig(packs,Commands.CommandSelection.DEDICATED,PermissionSet.NO_PERMISSIONS);
        return WorldLoader.load(config,context->new WorldLoader.DataLoadOutput<>(null,context.datapackDimensions()),
            (resources,reloaded,layers,unused)->{resources.close();return layers.compositeAccess();},Runnable::run,Runnable::run).join();
    }
}
