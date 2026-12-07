package dev.cloudflight.building;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Horizontal stop planning for one Y layer. Positions are eye projections, in block units. */
public final class LayerRoute {
    public record Point(double x, double z) {
        public double distance(Point other) { return Math.hypot(x - other.x, z - other.z); }
    }
    public record Route(List<Point> stops, double distance) {}
    private record Tile(int x, int z) {}
    private record Patch(Tile tile, Point center, List<Point> blocks) {}

    private LayerRoute() {}

    /** Select a remaining stop that can use carried material, without deleting any other stops. */
    public static int readyStop(List<Point> stops,int first,List<Point> ready,Point from,double radius){
        if(first<0 || first>stops.size() || !Double.isFinite(radius) || radius<=0)throw new IllegalArgumentException("无效的工位范围");
        int best=-1;double distance=Double.POSITIVE_INFINITY;
        for(int i=first;i<stops.size();i++){
            var stop=stops.get(i);double gap=from.distance(stop);
            if(gap<distance && ready.stream().anyMatch(p->p.distance(stop)<=radius)){best=i;distance=gap;}
        }
        return best;
    }

    public static Route plan(List<Point> targets, Point start, double horizontalReach, double stopCostBlocks) {
        if (!Double.isFinite(horizontalReach) || horizontalReach <= 0 || !Double.isFinite(stopCostBlocks) || stopCostBlocks < 0)
            throw new IllegalArgumentException("无效的工位半径或停靠成本");
        if (targets.isEmpty()) return new Route(List.of(), 0);
        // A square of this size fits inside the reach disk, including the farthest corner.
        double side = horizontalReach * Math.sqrt(2);
        double minX = targets.stream().mapToDouble(Point::x).min().orElseThrow();
        double minZ = targets.stream().mapToDouble(Point::z).min().orElseThrow();
        Map<Tile, List<Point>> tiles = new HashMap<>();
        for (Point p : targets) {
            Tile tile = new Tile((int)Math.floor((p.x - minX) / side), (int)Math.floor((p.z - minZ) / side));
            tiles.computeIfAbsent(tile, ignored -> new ArrayList<>()).add(p);
        }
        List<Patch> patches = new ArrayList<>();
        tiles.forEach((tile, blocks) -> {
            var xs = blocks.stream().mapToDouble(Point::x).summaryStatistics();
            var zs = blocks.stream().mapToDouble(Point::z).summaryStatistics();
            patches.add(new Patch(tile, new Point((xs.getMin()+xs.getMax())/2, (zs.getMin()+zs.getMax())/2), blocks));
        });
        Route best=order(patches,start,horizontalReach,stopCostBlocks);
        // Staggered circles cover broad floors with fewer stops. Keep the square route as a fallback.
        for(boolean swap:List.of(false,true))for(double ox:new double[]{0,.5})for(double oz:new double[]{0,.5}) {
            Route candidate=order(triangular(targets,minX,minZ,horizontalReach,swap,ox,oz),start,horizontalReach,stopCostBlocks);
            if(candidate.distance+candidate.stops.size()*stopCostBlocks<best.distance+best.stops.size()*stopCostBlocks-1e-8)best=candidate;
        }
        return best;
    }

    private static Route order(List<Patch> patches,Point start,double horizontalReach,double stopCostBlocks) {
        Route best = null;
        for (boolean swap : List.of(false, true)) {
            for (int rows : new int[]{1,-1}) for (int first : new int[]{1,-1}) {
                patches.sort(Comparator.<Patch>comparingInt(p -> rows * row(p, swap))
                    .thenComparingInt(p -> first * ((row(p, swap) & 1) == 0 ? 1 : -1) * col(p, swap)));
                List<Point> stops = new ArrayList<>();
                Point last = start;
                double distance = 0;
                for (Patch patch : patches) {
                    Point previous = last;
                    if (!patch.blocks.stream().allMatch(p -> p.distance(previous) <= horizontalReach)) {
                        last = patch.center;
                        distance += previous.distance(last);
                    }
                    if (stops.isEmpty() || !stops.getLast().equals(last)) stops.add(last);
                }
                if (best == null || distance + stops.size() * stopCostBlocks < best.distance + best.stops.size() * stopCostBlocks)
                    best = new Route(List.copyOf(stops), distance);
            }
        }
        // Sparse patches can leave a long crossing between rows. Reorder existing stops,
        // retaining their coverage and a first stop at the current location when present.
        var stops=new ArrayList<>(best.stops);
        int first=stops.getFirst().equals(start)?1:0;
        for (int pass=0;pass<2;pass++) {
            for (int i=first;i+1<stops.size();i++) {
                Point from=i==0?start:stops.get(i-1), a=stops.get(i);
                double saving=0;
                int cut=i;
                for (int j=i+1;j<Math.min(stops.size(),i+17);j++) {
                    Point b=stops.get(j);
                    double gain=from.distance(a)-from.distance(b);
                    if(j+1<stops.size()) {
                        Point next=stops.get(j+1);
                        gain+=b.distance(next)-a.distance(next);
                    }
                    if(gain>saving+1e-8) { saving=gain; cut=j; }
                }
                if(cut>i) Collections.reverse(stops.subList(i,cut+1));
            }
        }
        double length=0;
        Point previous=start;
        for(Point stop:stops) { length+=previous.distance(stop); previous=stop; }
        return new Route(List.copyOf(stops),length);
    }

    private static List<Patch> triangular(List<Point> targets,double minX,double minZ,double radius,boolean swap,double ox,double oz) {
        double stepX=Math.sqrt(3)*radius,stepZ=1.5*radius,x0=swap?minZ:minX,z0=swap?minX:minZ;
        Map<Tile,List<Point>> tiles=new HashMap<>();Map<Tile,Point> centers=new HashMap<>();
        for(Point p:targets) {
            double x=swap?p.z:p.x,z=swap?p.x:p.z,best=Double.POSITIVE_INFINITY;
            int row0=(int)Math.round((z-z0)/stepZ-oz);Tile tile=null;Point center=null;
            for(int row=row0-1;row<=row0+1;row++) {
                int col=(int)Math.round((x-x0)/stepX-ox-(row&1)*.5);
                double cx=x0+(col+ox+(row&1)*.5)*stepX,cz=z0+(row+oz)*stepZ;
                double gap=(cx-x)*(cx-x)+(cz-z)*(cz-z);
                if(gap<best){best=gap;tile=new Tile(col,row);center=swap?new Point(cz,cx):new Point(cx,cz);}
            }
            tiles.computeIfAbsent(tile,ignored->new ArrayList<>()).add(p);centers.put(tile,center);
        }
        List<Patch> patches=new ArrayList<>();
        tiles.forEach((tile,blocks)->{
            var xs=blocks.stream().mapToDouble(Point::x).summaryStatistics();var zs=blocks.stream().mapToDouble(Point::z).summaryStatistics();
            Point midpoint=new Point((xs.getMin()+xs.getMax())/2,(zs.getMin()+zs.getMax())/2);
            Point center=blocks.stream().allMatch(p->p.distance(midpoint)<=radius)?midpoint:centers.get(tile);
            patches.add(new Patch(tile,center,blocks));
        });
        return patches;
    }

    private static int row(Patch p, boolean swap) { return swap ? p.tile.x : p.tile.z; }
    private static int col(Patch p, boolean swap) { return swap ? p.tile.z : p.tile.x; }
}
