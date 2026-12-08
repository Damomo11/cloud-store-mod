package dev.cloudflight.building;

import java.util.*;
import java.util.function.*;
import net.minecraft.world.phys.*;

/** Bounded A* in X/Z, retaining a single flight height and full entity collision checks. */
public final class GhastHorizontalRoute {
    private record Cell(int x,int z){}
    private record Node(Cell cell,double cost,double score){}
    public static final class Search {
        private final Vec3 from,target;private final AABB bounds;private final double reach;
        private final PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        private final Map<Cell,Double> costs=new HashMap<>();private final Map<Cell,Cell> previous=new HashMap<>();
        private List<Vec3> result=List.of();private boolean done;private int ticks,visited;
        public Search(Vec3 from,Vec3 target,AABB bounds,double reach){
            this.from=from;this.target=target;this.bounds=bounds;this.reach=reach;
            var start=new Cell(0,0);costs.put(start,0d);open.add(new Node(start,0,heuristic(start)));
        }
        private Vec3 point(Cell c){return new Vec3(from.x+c.x,from.y,from.z+c.z);}
        private double heuristic(Cell c){var p=point(c);return Math.max(0,Math.hypot(p.x-target.x,p.z-target.z)-reach);}
        public void tick(BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
            if(done)return;long until=System.nanoTime()+2_500_000L;
            if(++ticks>100){done=true;return;}
            while(!open.isEmpty()){
                var node=open.remove();if(node.cost>costs.getOrDefault(node.cell,Double.POSITIVE_INFINITY))continue;
                var pos=point(node.cell);
                if(clear.test(pos,pos)&&view.test(pos)){
                    var path=new ArrayList<Vec3>();var cell=node.cell;
                    while(cell!=null){path.add(point(cell));cell=previous.get(cell);}Collections.reverse(path);
                    var compact=new ArrayList<Vec3>();int index=0;
                    while(index<path.size()-1){int next=index+1;while(next+1<path.size()&&next-index<16&&clear.test(path.get(index),path.get(next+1)))next++;compact.add(path.get(next));index=next;}
                    result=compact.isEmpty()?List.of(from):List.copyOf(compact);done=true;return;
                }
                if(++visited>8192){done=true;return;}
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    if(dx==0&&dz==0)continue;var cell=new Cell(node.cell.x+dx,node.cell.z+dz);var next=point(cell);
                    if(next.x<bounds.minX||next.x>bounds.maxX||next.z<bounds.minZ||next.z>bounds.maxZ)continue;
                    double cost=node.cost+Math.hypot(dx,dz);if(cost>=costs.getOrDefault(cell,Double.POSITIVE_INFINITY))continue;
                    if(!clear.test(pos,next))continue;
                    costs.put(cell,cost);previous.put(cell,node.cell);open.add(new Node(cell,cost,cost+heuristic(cell)));
                }
                if(System.nanoTime()>=until)return;
            }done=true;
        }
        public boolean done(){return done;}
        public List<Vec3> result(){return result;}
    }
}
