package dev.cloudflight.building;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

public final class BuildZoneGrid {
    static final int SIZE=64;
    public record ZoneId(int zx,int zz) {
        public static ZoneId of(BlockPos pos){return of(pos.getX(),pos.getZ());}
        static ZoneId of(int blockX,int blockZ){return new ZoneId(Math.floorDiv(blockX,SIZE),Math.floorDiv(blockZ,SIZE));}
        String key(){return zx+","+zz;}
        public int minX(){return zx*64;}
        public int maxX(){return minX()+63;}
        public int minZ(){return zz*64;}
        public int maxZ(){return minZ()+63;}
        public int minChunkX(){return zx*4;}
        public int maxChunkX(){return minChunkX()+3;}
        public int minChunkZ(){return zz*4;}
        public int maxChunkZ(){return minChunkZ()+3;}
        public boolean contains(BlockPos pos){return BuildZoneGrid.contains(this,pos);}
    }
    public record NamedBounds(String name,AABB box) {}

    private final AABB bounds;
    private final boolean zoned;

    public BuildZoneGrid(List<AABB> boxes,Predicate<ChunkPos> loaded){
        this(boxes,loaded,false);
    }
    BuildZoneGrid(List<AABB> boxes,Predicate<ChunkPos> loaded,boolean forceZoning){
        bounds=boxes.stream().reduce(AABB::minmax).orElseThrow(()->new IllegalArgumentException("所选投影没有已启用的子区域"));
        zoned=forceZoning || !ZoneId.of((int)bounds.minX,(int)bounds.minZ).equals(ZoneId.of((int)bounds.maxX-1,(int)bounds.maxZ-1))
            || boxes.stream().anyMatch(box->!chunksLoaded(box,loaded));
    }
    public AABB bounds(){return bounds;}
    public boolean zoned(){return zoned;}

    static AABB box(BlockPos first,BlockPos last){
        return new AABB(Math.min(first.getX(),last.getX()),Math.min(first.getY(),last.getY()),Math.min(first.getZ(),last.getZ()),
            Math.max(first.getX(),last.getX())+1d,Math.max(first.getY(),last.getY())+1d,Math.max(first.getZ(),last.getZ())+1d);
    }
    private static boolean chunksLoaded(AABB box,Predicate<ChunkPos> loaded){
        for(int chunkZ=(int)box.minZ>>4;chunkZ<=((int)box.maxZ-1)>>4;chunkZ++)
            for(int chunkX=(int)box.minX>>4;chunkX<=((int)box.maxX-1)>>4;chunkX++)if(!loaded.test(new ChunkPos(chunkX,chunkZ)))return false;
        return true;
    }
    public static boolean contains(ZoneId zone,BlockPos pos){
        return pos.getX()>=zone.minX() && pos.getX()<=zone.maxX() && pos.getZ()>=zone.minZ() && pos.getZ()<=zone.maxZ();
    }
    public static List<ChunkPos> contextChunks(ZoneId zone){
        var chunks=new ArrayList<ChunkPos>(36);
        for(int chunkZ=zone.minChunkZ()-1;chunkZ<=zone.maxChunkZ()+1;chunkZ++)
            for(int chunkX=zone.minChunkX()-1;chunkX<=zone.maxChunkX()+1;chunkX++)chunks.add(new ChunkPos(chunkX,chunkZ));
        return chunks;
    }
    public static void requireDisjoint(Collection<AABB> boxes,Collection<NamedBounds> otherBounds){
        for(var other:otherBounds)if(boxes.stream().anyMatch(other.box()::intersects))throw overlap(other);
    }
    static IllegalStateException overlap(NamedBounds other){
        return new IllegalStateException("检测到已启用的重叠投影《"+other.name()+"》，请先关闭该投影再施工");
    }
    public static List<ZoneId> orderForLayer(ZoneId startNear,Collection<ZoneId> candidates){
        var rows=new TreeMap<Integer,List<ZoneId>>();
        for(var zone:new HashSet<>(candidates))rows.computeIfAbsent(zone.zz(),height->new ArrayList<>()).add(zone);
        if(rows.isEmpty())return List.of();
        rows.values().forEach(row->row.sort(Comparator.comparingInt(ZoneId::zx)));
        var first=rows.firstEntry().getValue();var last=rows.lastEntry().getValue();
        boolean reverseRows=Math.min(distance(startNear,last.getFirst()),distance(startNear,last.getLast()))
            <Math.min(distance(startNear,first.getFirst()),distance(startNear,first.getLast()));
        var start=reverseRows?last:first;
        boolean reverseX=distance(startNear,start.getLast())<distance(startNear,start.getFirst());
        var order=new ArrayList<ZoneId>();
        for(var row:(reverseRows?rows.descendingMap():rows).values()){
            order.addAll(reverseX?row.reversed():row);reverseX=!reverseX;
        }
        return List.copyOf(order);
    }
    private static long distance(ZoneId first,ZoneId last){return Math.abs((long)first.zx()-last.zx())+Math.abs((long)first.zz()-last.zz());}
}
