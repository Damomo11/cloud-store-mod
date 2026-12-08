package dev.cloudflight.building;

import com.google.gson.*;
import dev.cloudflight.GhastPlacementTest;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Compare geometric paths with identical start, reach, eye offset, and already-loaded empty space. */
public final class MapArtRouteReplay {
    record Route(int stands,double travel){}
    static Route compare(Path file,String hash,boolean strip,ClientLevel world)throws Exception{
        var source=MapArtSource.read(file,hash);var data=new BuildProjectData(file.resolveSibling("projects.json"));
        var placement=new JsonObject();placement.addProperty("rotation","NONE");placement.addProperty("mirror","NONE");
        placement.addProperty("schematic",file.toString());placement.addProperty("buildingType","MAP_ART");
        placement.add("origin",new Gson().toJsonTree(List.of(0,0,0)));
        var project=data.create(file.getFileName().toString(),"b".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","sample",placement,hash,"");
        var map=new MapArtWork(project);map.bind(new MapArtPath(source),-64,640,p->true,file.resolveSibling(project.id()+".sqlite"));
        double reach=6.2,eyes=2.2,travel=0;int stands=0;Vec3 from=new Vec3(.5,source.bottom(0,0)+2.25,.5);
        if(strip){
            while(!map.finished()){
                var segment=map.window(world,64,true,reach,eyes,false);
                if(segment.isEmpty())throw new AssertionError("empty frontier");
                var next=MapArtWork.center(segment.keySet());
                for(var e:segment.entrySet()){
                    if(Vec3.atCenterOf(e.getKey()).distanceTo(next.add(0,eyes,0))>reach)throw new AssertionError("stand out of reach");
                    map.echo(e.getKey(),e.getValue());
                }
                travel+=from.distanceTo(next);from=next;stands++;map.advance();
            }
            if(map.remaining()!=0)throw new AssertionError("missed map positions");
        }else{
            var layers=new TreeMap<Integer,List<BlockPos>>();int count=0;
            for(int x=0;x<source.width;x++)for(int z=0;z<source.length;z++)if(source.color(x,z)!=0){
                int y=source.bottom(x,z);
                for(int half=0;half<2;half++)layers.computeIfAbsent(y+half,k->new ArrayList<>()).add(new BlockPos(x,y+half,z));
            }
            for(var row:layers.entrySet()){
                double radius=Math.sqrt(reach*reach-Math.pow(.8+eyes,2))-.85;
                var work=new LayerWorkRoute(row.getValue(),new LayerRoute.Point(from.x,from.z),radius);
                for(var batch:work.batches)count+=batch.size();
                for(var stand:work.route().stops()){
                    var next=new Vec3(stand.x(),row.getKey()+1.3,stand.z());travel+=from.distanceTo(next);from=next;stands++;
                }
            }
            if(count!=map.total())throw new AssertionError("missed layer positions");
        }
        return new Route(stands,travel);
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var factory=GhastPlacementTest.class.getDeclaredMethod("world");factory.setAccessible(true);var level=(ClientLevel)factory.invoke(null);
        for(int i=0;i<args.length;i+=2){
            var file=Path.of(args[i]);String sha=args[i+1];var layers=compare(file,sha,false,level);var strip=compare(file,sha,true,level);
            for(int repeat=1;repeat<3;repeat++)if(!layers.equals(compare(file,sha,false,level))||!strip.equals(compare(file,sha,true,level)))throw new AssertionError("unstable route");
            System.out.printf(Locale.ROOT,"%s three identical geometric replays: layer %d stands %.1f blocks; strip %d stands %.1f blocks%n",file.getFileName(),layers.stands,layers.travel,strip.stands,strip.travel);
        }
    }
}
