package dev.cloudflight.building;

import java.util.*;
import dev.cloudflight.building.LayerRoute.Point;
import dev.cloudflight.building.LayerRoute.Route;

/** Paths of the rider's eye projection through the interaction disks of one layer. */
final class LayerSweep {
    private static final double EPS = 1e-7;
    // At normal speed the mount coasts about 3.4 blocks. Include input latency and the start of the turn.
    static final double TURN_ZONE=5;
    record Window(double enter, double leave) {}
    private record Row(double across, double low, double high) {}
    private record Strip(Point entry, Point exit, double cost, Strip previous) {}
    private record Axis(double dx,double dz,double scale) {
        Axis(double dx,double dz){this(dx,dz,1/Math.hypot(dx,dz));}
        Point project(Point p){return new Point((dx*p.x()+dz*p.z())*scale,(dx*p.z()-dz*p.x())*scale);}
        Point world(Point p){return new Point((dx*p.x()-dz*p.z())*scale,(dz*p.x()+dx*p.z())*scale);}
    }
    private static final List<Axis> AXES=List.of(new Axis(1,0),new Axis(0,1),new Axis(1,1),new Axis(1,-1),
        new Axis(2,1),new Axis(2,-1),new Axis(1,2),new Axis(1,-2));

    static double radius(double reach, double vertical, double margin) {
        return Math.sqrt(Math.max(0, reach * reach - vertical * vertical)) - margin;
    }

    static Point at(Point a, Point b, double t) {
        return new Point(a.x() + (b.x() - a.x()) * t, a.z() + (b.z() - a.z()) * t);
    }

    static Point nearest(Point from, Point center, double radius) {
        double d = from.distance(center);
        return d <= radius ? from : at(from, center, (d - radius) / d);
    }

    /** Minimum extra distance for one disk and a fixed onward waypoint in clear, level space. */
    static Point detour(Point from,Point next,Point center,double radius){
        if(from.distance(center)<=radius || next==null)return nearest(from,center,radius);
        var hit=window(from,next,center,radius);
        if(hit!=null)return at(from,next,hit.enter);
        double begin=Math.atan2(from.z()-center.z(),from.x()-center.x());
        double end=Math.atan2(next.z()-center.z(),next.x()-center.x());
        double span=Math.IEEEremainder(end-begin,2*Math.PI);
        // The segment misses the disk. The shortest broken line touches the arc facing it.
        double low=0,high=1;
        for(int i=0;i<36;i++){
            double l=(2*low+high)/3,r=(low+2*high)/3;
            var a=circle(center,radius,begin+span*l);var b=circle(center,radius,begin+span*r);
            if(from.distance(a)+a.distance(next)<=from.distance(b)+b.distance(next))high=r;else low=l;
        }
        return circle(center,radius,begin+span*(low+high)*.5);
    }
    private static Point circle(Point c,double r,double angle){return new Point(c.x()+r*Math.cos(angle),c.z()+r*Math.sin(angle));}

    /** Fractions of the segment at which this block is reachable, including a stationary visit. */
    static Window window(Point a, Point b, Point center, double radius) {
        double dx = b.x() - a.x(), dz = b.z() - a.z(), length = Math.hypot(dx, dz);
        if (length < EPS) return a.distance(center) <= radius + EPS ? new Window(0, 1) : null;
        double x = center.x() - a.x(), z = center.z() - a.z();
        double along = (x * dx + z * dz) / length, across = (x * dz - z * dx) / length;
        if (Math.abs(across) > radius + EPS) return null;
        double chord = Math.sqrt(Math.max(0, radius * radius - across * across));
        double low = Math.max(0, (along - chord) / length), high = Math.min(1, (along + chord) / length);
        return low <= high + EPS ? new Window(Math.min(1, low), Math.max(0, high)) : null;
    }

    static double turn(Point a, Point b, Point c) {
        double d = a.distance(b) * b.distance(c);
        if (d < EPS) return 0;
        return Math.acos(Math.clamp(((b.x()-a.x())*(c.x()-b.x()) + (b.z()-a.z())*(c.z()-b.z())) / d, -1, 1));
    }

    /** Horizontal distance left before a currently reachable cell leaves this pass or its continuation. */
    static double untilExit(Point a,Point b,Point onward,Point cell,double radius){
        var hit=window(a,b,cell,radius);
        if(hit==null)return 0;
        double d=a.distance(b);
        if(hit.leave()<1-EPS)return d*hit.leave();
        if(onward==null)return Double.POSITIVE_INFINITY;
        var next=window(b,onward,cell,radius);
        if(next==null)return d;
        return next.leave()<1-EPS?d+b.distance(onward)*next.leave():Double.POSITIVE_INFINITY;
    }

