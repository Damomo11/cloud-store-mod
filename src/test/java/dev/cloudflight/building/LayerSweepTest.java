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
    public static void main(String[] args)throws Exception{
        var from=new Point(0,0);var center=new Point(10,0);
        check(LayerSweep.nearest(from,center,4).equals(new Point(6,0)),"radial approach");
        check(LayerSweep.detour(from,new Point(2,5),new Point(.5,.5),4).equals(from),"within range");
        check(LayerSweep.window(from,new Point(20,0),new Point(10,4),4)!=null,"tangent");
        check(LayerSweep.window(from,new Point(20,0),new Point(10,4.01),4)==null,"outside tangent");
        check(LayerSweep.radius(4,5,.3)<=0,"unreachable vertical offset");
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
        var line=new ArrayList<BlockPos>();for(int x=0;x<36;x++)line.add(new BlockPos(x,0,0));
        var parked=Set.of(line.get(10),line.get(12));
        var local=new LayerWorkRoute(line,from,4,true,parked,Set.of(line.get(20)),3,2.5,.5);
        verify(local,line,parked);
        check(local.raised.contains(true)&&local.raised.contains(false)&&!local.raised.getLast(),"local rise did not return to normal height");
        check(local.owner(line.get(10))==local.owner(line.get(12)),"overlapping native windows did not share a stand");
        for(int trial=0;trial<25;trial++){
            var cells=new LinkedHashSet<BlockPos>();var nativeCells=new HashSet<BlockPos>();var tall=new HashSet<BlockPos>();
            for(int j=0;j<70;j++){var p=new BlockPos(rnd.nextInt(44)-22,0,rnd.nextInt(30)-15);cells.add(p);if(j%9==0)nativeCells.add(p);if(j%15==0)tall.add(p);}
            var work=new LayerWorkRoute(cells,from,3.9,true,nativeCells,tall,2.4,2.7,.5);verify(work,cells,nativeCells);
        }
        var loop=List.of(new BlockPos(0,0,12),new BlockPos(18,0,12),new BlockPos(18,0,0));
        var future=new LayerWorkRoute(loop,from,2,false,Set.of(),Set.of(),0,2,0);
        var lastLeg=future.route().stops().getLast();
        check(future.revisit(from,lastLeg,0,2)>0,"free future coverage became an immediate detour");
        check(future.revisit(from,from,0,2)==0,"in-range urgent work sent away");
        if(args.length==2)replay(args[0],args[1]);
        var uses=List.of(Map.of("stone",1L),Map.of("stone",1L),Map.of("wood",1L),Map.of("tool",1L),Map.of("tool",1L));
        check(LayerSupplyRoute.stops(uses,Map.of("stone",2L),1,t->2,"tool"::equals).equals(List.of(2,3)),"route handoffs or retained tool counted twice");
        check(LayerSupplyRoute.stops(uses,Map.of("stone",2L,"wood",1L,"tool",1L),3,t->2,"tool"::equals).isEmpty(),"carried palette was ordered twice");
        check(LayerSweep.receiptSeconds(0,true)==0 && LayerSweep.receiptSeconds(2,true)>LayerSweep.receiptSeconds(2,false),"receipt estimates");
        System.out.printf(Locale.ROOT,"Covered %d dense cells; %.2f vs %.2f blocks. Verified mixed heights, parking and 75 local detours.%n",
            dense.size(),sweep.route().distance(),baseline.route().distance());
    }
}
