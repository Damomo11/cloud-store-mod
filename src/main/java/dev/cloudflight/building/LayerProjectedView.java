package dev.cloudflight.building;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Function;
import net.minecraft.core.*;
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

record LayerProjectedView(LevelReader world,int layerY,Map<BlockPos,BlockState> layerTargets,
                          Predicate<BlockPos> permanentlyFailed,BlockPos self,Function<BlockPos,BlockState> neighborTarget) implements LevelReader {
    LayerProjectedView(LevelReader world,int layerY,Map<BlockPos,BlockState> layerTargets,Predicate<BlockPos> permanentlyFailed,BlockPos self){
        this(world,layerY,layerTargets,permanentlyFailed,self,null);
    }
    private BlockState targetAt(BlockPos pos){
        if(pos.getY()!=layerY || pos.equals(self) || permanentlyFailed.test(pos))return null;
        var target=layerTargets==null?null:layerTargets.get(pos);
        return target!=null || neighborTarget==null?target:neighborTarget.apply(pos);
    }
    public BlockState getBlockState(BlockPos pos){var target=targetAt(pos);return target==null?world.getBlockState(pos):target;}
    public FluidState getFluidState(BlockPos pos){var target=targetAt(pos);return target==null?world.getFluidState(pos):target.getFluidState();}
    public BlockEntity getBlockEntity(BlockPos pos){return world.getBlockEntity(pos);}
    public ChunkAccess getChunk(int chunkX,int chunkZ,ChunkStatus status,boolean load){return world.getChunk(chunkX,chunkZ,status,load);}
    public boolean hasChunk(int chunkX,int chunkZ){return world.hasChunk(chunkX,chunkZ);}
    public int getHeight(Heightmap.Types type,int blockX,int blockZ){return world.getHeight(type,blockX,blockZ);}
    public int getMinY(){return world.getMinY();}
    public int getHeight(){return world.getHeight();}
    public int getSkyDarken(){return world.getSkyDarken();}
    public BiomeManager getBiomeManager(){return world.getBiomeManager();}
    public Holder<Biome> getUncachedNoiseBiome(int quartX,int quartY,int quartZ){return world.getUncachedNoiseBiome(quartX,quartY,quartZ);}
    public boolean isClientSide(){return world.isClientSide();}
    public int getSeaLevel(){return world.getSeaLevel();}
    public DimensionType dimensionType(){return world.dimensionType();}
    public RegistryAccess registryAccess(){return world.registryAccess();}
    public FeatureFlagSet enabledFeatures(){return world.enabledFeatures();}
    public EnvironmentAttributeReader environmentAttributes(){return world.environmentAttributes();}
    public LevelLightEngine getLightEngine(){return world.getLightEngine();}
    public WorldBorder getWorldBorder(){return world.getWorldBorder();}
    public List<VoxelShape> getEntityCollisions(Entity entity,AABB area){return world.getEntityCollisions(entity,area);}
}
