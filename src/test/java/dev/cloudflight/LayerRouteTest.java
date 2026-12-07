package dev.cloudflight;

import dev.cloudflight.building.LayerRoute;
import dev.cloudflight.building.LayerRoute.Point;
import java.util.ArrayList;
import java.util.List;

public final class LayerRouteTest {
    public static void main(String[] args) {
        Point start=new Point(-107.5,43.5);
        if (!LayerRoute.plan(List.of(),start,5,4).stops().isEmpty()) throw new AssertionError("empty layer");
        var close=LayerRoute.plan(List.of(start,new Point(-105,44)),start,5,4);
        if (close.distance()!=0 || !close.stops().equals(List.of(start))) throw new AssertionError("print from current position");
        List<Point> blocks=new ArrayList<>();
        for (int x=-132;x<-78;x++) for (int z=20;z<71;z++) blocks.add(new Point(x+.5,z+.5));
        var route=LayerRoute.plan(blocks,start,5,4);
        if (route.stops().size()>=100) throw new AssertionError("dense layer visited too many positions");
        for (Point p:blocks) if (route.stops().stream().noneMatch(s->s.distance(p)<=5)) throw new AssertionError("gap");
        Point last=start; double sum=0;
        for (Point p:route.stops()) { sum+=last.distance(p); last=p; }
        if (Math.abs(sum-route.distance())>.000001) throw new AssertionError("distance");
        if(!route.equals(LayerRoute.plan(blocks,start,5,4))) throw new AssertionError("non-deterministic");
        var random=new java.util.Random(43);
        for(int round=0;round<12;round++) {
            List<Point> sparse=new ArrayList<>();
            for(int i=0;i<80;i++)sparse.add(new Point(-170+random.nextInt(90),-90+random.nextInt(70)));
            double radius=1.5+round*.3;var planned=LayerRoute.plan(sparse,start,radius,4);
            for(Point point:sparse)if(planned.stops().stream().noneMatch(stop->stop.distance(point)<=radius+1e-7))
                throw new AssertionError("staggered coverage gap at negative coordinates");
            if(!planned.equals(LayerRoute.plan(sparse,start,radius,4)))throw new AssertionError("sparse route not deterministic");
        }
        var stops=List.of(new Point(0,0),new Point(20,0),new Point(10,0));
        var ready=List.of(new Point(10.5,0),new Point(20.5,0));
        int selected=LayerRoute.readyStop(stops,1,ready,new Point(0,0),2);
        if(selected!=2)throw new AssertionError("nearest remaining stop with carried material did not get priority");
        if(LayerRoute.readyStop(stops,1,List.of(new Point(0,0)),new Point(0,0),2)!=-1)throw new AssertionError("visited stop selected again");
        if(LayerRoute.readyStop(stops,stops.size(),ready,start,2)!=-1 || LayerRoute.readyStop(stops,0,List.of(),start,2)!=-1)throw new AssertionError("empty ready route invented a stop");
        var reordered=new ArrayList<>(stops);java.util.Collections.swap(reordered,1,selected);
        if(!new java.util.HashSet<>(stops).equals(new java.util.HashSet<>(reordered)))throw new AssertionError("material priority dropped uncovered work");
        System.out.println("Passed empty, stationary, dense coverage, distance and deterministic route checks");
    }
}
