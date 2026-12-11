package dev.cloudflight.building;

import static dev.cloudflight.building.SimClient.*;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.world.ChunkManagerSchematic;

final class BackendTestFixture {
    static void start()throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();net.minecraft.core.registries.BuiltInRegistries.bootStrap();
        boot();set(mc,"gameDirectory",new java.io.File("."));set(DataManager.getInstance(),"schematicPlacementManager",manager);
        var chunks=allocate(ChunkManagerSchematic.class);set(chunks,"loadedChunks",new java.util.concurrent.ConcurrentHashMap<>());
        set(projection,"chunkManagerSchematic",chunks);
    }
}
