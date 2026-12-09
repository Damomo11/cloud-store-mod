package dev.cloudflight.building;

import java.util.*;
import net.minecraft.core.BlockPos;

/** Assign each cell to the first covering stop. Supplies and movement consume this same ordered plan. */
final class LayerWorkRoute {
    private final LayerRoute.Route route;
    final List<List<BlockPos>> batches;
    final double radius;
    private final Set<BlockPos> targets;
    boolean covers(Collection<BlockPos> remaining){return targets.containsAll(remaining);}
    private final Map<Long,List<BlockPos>> chunks=new HashMap<>();
    List<BlockPos> near(double x,double z,double radius){
        var result=new ArrayList<BlockPos>();
        for(int cx=(int)Math.floor(x-radius)>>4;cx<=(int)Math.floor(x+radius)>>4;cx++)
            for(int cz=(int)Math.floor(z-radius)>>4;cz<=(int)Math.floor(z+radius)>>4;cz++)
                result.addAll(chunks.getOrDefault(key(cx,cz),List.of()));
        return result;
    }
    LayerWorkRoute(Collection<BlockPos> targets,LayerRoute.Point from,double radius){
        this.radius=radius;this.targets=Set.copyOf(targets);
        var cells=targets.stream().sorted(Comparator.<BlockPos>comparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX)).toList();
        route=LayerRoute.plan(cells.stream().map(LayerWorkRoute::point).toList(),from,radius,4);
        var stops=route.stops();
        double size=Math.max(radius,1);var index=new HashMap<Long,List<Integer>>();
        batches=new ArrayList<>(stops.size());
        for(int i=0;i<stops.size();i++){
            batches.add(new ArrayList<>());var p=stops.get(i);index.computeIfAbsent(key((int)Math.floor(p.x()/size),(int)Math.floor(p.z()/size)),k->new ArrayList<>()).add(i);
        }
        for(var cell:cells){
            var p=point(cell);int x=(int)Math.floor(p.x()/size),z=(int)Math.floor(p.z()/size),owner=Integer.MAX_VALUE;
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)for(int i:index.getOrDefault(key(x+dx,z+dz),List.of()))
                if(i<owner && p.distance(stops.get(i))<=radius+1e-7)owner=i;
            if(owner==Integer.MAX_VALUE)throw new IllegalStateException("施工路线有未覆盖坐标 "+cell.toShortString());
            batches.get(owner).add(cell);chunks.computeIfAbsent(key(cell.getX()>>4,cell.getZ()>>4),k->new ArrayList<>()).add(cell);
        }
    }
    private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    static LayerRoute.Point point(BlockPos p){return new LayerRoute.Point(p.getX()+.5,p.getZ()+.5);}
    LayerRoute.Route route(){return route;}
}
