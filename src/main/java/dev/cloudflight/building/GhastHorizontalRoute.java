package dev.cloudflight.building;

import java.util.*;
import java.util.function.*;
import net.minecraft.world.phys.*;

/** Fixed-height search: establish usable interaction stands before exploring travel routes. */
public final class GhastHorizontalRoute {
    private record Cell(int x,int z){}
    private record Node(Cell cell,double cost,double score){}
    public enum Outcome {SEARCHING,FOUND,NO_VIEW,NO_CLEAR_STAND,START_BLOCKED,NO_PATH,NODE_LIMIT,TIME_LIMIT,SCENE_CHANGED}
    public static final class Search {
        private final Vec3 from,target;private Vec3 preferred;private final AABB bounds;private final double reach;
        private final PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        private final Map<Cell,Double> costs=new HashMap<>();private final Map<Cell,Cell> previous=new HashMap<>();
        private final Map<Cell,Vec3> goals=new LinkedHashMap<>();private final List<Vec3> stands=new ArrayList<>();
        private final int minX,maxX,maxZ;private int x,z;
        private List<Vec3> result=List.of();private Outcome outcome=Outcome.SEARCHING;
        private boolean started,prepared,seeded,changed;private int ticks,visited,candidates,visible,directIndex;
        private boolean adjacentChecked;
        private int entryIndex;
        public Search(Vec3 from,Vec3 target,AABB bounds,double reach){
            this.from=from;this.target=target;this.bounds=bounds;this.reach=reach;
            minX=(int)Math.ceil(Math.max(bounds.minX,target.x-reach)*2);maxX=(int)Math.floor(Math.min(bounds.maxX,target.x+reach)*2);
            z=(int)Math.ceil(Math.max(bounds.minZ,target.z-reach)*2);maxZ=(int)Math.floor(Math.min(bounds.maxZ,target.z+reach)*2);x=minX;
        }
        void prefer(Vec3 stand){preferred=stand;}
        // World-aligned half-block cells include the centres of two-block-wide passages.
        private Vec3 point(Cell c){return new Vec3(c.x*.5,from.y,c.z*.5);}
        private boolean within(Vec3 p){return p.x>=bounds.minX&&p.x<=bounds.maxX&&p.z>=bounds.minZ&&p.z<=bounds.maxZ;}
        private List<Cell> adjacent(Vec3 p){
            var cells=new LinkedHashSet<Cell>();
            for(int cx:new int[]{(int)Math.floor(p.x*2),(int)Math.ceil(p.x*2)})
                for(int cz:new int[]{(int)Math.floor(p.z*2),(int)Math.ceil(p.z*2)})cells.add(new Cell(cx,cz));
            return List.copyOf(cells);
        }
        private double heuristic(Cell c){
            var p=point(c);double distance=Double.POSITIVE_INFINITY;
            for(var goal:goals.keySet())distance=Math.min(distance,p.distanceTo(point(goal)));
            return distance;
        }
        private void seed(Cell c){
            double cost=from.distanceTo(point(c));costs.put(c,cost);open.add(new Node(c,cost,cost+heuristic(c)));
        }
        private void probe(Vec3 stand,BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
            if(!within(stand))return;candidates++;
            if(!view.test(stand))return;visible++;
            if(!clear.test(stand,stand))return;stands.add(stand);
            for(var cell:adjacent(stand)){
                var p=point(cell);if(within(p)&&clear.test(p,stand))goals.putIfAbsent(cell,stand);
            }
        }
        private void finish(Cell end,BiPredicate<Vec3,Vec3> clear){
            var path=new ArrayList<Vec3>();var cell=end;
            while(cell!=null){path.add(point(cell));cell=previous.get(cell);}Collections.reverse(path);
            path.addFirst(from);var stand=goals.get(end);if(!path.getLast().equals(stand))path.add(stand);
            var compact=new ArrayList<Vec3>();int index=0;
            while(index<path.size()-1){
                int next=index+1;
                while(next+1<path.size()&&path.get(index).distanceTo(path.get(next+1))<=16&&clear.test(path.get(index),path.get(next+1)))next++;
                compact.add(path.get(next));index=next;
            }
            result=compact.isEmpty()?List.of(from):List.copyOf(compact);outcome=Outcome.FOUND;
        }
        public void tick(BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){tick(clear,view,clear);}
        public void tick(BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view,BiPredicate<Vec3,Vec3> entryClear){
            if(done())return;long until=System.nanoTime()+2_500_000L;
            if(++ticks>100){outcome=Outcome.TIME_LIMIT;return;}
            if(!started){
                started=true;
                candidates++;
                if(view.test(from)){
                    visible++;if(clear.test(from,from)){result=List.of(from);outcome=Outcome.FOUND;return;}
                }
                if(preferred!=null && within(preferred) && view.test(preferred) && clear.test(preferred,preferred) && clear.test(from,preferred)){
                    result=List.of(preferred);outcome=Outcome.FOUND;return;
                }
                // Include the exact interaction centre even when it falls between grid cells.
                probe(new Vec3(target.x,from.y,target.z),clear,view);
            }
            if(!prepared){
                while(z<=maxZ){
                    if(x>maxX){x=minX;z++;continue;}
                    var p=point(new Cell(x++,z));
                    if(Math.hypot(p.x-target.x,p.z-target.z)<=reach)probe(p,clear,view);
                    if(System.nanoTime()>=until)return;
                }
                prepared=true;
                if(stands.isEmpty()){outcome=visible==0?Outcome.NO_VIEW:Outcome.NO_CLEAR_STAND;return;}
                stands.sort(Comparator.comparingDouble(from::distanceToSqr));
            }
            if(!seeded){
                // A few straight-line shortcuts suffice; the remaining stands stay in A*.
                while(directIndex<Math.min(3,stands.size())){
                    var stand=stands.get(directIndex++);
                    if(!view.test(stand))changed=true;
                    else if(clear.test(from,stand)){result=List.of(stand);outcome=Outcome.FOUND;return;}
                    if(System.nanoTime()>=until)return;
                }
                if(goals.isEmpty()){outcome=Outcome.NO_PATH;return;}
                if(!adjacentChecked){
                    adjacentChecked=true;
                    var near=adjacent(from);
                    if(near.size()==1){
                        var here=near.getFirst();
                        near=List.of(new Cell(here.x+1,here.z),new Cell(here.x-1,here.z),new Cell(here.x,here.z+1),new Cell(here.x,here.z-1));
                    }
                    for(var start:near){
                        var p=point(start);if(!within(p)||p.distanceToSqr(from)<1e-12||!clear.test(from,p))continue;
                        seed(start);
                    }
                    if(!open.isEmpty())seeded=true;
                }
                // When the four nearest cells fail, look for a short, swept exit at the same height.
                int cx=(int)Math.round(from.x*2),cz=(int)Math.round(from.z*2);
                while(!seeded&&entryIndex<81){
                    int i=entryIndex++;var cell=new Cell(cx+i%9-4,cz+i/9-4);var p=point(cell);
                    if(within(p)&&p.distanceToSqr(from)>1e-12&&entryClear.test(from,p))seed(cell);
                    if(System.nanoTime()>=until)return;
                }
                if(open.isEmpty()){outcome=changed?Outcome.SCENE_CHANGED:Outcome.START_BLOCKED;return;}
                seeded=true;
            }
            while(!open.isEmpty()){
                var node=open.remove();if(node.cost>costs.getOrDefault(node.cell,Double.POSITIVE_INFINITY))continue;
                var pos=point(node.cell);
                if(goals.containsKey(node.cell)){
                    var stand=goals.get(node.cell);
                    if(!view.test(stand)||!clear.test(pos,stand)){outcome=Outcome.SCENE_CHANGED;return;}
                    finish(node.cell,clear);return;
                }
                if(++visited>8192){outcome=Outcome.NODE_LIMIT;return;}
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    if(dx==0&&dz==0)continue;var cell=new Cell(node.cell.x+dx,node.cell.z+dz);var next=point(cell);
                    if(!within(next))continue;
                    double cost=node.cost+Math.hypot(dx,dz)*.5;if(cost>=costs.getOrDefault(cell,Double.POSITIVE_INFINITY))continue;
                    if(!clear.test(pos,next))continue;
                    costs.put(cell,cost);previous.put(cell,node.cell);open.add(new Node(cell,cost,cost+heuristic(cell)));
                }
                if(System.nanoTime()>=until)return;
            }outcome=changed?Outcome.SCENE_CHANGED:Outcome.NO_PATH;
        }
        public boolean done(){return outcome!=Outcome.SEARCHING;}
        public Outcome outcome(){return outcome;}
        public boolean routing(){return prepared&&!done();}
        public int visited(){return visited;}
        public int candidates(){return candidates;}
        public int visible(){return visible;}
        public int stands(){return stands.size();}
        public int ticks(){return ticks;}
        public List<Vec3> result(){return result;}
    }
}
