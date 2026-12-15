package dev.cloudflight.building;

import dev.cloudflight.building.BuildZoneGrid.ZoneId;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

final class BuildZoneIndex {
    interface Cell { void accept(BlockPos position,BuildZoneGrid.ZoneId zone,BlockState state); }

    static final class Counts {
        final NavigableMap<Integer,Map<ZoneId,Integer>> zonesByLayer=new TreeMap<>();
        boolean add(int height,ZoneId zone){
            return zonesByLayer.computeIfAbsent(height,key->new LinkedHashMap<>()).merge(zone,1,Integer::sum)==1;
        }
        Set<ZoneId> zonesAt(int height){return zonesByLayer.getOrDefault(height,Map.of()).keySet();}
        int zoneTargets(int height,ZoneId zone){return zonesByLayer.getOrDefault(height,Map.of()).getOrDefault(zone,0);}
        long targetsFrom(int start){return zonesByLayer.tailMap(start,true).values().stream().flatMap(row->row.values().stream()).mapToLong(Integer::longValue).sum();}
        long unverifiedFrom(int height,Set<ZoneId> completed){
            return zonesByLayer.tailMap(height,true).values().stream().mapToLong(Map::size).sum()-completed.size();
        }
    }

    private record Region(AABB box,LitematicaBlockStateContainer blocks,BlockPos east,BlockPos south,boolean hasTargets,
                          Mirror mirror,Mirror subMirror,Rotation rotation,BuildMaterialRules rules) {
        BlockState state(BlockPos pos){return rules.apply(source(pos));}
        BlockState source(BlockPos pos){
            int blockX=pos.getX(),blockZ=pos.getZ();
            int dx=blockX-(int)box.minX,dz=blockZ-(int)box.minZ;
            int rx=(int)box.maxX-1-blockX,rz=(int)box.maxZ-1-blockZ;
            var state=blocks.get(axis(east,dx,dz,rx,rz),pos.getY()-(int)box.minY,axis(south,dx,dz,rx,rz));
            if(!target(state))return state;
            if(mirror!=Mirror.NONE)state=state.mirror(mirror);
            if(subMirror!=Mirror.NONE)state=state.mirror(subMirror);
            return rotation==Rotation.NONE?state:state.rotate(rotation);
        }
        private static int axis(BlockPos direction,int dx,int dz,int rx,int rz){
            return switch(direction.getX()) {case 1 -> dx;case -1 -> rx;default -> direction.getZ()==1?dz:rz;};
        }
        Iterator<BlockPos> cells(ChunkPos chunk){
            return cells(chunk,(int)box.minY,(int)box.maxY-1);
        }
        Iterator<BlockPos> cells(ChunkPos chunk,int minY,int maxY){
            if(!hasTargets || minY<box.minY || maxY>=box.maxY)return Collections.emptyIterator();
            return BlockPos.betweenClosed(Math.max(chunk.x()<<4,(int)box.minX),minY,Math.max(chunk.z()<<4,(int)box.minZ),
                Math.min((chunk.x()<<4)+15,(int)box.maxX-1),maxY,Math.min((chunk.z()<<4)+15,(int)box.maxZ-1)).iterator();
        }
    }

    private final SchematicPlacement placement;
    private final Map<String,Region> regions=new HashMap<>();
    private final Iterator<ChunkPos> chunks;
    private List<Region> chunkRegions=List.of();
    private Iterator<BlockPos> cells=Collections.emptyIterator();
    private ChunkPos chunk;
    private BuildZoneGrid.ZoneId zone;
    private int regionIndex;
    long visited;

    BuildZoneIndex(SchematicPlacement placement,Map<String,AABB> boxes){
        this(placement,boxes,new BuildMaterialRules(new com.google.gson.JsonObject()));
    }
    BuildZoneIndex(SchematicPlacement placement,Map<String,AABB> boxes,BuildMaterialRules rules){
        this.placement=placement;
        var schematic=placement.getSchematic();
        boxes.forEach((name,box)->{
            var container=schematic.getSubRegionContainer(name);
            if(container==null)throw new IllegalStateException("无法读取投影子区域《"+name+"》");
            var region=placement.getRelativeSubRegionPlacement(name);
            var east=PositionUtils.getTransformedPlacementPosition(BlockPos.ZERO.relative(Direction.EAST),placement,region);
            var south=PositionUtils.getTransformedPlacementPosition(BlockPos.ZERO.relative(Direction.SOUTH),placement,region);
            var palette=container.getPalette();boolean hasTargets=false;
            for(int index=0;index<palette.getPaletteSize() && !hasTargets;index++)hasTargets=target(palette.getBlockState(index));
            var mirror=region.getMirror();var rotation=placement.getRotation();
            if(mirror!=Mirror.NONE && (rotation==Rotation.CLOCKWISE_90 || rotation==Rotation.COUNTERCLOCKWISE_90))
                mirror=mirror==Mirror.FRONT_BACK?Mirror.LEFT_RIGHT:Mirror.FRONT_BACK;
            regions.put(name,new Region(box,container,east,south,hasTargets,placement.getMirror(),mirror,rotation.getRotated(region.getRotation()),rules));
        });
        chunks=placement.getTouchedChunks().iterator();
    }

