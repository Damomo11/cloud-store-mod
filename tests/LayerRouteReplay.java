import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import dev.cloudflight.building.LayerRoute;
import dev.cloudflight.building.LayerRoute.Point;

/** Read-only replay: snapshot, output, reach, optional baseline with fixed per-layer starts. */
public final class LayerRouteReplay {
    public static void main(String[] args)throws Exception {
        var gson=new GsonBuilder().setPrettyPrinting().create();
        var source=JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        double radius=Double.parseDouble(args[2]);
        JsonObject baseline=args.length>3?JsonParser.parseString(Files.readString(Path.of(args[3]))).getAsJsonObject():null;
        var layers=new TreeMap<Integer,List<Point>>();
        source.getAsJsonObject("layers").entrySet().forEach(e->{
            var points=new ArrayList<Point>();for(var element:e.getValue().getAsJsonArray()) {
                var row=element.getAsJsonArray();points.add(new Point(row.get(0).getAsDouble()+.5,row.get(2).getAsDouble()+.5));
            }layers.put(Integer.parseInt(e.getKey()),points);
        });
        Point start=new Point(layers.values().stream().flatMap(List::stream).mapToDouble(Point::x).min().orElseThrow(),
            layers.values().stream().flatMap(List::stream).mapToDouble(Point::z).min().orElseThrow());
        int stops=0,targets=0;double distance=0;var reports=new TreeMap<String,Object>();long begin=System.nanoTime();
        for(var layer:layers.entrySet()) {
            if(layer.getValue().isEmpty())continue;
            if(baseline!=null) {
                var row=baseline.getAsJsonObject("layers").getAsJsonObject(layer.getKey().toString());
                var pos=row.getAsJsonArray("start");start=new Point(pos.get(0).getAsDouble(),pos.get(1).getAsDouble());
            }
            var route=LayerRoute.plan(layer.getValue(),start,radius,4);
            for(var point:layer.getValue())if(route.stops().stream().noneMatch(s->s.distance(point)<=radius+1e-7))
                throw new AssertionError("Uncovered target in layer "+layer.getKey());
            reports.put(layer.getKey().toString(),Map.of("start",List.of(start.x(),start.z()),"targets",layer.getValue().size(),
                "stops",route.stops().size(),"distance",route.distance(),"cost",route.distance()+4*route.stops().size()));
            stops+=route.stops().size();distance+=route.distance();targets+=layer.getValue().size();start=route.stops().getLast();
        }
        var report=new LinkedHashMap<String,Object>();report.put("source",args[0]);report.put("radius",radius);report.put("targetCount",targets);
        report.put("stopCount",stops);report.put("distance",distance);report.put("cost",distance+4*stops);
        report.put("elapsedMs",(System.nanoTime()-begin)/1e6);report.put("uncoveredTargets",0);report.put("layers",reports);
        Files.writeString(Path.of(args[1]),gson.toJson(report));report.remove("layers");System.out.println(gson.toJson(report));
    }
}
