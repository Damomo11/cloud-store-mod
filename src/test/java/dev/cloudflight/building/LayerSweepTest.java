package dev.cloudflight.building;

import java.util.*;
import dev.cloudflight.building.LayerRoute.Point;
import net.minecraft.core.BlockPos;

/** Geometry checked independently of the planner's interval and ownership calculations. */
public final class LayerSweepTest {
    private static void check(boolean b,String detail){if(!b)throw new AssertionError(detail);}
    private static double gap(Point p,Point a,Point b){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),n=dx*dx+dz*dz;
        if(n==0)return p.distance(a);
        double t=Math.clamp(((p.x()-a.x())*dx+(p.z()-a.z())*dz)/n,0,1);
        return Math.hypot(p.x()-a.x()-t*dx,p.z()-a.z()-t*dz);
    }
    private static void verify(LayerWorkRoute work,Collection<BlockPos> cells,Set<BlockPos> parked){
        var found=new HashSet<BlockPos>();Point a=work.start;
        for(int i=0;i<work.batches.size();i++){
            var b=work.route().stops().get(i);
            for(var p:work.batches.get(i)){
                var center=LayerWorkRoute.point(p);
                double d=parked.contains(p)?b.distance(center):gap(center,a,b);
                check(d<=work.radiusAt(i)+1e-6,"unreachable "+p+" on leg "+i+" at "+d);
                check(found.add(p)&&work.owner(p)==i,"duplicate ownership "+p);
            }
            a=b;
        }
        check(found.equals(Set.copyOf(cells)),"unassigned cells");
    }
    // Optional full-projection replay with fixed starting positions from an earlier run.
    private static void replay(String snapshot,String baseline)throws Exception{
        var source=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(snapshot))).getAsJsonObject();
        var old=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(baseline))).getAsJsonObject();
        double r=old.get("radius").getAsDouble()-.25,total=0,reference=0;int count=0,layers=0;
        for(var e:old.getAsJsonObject("layers").entrySet()){
            var row=e.getValue().getAsJsonObject();var start=row.getAsJsonArray("start");
            var cells=new LinkedHashSet<BlockPos>();
            for(var entry:source.getAsJsonObject("layers").getAsJsonArray(e.getKey())){
                var p=entry.getAsJsonArray();cells.add(new BlockPos(p.get(0).getAsInt(),p.get(1).getAsInt(),p.get(2).getAsInt()));
            }
            var from=new Point(start.get(0).getAsDouble(),start.get(1).getAsDouble());
            var work=new LayerWorkRoute(cells,from,r,true,Set.of(),Set.of(),0,r,0);
            verify(work,cells,Set.of());count+=cells.size();layers++;total+=work.route().distance();reference+=row.get("distance").getAsDouble();
            if(e.getKey().equals("66"))System.out.printf(Locale.ROOT,"Tower Y66 geometry: %d cells, %.2f vs archived %.2f%n",cells.size(),work.route().distance(),row.get("distance").getAsDouble());
        }
        System.out.printf(Locale.ROOT,"Tower geometry: %d layers, %d cells, %.2f vs archived %.2f. All assigned cells verified.%n",layers,count,total,reference);
    }
    /** Replay the exported first layer using the actual starting eye, height and receipt slots. */
    private static void replayBatches(String file)throws Exception{
        var row=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(file))).getAsJsonObject();
        var start=row.getAsJsonArray("start");var from=new Point(start.get(0).getAsDouble(),start.get(1).getAsDouble());
        double r=LayerSweep.radius(row.get("reach").getAsDouble()-.25,row.get("vertical").getAsDouble(),.2);
        int y=row.get("layer").getAsInt(),slots=row.get("slots").getAsInt();
        var materials=new LinkedHashMap<BlockPos,String>();
        for(var cell:row.getAsJsonArray("cells")){
            var p=cell.getAsJsonArray();materials.put(new BlockPos(p.get(0).getAsInt(),y,p.get(1).getAsInt()),p.get(2).getAsString());
        }
        var route=new LayerWorkRoute(materials.keySet(),from,r,true,Set.of(),Set.of(),0,r,0);
        verify(route,materials.keySet(),Set.of());
        var cells=route.batches.stream().flatMap(Collection::stream).toList();
        var uses=cells.stream().map(p->Map.of(materials.get(p),1L)).toList();
        var have=new HashMap<String,Long>();row.getAsJsonObject("held").entrySet().forEach(e->have.put(e.getKey(),e.getValue().getAsLong()));
        int rounds=0;
        for(int first=0;first<cells.size();rounds++){
            var batch=LayerSupplyRoute.prefix(uses,first,have,slots,i->(int)((64-have.getOrDefault(i,0L)%64)%64),i->64,i->false);
            check(batch.end()>first,"no funded work");
            var exact=new TreeMap<String,Long>();
            for(var p:cells.subList(first,batch.end()))exact.merge(materials.get(p),1L,Long::sum);
            check(exact.equals(batch.demand()),"pickup did not match actual batch positions");
            if(first==0)System.out.println("First batch cells="+batch.end()+" slots="+slots+" materials="+exact);
            exact.forEach((item,n)->have.computeIfPresent(item,(k,v)->Math.max(0,v-n)));
            first=batch.end();
        }
        var a=from;var lanes=new ArrayList<Point>();
        for(var b:route.route().stops()){if(a.distance(b)>40)lanes.add(b);a=b;}
        System.out.printf(Locale.ROOT,"Y%d cells=%d batches=%d radius=%.3f path=%.2f logged=%.2f long passes=%s%n",
            y,cells.size(),rounds,r,route.route().distance(),row.get("loggedDistance").getAsDouble(),lanes);
    }
    public static void main(String[] args)throws Exception{
        var from=new Point(0,0);var center=new Point(10,0);
        check(LayerSweep.nearest(from,center,4).equals(new Point(6,0)),"radial approach");
        check(LayerSweep.detour(from,new Point(2,5),new Point(.5,.5),4).equals(from),"within range");
        check(LayerSweep.window(from,new Point(20,0),new Point(10,4),4)!=null,"tangent");
        check(LayerSweep.window(from,new Point(20,0),new Point(10,4.01),4)==null,"outside tangent");
        check(LayerSweep.radius(4,5,.3)<=0,"unreachable vertical offset");
        check(LayerSweep.untilExit(new Point(3,0),new Point(5,0),new Point(10,0),new Point(5,0),3)==5,
            "an intermediate waypoint shortened the click window");
        check(Double.isInfinite(LayerSweep.untilExit(from,new Point(2,0),new Point(2,1),from,4)),
            "a turn entirely inside reach was treated as a missed deadline");
        check(LayerSweep.turnSpeed(0,.01,.34,0)==.34 && LayerSweep.turnSpeed(Math.toRadians(15),.01,.34,5)==.34,
            "an ordinary waypoint cut cruise speed");
        check(LayerSweep.turnSpeed(Math.PI/2,5,.34,.75)==.34 && LayerSweep.turnSpeed(Math.PI/2,.2,.34,.75)<LayerSweep.turnSpeed(Math.PI/2,1.8,.34,.75),
            "corner braking was not limited to the necessary approach distance");
        check(LayerSweep.turnSpeed(Math.PI/4,.2,.34,5)==.34 && LayerSweep.turnSpeed(Math.PI/2,.2,.34,5)==.34,
            "open bends needlessly lost cruising speed");
        check(LayerSweep.turnSpeed(Math.PI/2,.2,.34,.75)<.1 && LayerSweep.turnSpeed(Math.PI,.2,.34,5)<.1,
            "a narrow corridor or reversal retained excessive forward speed");
        check(LayerSweep.turnLead(Math.PI/2,.3,5,12)==3 && LayerSweep.turnLead(Math.PI/2,.3,.75,12)==0
            && LayerSweep.turnLead(Math.PI,.3,5,12)==0 && LayerSweep.turnLead(Math.PI/2,.3,5,.4)<=.1,
            "turn anticipation exceeded the remaining clearance or skipped a short leg");
        var rnd=new Random(319);
        for(int trial=0;trial<75;trial++){
            var next=new Point(rnd.nextDouble()*30-15,rnd.nextDouble()*30-15);
            var c=new Point(rnd.nextDouble()*30-15,rnd.nextDouble()*30-15);
            double radius=1+rnd.nextDouble()*3;
            var q=LayerSweep.detour(from,next,c,radius);
            double best=Double.POSITIVE_INFINITY;
            for(int j=0;j<2048;j++){
                double angle=2*Math.PI*j/2048;
                var p=new Point(c.x()+radius*Math.cos(angle),c.z()+radius*Math.sin(angle));
                best=Math.min(best,from.distance(p)+p.distance(next));
            }
            check(q.distance(c)<=radius+1e-7&&from.distance(q)+q.distance(next)<=best+1e-5,"detour is longer than boundary oracle");
        }
        var dense=new ArrayList<BlockPos>();
        for(int x=0;x<54;x++)for(int z=0;z<51;z++)dense.add(new BlockPos(x,66,z));
        var sweep=new LayerWorkRoute(dense,from,4.4,true,Set.of(),Set.of(),0,4.4,0);
        verify(sweep,dense,Set.of());
        var baseline=new LayerWorkRoute(dense,from,4.4);
        check(sweep.route().distance()<baseline.route().distance(),"dense floor did not benefit from continuous passes");
        var wings=new ArrayList<BlockPos>();
        for(int x=0;x<14;x++)for(int z=0;z<20;z++){
            wings.add(new BlockPos(x,80,z));wings.add(new BlockPos(63-x,80,z));
        }
        var points=wings.stream().map(LayerWorkRoute::point).toList();
        var original=LayerSweep.plan(points,Set.of(),from,5);
        var divided=new LayerWorkRoute(wings,from,5,true,Set.of(),Set.of(),0,5,0);
        verify(divided,wings,Set.of());
        check(divided.route().distance()<original.distance()-20,"separated wings still require repeated empty crossings");
        var parkedWing=Set.of(points.getFirst());
        check(LayerSweep.plan(points,parkedWing,from,5,true).equals(LayerSweep.plan(points,parkedWing,from,5)),
            "gap candidate changed a mandatory parking route");
        // Start to one side of a diagonal wing. The approach and one straight pass cover its full width.
        for(int sign:new int[]{-1,1}){
            var wing=new ArrayList<BlockPos>();
            for(int x=0;x<60;x++)for(int edge=-4;edge<=4;edge++)wing.add(new BlockPos(x,144,sign*x+edge));
            var entry=new Point(-10,sign*12);
            var diagonal=new LayerWorkRoute(wing,entry,3.75,true,Set.of(),Set.of(),0,3.75,0);
            verify(diagonal,wing,Set.of());
            check(diagonal.route().stops().size()<=2,"clear diagonal wing was split into "+diagonal.route().stops().size()+" waypoints");
            var stands=Set.of(wing.get(174),wing.get(377));
            var nativeWing=new LayerWorkRoute(wing,entry,3.75,true,stands,Set.of(),0,3.75,0);
            verify(nativeWing,wing,stands);
        }
        var oblique=new ArrayList<BlockPos>();
        for(int x=0;x<90;x++)for(int edge=-2;edge<=2;edge++)oblique.add(new BlockPos(x,144,(int)Math.round(x*.37)+edge));
        var arbitrary=new LayerWorkRoute(oblique,new Point(-7,17),3.75,true,Set.of(),Set.of(),0,3.75,0);
        verify(arbitrary,oblique,Set.of());
        check(arbitrary.route().stops().size()<=2,"off-axis straight corridor became a staircase");
        var line=new ArrayList<BlockPos>();for(int x=0;x<36;x++)line.add(new BlockPos(x,0,0));
        var parked=Set.of(line.get(10),line.get(12));
        var local=new LayerWorkRoute(line,from,4,true,parked,Set.of(line.get(20)),3,2.5,.5);
        verify(local,line,parked);
        check(local.owner(line.get(10))==local.owner(line.get(12)),"overlapping native windows did not share a stand");
        var corner=new BlockPos(0,66,0);var cornerStand=Set.of(corner);
        var mixed=new LayerWorkRoute(dense,new Point(-6,.5),4.4,true,cornerStand,cornerStand,4.75,2.5,.5);
        verify(mixed,dense,cornerStand);
        check(mixed.raised.contains(true)&&mixed.raised.contains(false)&&!mixed.raised.getLast(),"local rise did not return to normal height: "+mixed.raised);
        for(int trial=0;trial<25;trial++){
            var cells=new LinkedHashSet<BlockPos>();var nativeCells=new HashSet<BlockPos>();var tall=new HashSet<BlockPos>();
            for(int j=0;j<70;j++){var p=new BlockPos(rnd.nextInt(44)-22,0,rnd.nextInt(30)-15);cells.add(p);if(j%9==0)nativeCells.add(p);if(j%15==0)tall.add(p);}
            var work=new LayerWorkRoute(cells,from,3.9,true,nativeCells,tall,2.4,2.7,.5);verify(work,cells,nativeCells);
        }
        var loop=List.of(new BlockPos(0,0,12),new BlockPos(18,0,12),new BlockPos(18,0,0));
        var future=new LayerWorkRoute(loop,from,2,false,Set.of(),Set.of(),0,2,0);
        var lastLeg=future.route().stops().getLast();
        check(future.revisit(from,lastLeg,0,2,future.route().stops())>0,"free future coverage became an immediate detour");
        check(future.revisit(from,from,0,2,future.route().stops())==0,"in-range urgent work sent away");
        if(args.length==1)replayBatches(args[0]);
        if(args.length==2)replay(args[0],args[1]);
        var uses=List.of(Map.of("stone",1L),Map.of("stone",1L),Map.of("wood",1L),Map.of("tool",1L),Map.of("tool",1L));
        check(LayerSupplyRoute.stops(uses,Map.of("stone",2L),1,t->2,"tool"::equals).equals(List.of(2,3)),"route handoffs or retained tool counted twice");
        check(LayerSupplyRoute.stops(uses,Map.of("stone",2L,"wood",1L,"tool",1L),3,t->2,"tool"::equals).isEmpty(),"carried palette was ordered twice");
        var actual=List.of(Map.of("dirt",40L),Map.of("red",1L),Map.of("dirt",25L),Map.of("blue",1L));
        var partial=LayerSupplyRoute.prefix(actual,0,Map.of("dirt",3L,"blue",5L),1,t->t.equals("dirt")?61:0,t->64,t->false);
        check(partial.end()==2 && partial.demand().equals(Map.of("dirt",40L,"red",1L)),"surplus colour crossed an unfunded dirt position");
        var paired=LayerSupplyRoute.prefix(List.of(Map.of("a",64L),Map.of("b",1L,"c",1L)),0,Map.of(),2,t->0,t->64,t->false);
        check(paired.end()==1 && paired.demand().equals(Map.of("a",64L)),"reserved part of an unfunded compound action");
        check(LayerSweep.receiptSeconds(0,true)==0 && LayerSweep.receiptSeconds(2,true)>LayerSweep.receiptSeconds(2,false),"receipt estimates");
        System.out.printf(Locale.ROOT,"Covered %d dense cells; %.2f vs %.2f blocks. Verified mixed heights, parking and 75 local detours.%n",
            dense.size(),sweep.route().distance(),baseline.route().distance());
    }
}
