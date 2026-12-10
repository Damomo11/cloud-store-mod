package dev.cloudflight.building;

import java.util.*;
import dev.cloudflight.building.LayerRoute.Point;
import dev.cloudflight.building.LayerRoute.Route;

/** Paths of the rider's eye projection through the interaction disks of one layer. */
final class LayerSweep {
    private static final double EPS = 1e-7;
    record Window(double enter, double leave) {}
    private record Row(double across, double low, double high) {}
    private record Strip(Point entry, Point exit, double cost, Strip previous) {}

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

    /** Vanilla riding retains about .91 of horizontal speed per tick while coasting. */
    static double turnSpeed(double angle,double distance,double velocity){
        double cruise=.34;
        if(angle<=Math.PI/9)return cruise;
        double cos=Math.cos(angle/2);
        double atTurn=Math.max(.08,cruise*cos*cos);
        return Math.min(cruise,atTurn+.09*Math.max(0,distance-.2-2*velocity));
    }

    static Route plan(List<Point> cells, Set<Point> parked, Point start, double radius) {
        if (cells.isEmpty()) return new Route(List.of(), 0);
        Point far = Collections.max(cells, Comparator.comparingDouble(start::distance));
        Point end = nearest(start, far, radius);
        if (cells.stream().allMatch(p -> window(start, end, p, radius) != null))
            return route(start, parking(List.of(end), parked, start, radius));
        var columns=new TreeMap<Double,List<Point>>();
        for(var p:cells)columns.computeIfAbsent(p.x(),k->new ArrayList<>()).add(p);
        var fallback = LayerRoute.plan(cells, start, radius, 4);
        Route best = route(start, parking(fallback.stops(), parked, start, radius));
        double score = cost(best,start,columns,parked,radius);
        for (boolean transpose : List.of(false, true)) {
            var spans = new TreeMap<Double, DoubleSummaryStatistics>();
            for (var p : cells) spans.computeIfAbsent(transpose ? p.x() : p.z(), k -> new DoubleSummaryStatistics())
                    .accept(transpose ? p.z() : p.x());
            var rows = new ArrayList<Row>();
            spans.forEach((k, span) -> rows.add(new Row(k, span.getMin(), span.getMax())));
            for (int direction = 0; direction < 2; direction++) {
                var path = strips(rows, transpose, start, radius);
                var candidate = route(start, parking(path, parked, start, radius));
                double value = cost(candidate,start,columns,parked,radius);
                if (value < score) { best = candidate; score = value; }
                Collections.reverse(rows);
            }
        }
        return best;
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
    private static double cost(Route route,Point start,NavigableMap<Double,List<Point>> columns,Set<Point> parked,double radius){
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
        return seconds;
    }

    private static List<Point> strips(List<Row> rows, boolean transpose, Point start, double radius) {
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
                Point lo = transpose ? new Point(mid,left) : new Point(left,mid);
                Point hi = transpose ? new Point(mid,right) : new Point(right,mid);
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