    static double segmentGap(Point p,Point from,Point to){
        double x=to.x()-from.x(),z=to.z()-from.z(),squared=x*x+z*z;
        double t=squared<EPS?0:Math.clamp(((p.x()-from.x())*x+(p.z()-from.z())*z)/squared,0,1);
        return p.distance(at(from,to,t));
    }

    /** A coasting mount travels about ten ticks of velocity; allow two more ticks for riding input. */
    static double turnSpeed(double angle,double distance,double velocity,double room){
        if(angle<1e-6 || distance>TURN_ZONE)return .34;
        double sideways=Math.sin(Math.min(angle,Math.PI/2));
        double atTurn=Math.min(.34,Math.max(.05,room/(12*sideways)));
        // Carrying full forward momentum into a reversal costs time even in open air.
        if(angle>Math.PI/2)atTurn=Math.min(atTurn,Math.max(.08,.34*Math.sin(angle)));
        return Math.min(.34,atTurn+.09*Math.max(0,distance-.2-2*velocity));
    }

    static double turnLead(double angle,double velocity,double room,double nextLength){
        if(angle<1e-6 || angle>Math.PI/2+1e-6)return 0;
        double coast=12*velocity;
        if(room<coast*Math.sin(angle))return 0;
        // Tangent distance for rounding this corner, bounded by the checked area and the next leg.
        return Math.min(room,Math.min(nextLength*.25,coast*Math.tan(angle*.5)));
    }

    static Route plan(List<Point> cells, Set<Point> parked, Point start, double radius) {
        return plan(cells,parked,start,radius,false);
    }

    static Route plan(List<Point> cells, Set<Point> parked, Point start, double radius, boolean compareGap) {
        if (cells.isEmpty()) return new Route(List.of(), 0);
        Point far = Collections.max(cells, Comparator.comparingDouble(start::distance));
        Point end = nearest(start, far, radius);
        if (cells.stream().allMatch(p -> window(start, end, p, radius) != null))
            return route(start, parking(List.of(end), parked, start, radius));
        // A narrow wing can have any bearing, including when the rider approaches from its side.
        var corridor=singlePass(cells,start,radius);
        if(!corridor.isEmpty())return route(start,parking(corridor,parked,start,radius));
        var columns=new TreeMap<Double,List<Point>>();
        for(var p:cells)columns.computeIfAbsent(p.x(),k->new ArrayList<>()).add(p);
        var fallback = LayerRoute.plan(cells, start, radius, 4);
        Route best = route(start, parking(fallback.stops(), parked, start, radius));
        double score = cost(best,start,columns,parked,radius,cells.size());
        for (var axis : AXES) {
            var spans = new TreeMap<Double, DoubleSummaryStatistics>();
            for (var p : cells) {
                var q=axis.project(p);
                spans.computeIfAbsent(q.z(),k->new DoubleSummaryStatistics()).accept(q.x());
            }
            var rows = new ArrayList<Row>();
            spans.forEach((k, span) -> rows.add(new Row(k, span.getMin(), span.getMax())));
            for (int direction = 0; direction < 2; direction++) {
                var path = strips(rows,axis.project(start),radius).stream().map(axis::world).toList();
                var candidate = route(start, parking(path, parked, start, radius));
                double value = cost(candidate,start,columns,parked,radius,cells.size());
                if (value < score-EPS || Math.abs(value-score)<=EPS && candidate.distance()<best.distance()) { best = candidate; score = value; }
                Collections.reverse(rows);
            }
        }
        var path=new ArrayList<Point>();path.add(start);
        for(var endPoint:best.stops()){
            while(path.size()>=2 && canSkip(path.get(path.size()-2),path.getLast(),endPoint,columns,radius))
                path.removeLast();
            path.add(endPoint);
        }
        if(path.size()!=best.stops().size()+1){
            var shorter=route(start,parking(path.subList(1,path.size()),parked,start,radius));
            double value=cost(shorter,start,columns,parked,radius,cells.size());
            if(value<=score+EPS){best=shorter;score=value;}
        }
        if(!compareGap || !parked.isEmpty())return best;
        var alternative=splitAtGap(best,cells,columns,start,radius);
        if(alternative==null)return best;
        // LayerWorkRoute.append coalesces adjacent equal waypoints. Score those same turns.
        var original=coalesced(start,best);
        var split=coalesced(start,alternative);
        return cost(split,start,columns,parked,radius,cells.size())<cost(original,start,columns,parked,radius,cells.size())-EPS ? split : best;
    }

