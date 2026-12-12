package dev.cloudflight.building;

import fi.dy.masa.litematica.render.IWorldSchematicRenderer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.util.PasteLayerBehavior;
import fi.dy.masa.litematica.util.ReplaceBehavior;
import fi.dy.masa.litematica.util.SchematicPlacingUtils;
import fi.dy.masa.litematica.world.WorldSchematic;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** Selected placement data for planning and printing, independent of the shared display cache. */
public final class GhastTargetWorld {
    private final SchematicPlacement placement;
    private final WorldSchematic world;
    private final Level actual;
    private final List<AABB> boxes;
    private final BuildMaterialRules rules;
    private final Set<Long> loaded=new HashSet<>();
    public GhastTargetWorld(Minecraft mc,SchematicPlacement placement) {
        this(mc,placement,new BuildMaterialRules(new com.google.gson.JsonObject()));
    }
    GhastTargetWorld(Minecraft mc,SchematicPlacement placement,BuildMaterialRules rules) {
        this.rules=rules;
        this.placement=placement;
        actual=mc.level;
        boxes=placement==null?List.of():placement.getSubRegionBoxes(fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED)
            .values().stream().map(box->BuildZoneGrid.box(box.getPos1(),box.getPos2())).toList();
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
    public void window(java.util.Map<BlockPos,net.minecraft.world.level.block.state.BlockState> cells){
        if(placement!=null)throw new IllegalStateException("只有地图画使用局部投影");
        for(long key:loaded)world.getChunkSource().unloadChunk((int)(key>>32),(int)key);
        loaded.clear();
        cells.forEach((p,state)->{
            int x=p.getX()>>4,z=p.getZ()>>4;
            if(loaded.add(((long)x<<32)^(z&0xffffffffL)))world.getChunkSource().loadChunk(x,z);
            world.setBlock(p,state,0);
        });
    }
    public void prepare(BlockPos pos) {
        prepare(pos.getX()>>4,pos.getZ()>>4);
    }
    public void focusZone(BuildZoneGrid.ZoneId zone){
        int minX=zone.minChunkX()-1,maxX=zone.maxChunkX()+1,minZ=zone.minChunkZ()-1,maxZ=zone.maxChunkZ()+1;
        loaded.removeIf(key->{
            int chunkX=(int)(key>>32),chunkZ=key.intValue();
            if(chunkX>=minX && chunkX<=maxX && chunkZ>=minZ && chunkZ<=maxZ)return false;
            world.getChunkSource().unloadChunk(chunkX,chunkZ);return true;
        });
        for(var chunk:BuildZoneGrid.contextChunks(zone))prepare(chunk.x(),chunk.z());
    }
    private void prepare(int chunkX,int chunkZ){
        long key=GhastProjectionPlan.chunkKey(chunkX,chunkZ);
        if(loaded.contains(key))return;
        world.getChunkSource().loadChunk(chunkX,chunkZ);
        if(!SchematicPlacingUtils.placeToWorldWithinChunk(world,new ChunkPos(chunkX,chunkZ),placement,ReplaceBehavior.ALL,PasteLayerBehavior.ALL,true)){
            world.getChunkSource().unloadChunk(chunkX,chunkZ);
            throw new IllegalStateException("无法读取工程投影区块："+chunkX+", "+chunkZ);
        }
        if(!rules.empty())applyRules(chunkX,chunkZ);
        // The source excludes its external foundation. Give the printer real context below
        // region boundaries while preserving every selected source cell, including its air.
        for(var base:externalBases(boxes,chunkX,chunkZ))if(actual.hasChunkAt(base)){
            var state=actual.getBlockState(base);if(!state.isAir())world.setBlock(base,state,0);
        }
        loaded.add(key);
    }
    // This world is private to the builder and the printer. Never rewrite shared placements or real blocks.
    private void applyRules(int chunkX,int chunkZ){
        int x=chunkX<<4,z=chunkZ<<4;
        for(var b:boxes){
            int x0=Math.max(x,(int)b.minX),x1=Math.min(x+16,(int)b.maxX);
            int z0=Math.max(z,(int)b.minZ),z1=Math.min(z+16,(int)b.maxZ);
            if(x0>=x1 || z0>=z1)continue;
            for(var pos:BlockPos.betweenClosed(x0,(int)b.minY,z0,x1-1,(int)b.maxY-1,z1-1)){
                var original=world.getBlockState(pos);
                var effective=rules.apply(original);
                if(original==effective)continue;
                world.setBlock(pos.immutable(),effective,0);
                if(world.getBlockState(pos)!=effective)throw new IllegalStateException("无法应用材料调整 · "+pos.toShortString());
            }
        }
    }
    public static Set<BlockPos> externalBases(List<AABB> boxes,int chunkX,int chunkZ){
        var result=new HashSet<BlockPos>();
        for(var box:boxes){
            int y=(int)box.minY-1;
            for(int z=Math.max(chunkZ*16,(int)box.minZ);z<Math.min(chunkZ*16+16,(int)box.maxZ);z++)
                for(int x=Math.max(chunkX*16,(int)box.minX);x<Math.min(chunkX*16+16,(int)box.maxX);x++){
                    var p=new BlockPos(x,y,z);
                    if(boxes.stream().noneMatch(b->b.contains(p.getX(),p.getY(),p.getZ())))result.add(p);
                }
        }
        return result;
    }
}
