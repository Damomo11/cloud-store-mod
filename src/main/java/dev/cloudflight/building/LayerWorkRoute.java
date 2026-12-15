package dev.cloudflight.building;

import java.util.*;
import net.minecraft.core.BlockPos;
import dev.cloudflight.building.LayerRoute.Point;

/** Each block belongs to its first usable pass (or, for native interactions, its first usable stand). */
final class LayerWorkRoute {
    private static final double VERTICAL_BLOCKS_PER_SECOND=1;
    private final LayerRoute.Route route;
    final List<List<BlockPos>> batches = new ArrayList<>();
    final List<Boolean> raised = new ArrayList<>();
    final Point start;
    final double radius;
    final double upperRadius;
    final boolean sweeping;
    private final double lift;
    private final Set<BlockPos> targets,stationary;
    private final Map<Long,List<BlockPos>> chunks = new HashMap<>();
    private final Map<BlockPos,Integer> owners = new HashMap<>();

    boolean covers(Collection<BlockPos> remaining){return targets.containsAll(remaining);}
    int owner(BlockPos p){return owners.getOrDefault(p,-1);}
    double radiusAt(int i){return raised.get(i) ? upperRadius : radius;}
    /** Keep the planned flight up to the last work in this load, including any necessary native stand. */
    LayerRoute.Route prefixRoute(Set<BlockPos> cells){
        int last=-1;
        for(var p:cells)last=Math.max(last,owner(p));
        if(last<0)return new LayerRoute.Route(List.of(),0);
        var path=new ArrayList<>(route.stops().subList(0,last+1));
        if(sweeping){
            var a=last==0?start:path.get(last-1);var b=path.get(last);
            double until=0;
            for(var p:batches.get(last))if(cells.contains(p)){
                if(stationary.contains(p)){until=1;break;}
                var w=LayerSweep.window(a,b,point(p),radiusAt(last));
                if(w!=null)until=Math.max(until,(w.enter()+w.leave())*.5);
            }
            path.set(last,LayerSweep.at(a,b,until));
        }
        return new LayerRoute.Route(List.copyOf(path),length(start,path));
    }
    List<BlockPos> near(double x,double z,double r){
        var result=new ArrayList<BlockPos>();
        for(int cx=(int)Math.floor(x-r)>>4;cx<=(int)Math.floor(x+r)>>4;cx++)
            for(int cz=(int)Math.floor(z-r)>>4;cz<=(int)Math.floor(z+r)>>4;cz++)
                result.addAll(chunks.getOrDefault(key(cx,cz),List.of()));
        return result;
    }
    private Set<BlockPos> along(Point a,Point b,double r){
        var cells=new LinkedHashSet<BlockPos>();
        int steps=Math.max(1,(int)Math.ceil(a.distance(b)/16));
        for(int i=0;i<steps;i++){
            var p=LayerSweep.at(a,b,(i+.5)/steps);
            cells.addAll(near(p.x(),p.z(),r+a.distance(b)/(2*steps)));
        }
        return cells;
    }

    LayerWorkRoute(Collection<BlockPos> cells,Point from,double radius){
        this(cells,from,radius,false,Set.of(),Set.of(),0,radius,0);
    }

    LayerWorkRoute(Collection<BlockPos> cells,Point from,double radius,boolean sweeping,Set<BlockPos> parked,
                   Set<BlockPos> tall,double clearance,double upperRadius,double lift){
        this(cells,from,radius,sweeping,parked,tall,clearance,upperRadius,lift,0);
    }