    private static Route coalesced(Point start,Route route){
        var stops=new ArrayList<Point>();
        for(var p:route.stops())if(stops.isEmpty() || stops.getLast().distance(p)>=EPS)stops.add(p);
        return route(start,stops);
    }

    /** One extra candidate for an internal gap wider than a working diameter. Never split recursively. */
    private static Route splitAtGap(Route original,List<Point> cells,NavigableMap<Double,List<Point>> columns,Point start,double r){
        double longest=2*r;
        Point cut=null,from=start;
        Axis axis=null;
        for(var end:original.stops()){
            double length=from.distance(end);
            if(length>longest){
                var windows=new ArrayList<Window>();
                for(var column:columns.subMap(Math.min(from.x(),end.x())-r-EPS,true,Math.max(from.x(),end.x())+r+EPS,true).values())
                    for(var p:column){
                        var w=window(from,end,p,r);
                        if(w!=null)windows.add(w);
                    }
                windows.sort(Comparator.comparingDouble(Window::enter));
                double leave=-1;
                for(var w:windows){
                    if(leave>=0 && (w.enter-leave)*length>longest){
                        longest=(w.enter-leave)*length;
                        cut=at(from,end,(leave+w.enter)*.5);
                        axis=new Axis(end.x()-from.x(),end.z()-from.z());
                    }
                    leave=Math.max(leave,w.leave);
                }
            }
            from=end;
        }
        if(cut==null)return null;
        double boundary=axis.project(cut).x();
        boolean left=axis.project(start).x()<=boundary;
        var first=new ArrayList<Point>();var second=new ArrayList<Point>();
        for(var p:cells)((axis.project(p).x()<=boundary)==left?first:second).add(p);
        if(first.isEmpty() || second.isEmpty())return null;
        var stops=new ArrayList<>(plan(first,Set.of(),start,r).stops());
        stops.addAll(plan(second,Set.of(),stops.getLast(),r).stops());
        return route(start,stops);
    }

    private static List<Point> singlePass(List<Point> cells,Point start,double radius){
        double meanX=0,meanZ=0,xx=0,xz=0,zz=0;int count=0;
        for(var p:cells){
            double dx=p.x()-meanX,dz=p.z()-meanZ;
            meanX+=dx/++count;meanZ+=dz/count;
            xx+=dx*(p.x()-meanX);xz+=dx*(p.z()-meanZ);zz+=dz*(p.z()-meanZ);
        }
        double angle=.5*Math.atan2(2*xz,xx-zz);
        var axis=new Axis(Math.cos(angle),Math.sin(angle));
        var bounds=new DoubleSummaryStatistics();
        for(var p:cells)bounds.accept(axis.project(p).z());
        if(bounds.getMax()-bounds.getMin()>2*radius)return List.of();
        double mid=(bounds.getMin()+bounds.getMax())*.5,lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        for(var p:cells){
            var q=axis.project(p);double across=q.z()-mid;
            double chord=Math.sqrt(Math.max(0,radius*radius-across*across));
            lo=Math.min(lo,q.x()+chord);hi=Math.max(hi,q.x()-chord);
        }
        if(lo>=hi)return List.of(axis.world(new Point((lo+hi)*.5,mid)));
        var a=axis.world(new Point(lo,mid));var b=axis.world(new Point(hi,mid));
        return start.distance(a)<=start.distance(b)?List.of(a,b):List.of(b,a);
    }

    /** Remove a bend only when its straight chord retains every block swept by the two legs. */
    private static boolean canSkip(Point a,Point bend,Point b,NavigableMap<Double,List<Point>> columns,double r){
        if(window(a,b,bend,EPS)!=null)return true;
        double minX=Math.min(Math.min(a.x(),b.x()),bend.x())-r-EPS,maxX=Math.max(Math.max(a.x(),b.x()),bend.x())+r+EPS;
        double minZ=Math.min(Math.min(a.z(),b.z()),bend.z())-r-EPS,maxZ=Math.max(Math.max(a.z(),b.z()),bend.z())+r+EPS;
        for(var column:columns.subMap(minX,true,maxX,true).values())for(var p:column){
            if(p.z()<minZ || p.z()>maxZ || window(a,b,p,r)!=null)continue;
            if(window(a,bend,p,r)!=null || window(bend,b,p,r)!=null)return false;
        }
        return true;
    }

    private static Route route(Point start, List<Point> path) {
        double distance = 0;
        for (var p : path) { distance += start.distance(p); start = p; }
        return new Route(List.copyOf(path), distance);
    }

