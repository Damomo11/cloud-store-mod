package fi.dy.masa.litematica.world;

import dev.cloudflight.building.SimClient;

public final class SchematicWorldHandler {
    public static final SchematicWorldHandler INSTANCE=new SchematicWorldHandler();
    public static WorldSchematic getSchematicWorld(){return SimClient.projection;}
    public net.minecraft.core.RegistryAccess getRegistryManager(){return SimClient.World.registryAccess();}
}