    LayerWorkRoute(Collection<BlockPos> cells,Point from,double radius,boolean sweeping,Set<BlockPos> parked,
                   Set<BlockPos> tall,double clearance,double upperRadius,double lift,double entryOffset){
        this.radius=radius;this.start=from;this.upperRadius=upperRadius;this.sweeping=sweeping;
        this.lift=lift;
        this.targets=Set.copyOf(cells);this.stationary=Set.copyOf(parked);
        var ordered=cells.stream().sorted(Comparator.<BlockPos>comparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX)).toList();
        for(var p:ordered)chunks.computeIfAbsent(key(p.getX()>>4,p.getZ()>>4),k->new ArrayList<>()).add(p);
        for(var p:tall)if(!targets.contains(p))chunks.computeIfAbsent(key(p.getX()>>4,p.getZ()>>4),k->new ArrayList<>()).add(p);
        var points=ordered.stream().map(LayerWorkRoute::point).toList();
        var parkedPoints=new HashSet<Point>();parked.forEach(p->parkedPoints.add(point(p)));
        var nominal=sweeping ? LayerSweep.plan(points,parkedPoints,from,radius,tall.isEmpty()) : LayerRoute.plan(points,from,radius,4);
        var path=new ArrayList<Point>();
        var a=from;
        for(var b:nominal.stops()){
            if(!sweeping||tall.isEmpty())append(path,b,false,parked);
            else {
                var windows=new ArrayList<LayerSweep.Window>();
                for(var p:along(a,b,clearance))if(tall.contains(p)){
                    var w=LayerSweep.window(a,b,point(p),clearance);
                    if(w!=null)windows.add(w);
                }
                windows.sort(Comparator.comparingDouble(LayerSweep.Window::enter));
                double cursor=0;
                for(int i=0;i<windows.size();){
                    double lo=windows.get(i).enter(),hi=windows.get(i++).leave();
                    while(i<windows.size() && windows.get(i).enter()<=hi+1e-7)hi=Math.max(hi,windows.get(i++).leave());
                    if(lo>cursor+1e-7)append(path,LayerSweep.at(a,b,lo),false,parked);
                    var entry=LayerSweep.at(a,b,lo);var end=LayerSweep.at(a,b,hi);
                    var nearby=along(entry,end,Math.max(radius,clearance));
                    var side=lowBypass(entry,end,nearby,tall,parked,clearance,radius);
                    double sideCost=LayerSweep.passSeconds(length(entry,side),0,0,0);
                    // Cover the sliver that a locally shortened interaction radius would leave behind.
                    var fringe=new ArrayList<Point>();var nativeFringe=new HashSet<Point>();
                    for(var p:nearby){
                        if(!targets.contains(p)||owners.containsKey(p))continue;
                        var target=point(p);
                        if(usable(entry,end,target,radius,parked.contains(p)) && !usable(entry,end,target,upperRadius,parked.contains(p))){
                            fringe.add(target);if(parked.contains(p))nativeFringe.add(target);
                        }
                    }
                    var upper=new ArrayList<Point>();
                    if(upperRadius>0 && !fringe.isEmpty())upper.addAll(LayerSweep.plan(fringe,nativeFringe,entry,upperRadius).stops());
                    upper.add(end);
                    if(!side.isEmpty() && (upperRadius<=0 || sideCost<=LayerSweep.passSeconds(length(entry,upper),0,0,0)+2*transitionSeconds(lift))){
                        for(var q:side)append(path,q,false,parked);
                    }else for(var q:upper)append(path,q,true,parked);
                    cursor=hi;
                }
                if(cursor<1-1e-7||windows.isEmpty())append(path,b,false,parked);
            }
            a=b;
        }
        // A split may remove the only native stop at the end of an originally overlapping interval.
        for(var p:ordered)if(!owners.containsKey(p)){
            var last=path.isEmpty()?from:path.getLast();
            boolean high=!tall.isEmpty()&&upperRadius>0;
            append(path,LayerSweep.nearest(last,point(p),high?upperRadius:radius),high,parked);
        }
        if(sweeping && !tall.isEmpty() && upperRadius>0){
            var upperPath=LayerSweep.plan(points,parkedPoints,from,upperRadius).stops();
            if(travelSeconds(from,upperPath,Collections.nCopies(upperPath.size(),true),entryOffset)<travelSeconds(from,path,raised,entryOffset)){
                path.clear();raised.clear();batches.clear();owners.clear();
                for(var stop:upperPath)append(path,stop,true,parked);
            }
        }
        route=new LayerRoute.Route(List.copyOf(path),length(from,path));
    }

    private static double transitionSeconds(double height){
        return (2*GhastFlight.COAST_TICKS+GhastFlight.SETTLE_TICKS)/20+height/VERTICAL_BLOCKS_PER_SECOND;
    }
    private double heightSeconds(List<Boolean> heights,int first,double entryOffset){
        if(first>=heights.size())return 0;
        double adjustment=Math.abs((heights.get(first)?lift:0)-entryOffset);
        double seconds=adjustment>GhastFlight.ARRIVAL_RADIUS?transitionSeconds(adjustment):0;
        for(int leg=first+1;leg<heights.size();leg++)if(!heights.get(leg).equals(heights.get(leg-1)))seconds+=transitionSeconds(lift);
        return seconds;
    }
    private double travelSeconds(Point from,List<Point> path,List<Boolean> heights,double entryOffset){
        double seconds=heightSeconds(heights,0,entryOffset);
        var previous=from;var start=from;
        for(var end:path){
            seconds+=LayerSweep.passSeconds(start.distance(end),0,LayerSweep.turn(previous,start,end),0);
            previous=start;start=end;
        }
        return seconds;
    }

    private static double length(Point start,List<Point> path){
        double sum=0;for(var p:path){sum+=start.distance(p);start=p;}return sum;
    }
    private List<Point> lowBypass(Point a,Point b,Collection<BlockPos> nearby,Set<BlockPos> tall,Set<BlockPos> parked,
                                  double clearance,double r){
        double length=a.distance(b);
        if(length<1e-6)return List.of();
        double dx=(a.z()-b.z())/length,dz=(b.x()-a.x())/length;
        for(double d: new double[]{clearance+.25,-clearance-.25,2*clearance+.25,-2*clearance-.25}){
            var path=List.of(new Point(a.x()+dx*d,a.z()+dz*d),new Point(b.x()+dx*d,b.z()+dz*d),b);
            var from=a;boolean clear=true;
            for(var to:path){
                for(var p:along(from,to,clearance))if(tall.contains(p)&&LayerSweep.window(from,to,point(p),clearance-1e-5)!=null){clear=false;break;}
                if(!clear)break;from=to;
            }
            if(!clear)continue;
            for(var p:nearby){
                if(!targets.contains(p)||owners.containsKey(p))continue;
                var cell=point(p);boolean park=parked.contains(p);
                if(!usable(a,b,cell,r,park))continue;
                from=a;boolean covered=false;
                for(var to:path){if(usable(from,to,cell,r,park)){covered=true;break;}from=to;}
                if(!covered){clear=false;break;}
            }
            if(clear)return path;
        }
        return List.of();
    }
    private boolean usable(Point a,Point b,Point p,double r,boolean parked){
        if(r<=0)return false;
        return !sweeping||parked ? p.distance(b)<=r+1e-7 : LayerSweep.window(a,b,p,r)!=null;
    }
    private void append(List<Point> path,Point end,boolean high,Set<BlockPos> parked){
        var a=path.isEmpty()?start:path.getLast();
        if(!path.isEmpty() && a.distance(end)<1e-7 && raised.getLast()==high)return;
        double r=high?upperRadius:radius;
        var batch=new ArrayList<BlockPos>();
        var deadlines=new HashMap<BlockPos,Double>();
        if(r>0)for(var p:sweeping?along(a,end,r):near(end.x(),end.z(),r)){
            if(!targets.contains(p)||owners.containsKey(p))continue;
            var window=LayerSweep.window(sweeping?a:end,end,point(p),r);
            if(window==null || parked.contains(p) && point(p).distance(end)>r+1e-7)continue;
            owners.put(p,path.size());batch.add(p);deadlines.put(p,parked.contains(p)?1:window.leave());
        }
        batch.sort(Comparator.<BlockPos>comparingDouble(deadlines::get)
            .thenComparingDouble(p->a.distance(point(p)))
            .thenComparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX));
        path.add(end);raised.add(high);batches.add(batch);
    }
    /** Choose the least extra horizontal travel among all future passes and an open-ended final visit. */
    int revisit(Point from,Point target,int first,double currentRadius,List<Point> path){
        double best=Double.POSITIVE_INFINITY;int at=path.size();Point a=from;
        for(int i=first;i<path.size();i++){
            var b=path.get(i);double r=i==first?currentRadius:radiusAt(i);
            if(r<=0){a=b;continue;}
            if(LayerSweep.window(a,b,target,r)!=null)return i;
            double direct=a.distance(b);
            if(a.distance(target)+target.distance(b)-2*r-direct<best){
                var stand=LayerSweep.detour(a,b,target,r);
                double extra=a.distance(stand)+stand.distance(b)-direct;
                if(extra<best){best=extra;at=i;}
            }
            a=b;
        }
        double lastRadius=path.isEmpty()?currentRadius:radiusAt(path.size()-1);
        return lastRadius>0 && Math.max(0,a.distance(target)-lastRadius)<best ? path.size() : at;
    }
    double remainingSeconds(Point from,int first,Set<BlockPos> pending,double entryOffset){
        double seconds=heightSeconds(raised,first,entryOffset);int counted=0;
        Point previous=from,a=from;
        for(int i=first;i<batches.size();i++){
            var end=route.stops().get(i);int blocks=0,nativeClicks=0;
            for(var p:batches.get(i))if(pending.contains(p)){blocks++;if(stationary.contains(p))nativeClicks++;}
            seconds+=LayerSweep.passSeconds(a.distance(end),blocks,LayerSweep.turn(previous,a,end),nativeClicks);
            counted+=blocks;previous=a;a=end;
        }
        return seconds+LayerSweep.passSeconds(0,Math.max(0,pending.size()-counted),0,0);
    }
    private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    static Point point(BlockPos p){return new Point(p.getX()+.5,p.getZ()+.5);}
    LayerRoute.Route route(){return route;}
}