    // Coefficients for ordinary building from timed castle layers. The per-block term is residual
    // work while travelling; a dense pass must still allow at least one tenth of a second per click.
    static double passSeconds(double distance,int blocks,double turn,int parked){
        double moving=Math.max(.20412*distance+.06238*blocks,.10*blocks);
        return moving+.45*turn+(parked==0?0:.65+.12*parked);
    }
    static double receiptSeconds(int count,boolean first){
        return count<=0?0:(first?39.07:21.45)+(count-1)*21.45;
    }
    private static double cost(Route route,Point start,NavigableMap<Double,List<Point>> columns,Set<Point> parked,double radius,int total){
        double seconds=0;var served=new HashSet<Point>();var a=start;var previous=start;
        for(var end:route.stops()){
            int cells=0,stopped=0;
            var band=columns.subMap(Math.min(a.x(),end.x())-radius-EPS,true,Math.max(a.x(),end.x())+radius+EPS,true);
            for(var column:band.values())for(var p:column){
                if(served.contains(p))continue;
                boolean park=parked.contains(p);
                boolean reachable=park?p.distance(end)<=radius+EPS:window(a,end,p,radius)!=null;
                if(reachable){served.add(p);cells++;if(park)stopped++;}
            }
            seconds+=passSeconds(a.distance(end),cells,turn(previous,a,end),stopped);
            previous=a;a=end;
        }
        return served.size()==total?seconds:Double.POSITIVE_INFINITY;
    }

    private static List<Point> strips(List<Row> rows, Point start, double radius) {
        var endings = new ArrayList<List<Strip>>(rows.size());
        for (var row : rows) endings.add(new ArrayList<>());
        for (int first = 0; first < rows.size(); first++) {
            for (int last = first; last < rows.size(); last++) {
                var a = rows.get(first); var b = rows.get(last);
                if (Math.abs(b.across-a.across) > 2*radius) break;
                double mid = (a.across+b.across)*.5, left = Double.POSITIVE_INFINITY, right = Double.NEGATIVE_INFINITY;
                for (int j = first; j <= last; j++) {
                    var r = rows.get(j); double d = r.across-mid;
                    double chord = Math.sqrt(Math.max(0, radius*radius-d*d));
                    left = Math.min(left, r.low+chord);
                    right = Math.max(right, r.high-chord);
                }
                if (right <= left) left = right = (left+right)*.5;
                Point lo = new Point(left,mid);
                Point hi = new Point(right,mid);
                for (int reverse = 0; reverse < (lo.equals(hi) ? 1 : 2); reverse++) {
                    Point entry = reverse==0 ? lo : hi, exit = reverse==0 ? hi : lo;
                    Strip previous = null;
                    double approach = first==0 ? start.distance(entry) : Double.POSITIVE_INFINITY;
                    if (first>0) for (var p : endings.get(first-1)) {
                        double candidate = p.cost+p.exit.distance(entry);
                        if (candidate<approach) { previous=p; approach=candidate; }
                    }
                    endings.get(last).add(new Strip(entry, exit, approach+entry.distance(exit), previous));
                }
            }
        }
        var best = Collections.min(endings.getLast(), Comparator.comparingDouble(Strip::cost));
        var result = new ArrayDeque<Point>();
        for (var s=best; s!=null; s=s.previous) {
            if (result.isEmpty() || !s.exit.equals(result.getFirst())) result.addFirst(s.exit);
            if (!s.entry.equals(s.exit)) result.addFirst(s.entry);
        }
        return List.copyOf(result);
    }

    /** Along a pass, park at the earliest closing interval and serve all overlapping native clicks. */
    private static List<Point> parking(List<Point> path, Set<Point> parked, Point start, double radius) {
        if (parked.isEmpty()) return path;
        var remaining = new LinkedHashSet<>(parked);
        var result = new ArrayList<Point>();
        for (var end : path) {
            var windows = new ArrayList<Window>();
            for (var it=remaining.iterator(); it.hasNext();) {
                var w=window(start,end,it.next(),radius);
                if(w!=null) { windows.add(w); it.remove(); }
            }
            windows.sort(Comparator.comparingDouble(Window::leave));
            double covered = -1;
            for (var w : windows) if (w.enter>covered+EPS) {
                covered=w.leave;
                Point stop=at(start,end,covered);
                if(stop.distance(end)>EPS && (result.isEmpty() || result.getLast().distance(stop)>EPS))result.add(stop);
            }
            if(result.isEmpty() || result.getLast().distance(end)>EPS)result.add(end);
            start=end;
        }
        return result;
    }
}