    boolean tick(Cell accept){return tick(accept,null);}
    boolean tick(Cell accept,BuildMaterialResume edit){
        long until=System.nanoTime()+2_500_000L;
        do{
            for(int count=0;count<256;count++){
                while(!cells.hasNext()){
                    if(regionIndex>=chunkRegions.size()){
                        if(!chunks.hasNext())return true;
                        chunk=chunks.next();zone=BuildZoneGrid.ZoneId.of(chunk.x()<<4,chunk.z()<<4);
                        chunkRegions=regionsAt(chunk);
                        regionIndex=0;
                    }
                    if(regionIndex<chunkRegions.size())cells=chunkRegions.get(regionIndex++).cells(chunk);
                }
                var pos=cells.next();visited++;
                var region=chunkRegions.get(regionIndex-1);
                var raw=region.source(pos);
                if(!target(raw) || overwritten(chunkRegions,regionIndex,pos))continue;
                var state=region.rules.apply(raw);
                if(edit!=null)edit.observe(pos,zone,raw,state);
                if(target(state))accept.accept(pos,zone,state);
            }
        }while(System.nanoTime()<until);
        return false;
    }
    // Read the original region outside the printer's current projection window.
    BlockState stateAt(BlockPos pos){return stateAt(pos,false);}
    BlockState stateAt(BlockPos pos,boolean source){
        var candidates=regionsAt(new ChunkPos(pos.getX()>>4,pos.getZ()>>4));
        for(int i=candidates.size()-1;i>=0;i--){
            var region=candidates.get(i);
            if(!region.box().contains(pos.getX(),pos.getY(),pos.getZ()))continue;
            var state=source?region.source(pos):region.state(pos);
            if(state!=null&&!state.is(Blocks.STRUCTURE_VOID))return state;
        }
        return Blocks.AIR.defaultBlockState();
    }
    void visitChunk(int x,int z,int bottom,int top,Cell accept){
        var chunk=new ChunkPos(x,z);var candidates=regionsAt(chunk);
        var zone=BuildZoneGrid.ZoneId.of(x<<4,z<<4);
        for(int i=0;i<candidates.size();i++){
            var region=candidates.get(i);
            int low=Math.max(bottom,(int)region.box().minY),high=Math.min(top,(int)region.box().maxY-1);
            if(high<low)continue;
            var cells=region.cells(chunk,low,high);
            while(cells.hasNext()){
                var pos=cells.next();var state=region.state(pos);
                if(target(state)&&!overwritten(candidates,i+1,pos))accept.accept(pos,zone,state);
            }
        }
    }
    void visitLayer(int height,BuildZoneGrid.ZoneId zone,boolean seam,Cell accept){
        for(int chunkZ=zone.minChunkZ();chunkZ<=zone.maxChunkZ();chunkZ++)for(int chunkX=zone.minChunkX();chunkX<=zone.maxChunkX();chunkX++){
            var chunk=new ChunkPos(chunkX,chunkZ);var candidates=regionsAt(chunk);
            for(int index=0;index<candidates.size();index++){
                var region=candidates.get(index);var cells=region.cells(chunk,height,height);
                while(cells.hasNext()){
                    var pos=cells.next();
                    if(seam && pos.getX()!=zone.minX() && pos.getX()!=zone.maxX() && pos.getZ()!=zone.minZ() && pos.getZ()!=zone.maxZ())continue;
                    var state=region.state(pos);
                    if(target(state) && !overwritten(candidates,index+1,pos))accept.accept(pos,zone,state);
                }
            }
        }
    }
    private List<Region> regionsAt(ChunkPos chunk){
        return placement.getRegionsTouchingChunk(chunk.x(),chunk.z()).stream().map(regions::get).toList();
    }
    private static boolean target(BlockState state){return state!=null && !state.isAir() && !state.is(Blocks.STRUCTURE_VOID);}
    private static boolean overwritten(List<Region> candidates,int first,BlockPos pos){
        for(int index=first;index<candidates.size();index++){
            var later=candidates.get(index);
            if(later.box().contains(pos.getX(),pos.getY(),pos.getZ()) && !later.state(pos).is(Blocks.STRUCTURE_VOID))return true;
        }
        return false;
    }
}
