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
        private final Vec3 from,target;private Vec3 preferred,shared;private final AABB bounds;private final double reach;
        private final PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        private Map<Cell,Double> costs=new HashMap<>();private Map<Cell,Cell> previous=new HashMap<>();
        private Search originSearch;
        private boolean reused,invalidated;
        // Only the origin component can be shared. Stand visibility, reach and final paths
        // must be established afresh for each individual block.
        void resumeFrom(Search prior){
            if(prior!=null && prior.seeded && !prior.changed && !prior.invalidated && from.equals(prior.from) && bounds.equals(prior.bounds)
                    && (prior.outcome==Outcome.NO_PATH || prior.outcome==Outcome.NODE_LIMIT || prior.outcome==Outcome.TIME_LIMIT))
                originSearch=prior;
        }
        boolean reused(){return reused;}
        void invalidate(){
            originSearch=null;invalidated=true;
            if(reused)outcome=Outcome.SCENE_CHANGED;
        }
        private void resumeFrontier(){
            var source=originSearch;originSearch=null;reused=seeded=true;
            costs=source.costs;previous=source.previous;
            for(var goal:goals.keySet()){
                var cost=costs.get(goal);if(cost==null)continue;
                double total=cost+point(goal).distanceTo(goals.get(goal));
                if(total<bestDistance){bestGoal=goal;bestDistance=total;}
            }
            for(var node:source.open)if(node.cost<=costs.get(node.cell))
                open.add(new Node(node.cell,node.cost,node.cost+heuristic(node.cell)));
        }
        private final Map<Cell,Vec3> goals=new LinkedHashMap<>();private final List<Vec3> stands=new ArrayList<>();
        private final int minX,maxX,minZ,maxZ;
        private final PriorityQueue<Vec3> probes;private final Set<Vec3> queued=new HashSet<>();
        private final Map<Vec3,Boolean> standClearance=new HashMap<>();
        private int goalMinX=Integer.MAX_VALUE,goalMinZ=Integer.MAX_VALUE,goalMaxX=Integer.MIN_VALUE,goalMaxZ=Integer.MIN_VALUE;
        private Cell bestGoal;private double bestDistance=Double.POSITIVE_INFINITY;
        private List<Vec3> result=List.of();private Outcome outcome=Outcome.SEARCHING;
        private boolean started,prepared,seeded,changed;private int ticks,visited,candidates,visible,goalIndex;
        private boolean adjacentChecked;
        private int entryIndex;
        public Search(Vec3 from,Vec3 target,AABB bounds,double reach){
            this.from=from;this.target=target;this.bounds=bounds;this.reach=reach;
            minX=(int)Math.ceil(Math.max(bounds.minX,target.x-reach)*2);maxX=(int)Math.floor(Math.min(bounds.maxX,target.x+reach)*2);
            minZ=(int)Math.ceil(Math.max(bounds.minZ,target.z-reach)*2);maxZ=(int)Math.floor(Math.min(bounds.maxZ,target.z+reach)*2);
            probes=new PriorityQueue<>(Comparator.comparingDouble(from::distanceToSqr));
        }
        void prefer(Vec3 stand){preferred=stand;}
        void shared(Vec3 stand){shared=stand;}
        // World-aligned half-block cells include the centres of two-block-wide passages.
        private Vec3 point(Cell c){return new Vec3(c.x*.5,from.y,c.z*.5);}
        private boolean within(Vec3 p){return p.x>=bounds.minX&&p.x<=bounds.maxX&&p.z>=bounds.minZ&&p.z<=bounds.maxZ;}
        private List<Cell> adjacent(Vec3 p){
            var cells=new ArrayList<Cell>(4);
            for(int cx=(int)Math.floor(p.x*2);cx<=(int)Math.ceil(p.x*2);cx++)
                for(int cz=(int)Math.floor(p.z*2);cz<=(int)Math.ceil(p.z*2);cz++)cells.add(new Cell(cx,cz));
            return cells;
        }
        private double heuristic(Cell c){
            return .5*Math.hypot(c.x-Math.clamp(c.x,goalMinX,goalMaxX),c.z-Math.clamp(c.z,goalMinZ,goalMaxZ));
        }
        private void seed(Cell c){
            double cost=from.distanceTo(point(c));costs.put(c,cost);open.add(new Node(c,cost,cost+heuristic(c)));
        }
        private void enqueue(Vec3 stand){if(within(stand)&&queued.add(stand))probes.add(stand);}
        private void gridProbe(int cellX,int cellZ){
            if(cellX>=minX&&cellX<=maxX&&cellZ>=minZ&&cellZ<=maxZ)enqueue(point(new Cell(cellX,cellZ)));
        }
        private boolean probe(Vec3 stand,BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
            candidates++;
            if(!view.test(stand))return false;visible++;
            if(!standClearance.computeIfAbsent(stand,pos->clear.test(pos,pos)))return false;
            if(stand.equals(from)||clear.test(from,stand)){
                if(!stand.equals(from)&&!view.test(stand)){changed=true;return false;}
                stands.add(stand);result=List.of(stand);outcome=Outcome.FOUND;return true;
            }
            stands.add(stand);return false;
        }
        private void connectStand(Vec3 stand,BiPredicate<Vec3,Vec3> clear){
            for(var cell:adjacent(stand)){
                var pos=point(cell);
                if(!within(pos)||!standClearance.computeIfAbsent(pos,key->clear.test(key,key))||!pos.equals(stand)&&!clear.test(pos,stand))continue;
                var old=goals.get(cell);
                if(old==null||pos.distanceToSqr(stand)<pos.distanceToSqr(old))goals.put(cell,stand);
                goalMinX=Math.min(goalMinX,cell.x);goalMaxX=Math.max(goalMaxX,cell.x);
                goalMinZ=Math.min(goalMinZ,cell.z);goalMaxZ=Math.max(goalMaxZ,cell.z);
            }
        }
        private void finish(Cell end,BiPredicate<Vec3,Vec3> clear,Predicate<Vec3> view){
            var stand=goals.get(end);
            if(!view.test(stand)||!clear.test(point(end),stand)){outcome=Outcome.SCENE_CHANGED;return;}
            var path=new ArrayList<Vec3>();var cell=end;
            while(cell!=null){path.add(point(cell));cell=previous.get(cell);}Collections.reverse(path);
            path.addFirst(from);if(!path.getLast().equals(stand))path.add(stand);
            var compact=new ArrayList<Vec3>();int index=0;
            while(index<path.size()-1){
                int next=index+1;
                while(next+1<path.size()&&path.get(index).distanceTo(path.get(next+1))<=16&&clear.test(path.get(index),path.get(next+1)))next++;
                if(reused && index>0 && !clear.test(path.get(index),path.get(next))){outcome=Outcome.SCENE_CHANGED;return;}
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
                if(probe(from,clear,view))return;
                if(shared!=null && within(shared) && probe(shared,clear,view))return;
                if(preferred!=null)enqueue(preferred);
                enqueue(new Vec3(target.x,from.y,target.z));
                if(minX<=maxX&&minZ<=maxZ)gridProbe(Math.clamp(Math.round(from.x*2),minX,maxX),Math.clamp(Math.round(from.z*2),minZ,maxZ));
            }
            if(!prepared){
                while(!probes.isEmpty()){
                    var pos=probes.remove();
                    if(!pos.equals(from)&&(pos.equals(preferred)||Math.hypot(pos.x-target.x,pos.z-target.z)<=reach)&&probe(pos,clear,view))return;
                    int cellX=(int)(pos.x*2),cellZ=(int)(pos.z*2);
                    if(cellX==pos.x*2&&cellZ==pos.z*2){
                        gridProbe(cellX-1,cellZ);gridProbe(cellX+1,cellZ);gridProbe(cellX,cellZ-1);gridProbe(cellX,cellZ+1);
                    }
                    if(System.nanoTime()>=until)return;
                }
                prepared=true;
                if(stands.isEmpty()){outcome=changed?Outcome.SCENE_CHANGED:visible==0?Outcome.NO_VIEW:Outcome.NO_CLEAR_STAND;return;}
            }
            if(!seeded){
                while(goalIndex<stands.size()){
                    connectStand(stands.get(goalIndex++),clear);
                    if(System.nanoTime()>=until)return;
                }
                if(goals.isEmpty()){outcome=Outcome.NO_PATH;return;}
                if(originSearch!=null){
                    resumeFrontier();
                    if(open.isEmpty()){
                        if(bestGoal==null)outcome=Outcome.NO_PATH;else finish(bestGoal,clear,view);
                        return;
                    }
                }
                if(!seeded && !adjacentChecked){
                    adjacentChecked=true;
                    var near=adjacent(from);
                    if(near.size()==1){
                        var here=near.getFirst();
                        near=new ArrayList<>();
                        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0)near.add(new Cell(here.x+dx,here.z+dz));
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
                if(node.score>=bestDistance){finish(bestGoal,clear,view);return;}
                var pos=point(node.cell);
                if(goals.containsKey(node.cell)){
                    var stand=goals.get(node.cell);
                    double distance=node.cost+pos.distanceTo(stand);
                    if(distance<bestDistance){bestGoal=node.cell;bestDistance=distance;}
                    if(pos.equals(stand)){finish(bestGoal,clear,view);return;}
                }
                if(++visited>8192){open.add(node);outcome=Outcome.NODE_LIMIT;return;}
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    if(dx==0&&dz==0)continue;var cell=new Cell(node.cell.x+dx,node.cell.z+dz);var next=point(cell);
                    if(!within(next))continue;
                    double cost=node.cost+Math.hypot(dx,dz)*.5;if(cost>=costs.getOrDefault(cell,Double.POSITIVE_INFINITY))continue;
                    if(!clear.test(pos,next))continue;
                    costs.put(cell,cost);previous.put(cell,node.cell);open.add(new Node(cell,cost,cost+heuristic(cell)));
                }
                if(System.nanoTime()>=until)return;
            }
            if(bestGoal!=null)finish(bestGoal,clear,view);else outcome=changed?Outcome.SCENE_CHANGED:Outcome.NO_PATH;
        }
        public boolean done(){return outcome!=Outcome.SEARCHING;}
        public Outcome outcome(){return outcome;}
        public boolean routing(){return prepared&&!done();}
        public int visited(){return visited;}
        public int candidates(){return candidates;}
        public int visible(){return visible;}
        public int stands(){return stands.size();}
        List<Vec3> nearestStands(Vec3 position,Predicate<Vec3> clear){
            return stands.stream().sorted(Comparator.comparingDouble(position::distanceToSqr)).filter(clear).limit(6).toList();
        }
        public int ticks(){return ticks;}
        public List<Vec3> result(){return result;}
    }
}
