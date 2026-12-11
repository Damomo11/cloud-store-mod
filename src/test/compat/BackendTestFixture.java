package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.world.ChunkManagerSchematic;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

final class BackendTestFixture {
    static void start()throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();net.minecraft.core.registries.BuiltInRegistries.bootStrap();
        boot();set(mc,"gameDirectory",new java.io.File("."));set(mc.gameMode,"minecraft",mc);
        set(DataManager.getInstance(),"schematicPlacementManager",manager);
        var chunks=allocate(ChunkManagerSchematic.class);set(chunks,"loadedChunks",new java.util.concurrent.ConcurrentHashMap<>());
        set(projection,"chunkManagerSchematic",chunks);
    }
    static void cruise(BuildSimEngine sim,int layer){
        sim.park(layer);sim.run.motion.workY=ghast.getY();sim.run.transition("cruise","moving regression fixture");
        ghast.setDeltaMovement(.20,0,0);
        check(GhastBuilder.permits(),"cruise fixture cannot print");
    }
    static void rotation(Packet<?> packet,float yaw,float pitch){
        check(packet instanceof ServerboundMovePlayerPacket.Rot rot && rot.getYRot(0)==yaw && rot.getXRot(0)==pitch,
            "wrong rotation packet: expected "+yaw+", "+pitch+" got "+packet);
    }
}
