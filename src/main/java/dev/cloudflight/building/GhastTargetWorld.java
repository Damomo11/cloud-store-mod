package dev.cloudflight.building;

import fi.dy.masa.litematica.render.IWorldSchematicRenderer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.util.PasteLayerBehavior;
import fi.dy.masa.litematica.util.ReplaceBehavior;
import fi.dy.masa.litematica.util.SchematicPlacingUtils;
import fi.dy.masa.litematica.world.WorldSchematic;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.level.ChunkPos;

/** Selected placement data for planning and printing, independent of the shared display cache. */
public final class GhastTargetWorld {
    private final SchematicPlacement placement;
    private final WorldSchematic world;
    private final Set<Long> loaded=new HashSet<>();
    public GhastTargetWorld(Minecraft mc,SchematicPlacement placement) {
        this.placement=placement;
        var renderer=(IWorldSchematicRenderer)Proxy.newProxyInstance(IWorldSchematicRenderer.class.getClassLoader(),
            new Class<?>[]{IWorldSchematicRenderer.class},(proxy,method,args)->{
                return switch(method.getName()) {
                    case "getProfiler" -> InactiveProfiler.INSTANCE;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy==args[0];
                    case "toString" -> "TSL building target data";
                    default -> method.getReturnType()==boolean.class?false:method.getReturnType()==String.class?"":null;
                };
            });
        world=new WorldSchematic(mc.level.getLevelData(),mc.level.registryAccess(),mc.level.dimensionTypeRegistration(),renderer);
    }
    public WorldSchematic world(){return world;}
    public void prepare(BlockPos pos) {
        int x=pos.getX()>>4,z=pos.getZ()>>4;long key=((long)x<<32)^(z&0xffffffffL);
        if(loaded.contains(key))return;
        world.getChunkSource().loadChunk(x,z);
        if(!SchematicPlacingUtils.placeToWorldWithinChunk(world,new ChunkPos(x,z),placement,ReplaceBehavior.ALL,PasteLayerBehavior.ALL,true))
            throw new IllegalStateException("无法读取工程投影区块："+x+", "+z);
        loaded.add(key);
    }
}
