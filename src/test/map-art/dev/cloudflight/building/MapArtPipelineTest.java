package dev.cloudflight.building;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import dev.cloudflight.GhastPlacementTest;

public final class MapArtPipelineTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static void failedPageWrite(Path dir)throws Exception{
        var store=dir.resolve("map-store");var parked=dir.resolve("parked");
        var file=store.resolve(MapArtProgress.FILE);var progress=new MapArtProgress(file,"map",10000);
        progress.observe(0,true);progress.save();
        var stale=new MapArtProgress(file,"map",10000);
        progress.observe(1,true);progress.retain(8193);progress.cursor=100;
        var failed=progress.pending();
        Files.move(store,parked);Files.createFile(store);
        try{failed.run();throw new AssertionError("fault did not abort transaction");}catch(java.io.IOException expected){}
        finally{Files.delete(store);Files.move(parked,store);}
        var disk=new MapArtProgress(file,"map",10000);
        check(disk.cursor==0&&disk.confirmed()==1&&disk.retained()==0,"partial transaction became visible");
        var retry=progress.pending();check(retry!=null,"immediate retry forgot the dirty pages");
        progress.observe(2,true);progress.observe(8192,true);progress.cursor=200;
        retry.run();
        disk=new MapArtProgress(file,"map",10000);
        check(disk.cursor==100&&disk.known(1)&&disk.skipped(8193),"retry lost the original pages or frontier");
        progress.save();failed.run();
        disk=new MapArtProgress(file,"map",10000);
        check(disk.cursor==200&&disk.confirmed()==4&&disk.known(2)&&disk.known(8192)&&disk.skipped(8193)&&progress.pending()==null,"stale write or acknowledgement erased newer pages");
        stale.observe(5,true);
        try{stale.save();throw new AssertionError("stale writer replaced a newer snapshot");}catch(java.io.IOException expected){}
        var journal=new GhastBuildJournal(dir.resolve("map-recovery"));
        try{
            Files.move(store,parked);Files.createFile(store);
            progress.observe(8193,true);
            try{journal.flushMapProgress(progress);throw new AssertionError("completion ignored failed final map write");}
            catch(IllegalStateException expected){check(expected.getMessage().contains("地图画进度写入失败"),"wrong failure category");}
            finally{Files.delete(store);Files.move(parked,store);}
            journal.flushMapProgress(progress);
            disk=new MapArtProgress(file,"map",10000);
            check(journal.failure().isEmpty()&&disk.known(8193)&&disk.retained()==0,"restored storage still blocked resume or lost final update");
        }finally{journal.close();}
        var bad=Files.readAllBytes(file);bad[bad.length-6]^=1;Files.write(file,bad);
        try{new MapArtProgress(file,"map",10000);throw new AssertionError("corrupted map snapshot loaded");}catch(java.io.IOException expected){}
    }
    static void mutableScanCheckpoint(Path base)throws Exception{
        var work=new GhastDeferredWork();
        for(int x=0;x<600;x++)work.unverified(new BlockPos(x,80,0),"stone","已核对区域收到不同方块状态，保留待复核");
        for(int x=0;x<142;x++)work.defer(new BlockPos(x,80,1),"lantern","missing support",false);
        var journal=new GhastBuildJournal(base);
        try{
            var previous=journal.ledger(work);
            for(var cursor:BlockPos.betweenClosed(0,80,0,599,80,0))work.resolved(cursor);
            var header=journal.ledger(work);
            journal.checkpoint(Map.of("deferredWork",header,"layer",80),List.of());
            journal.flush();check(journal.failure().isEmpty(),"mutable scan checkpoint "+journal.failure());
            var restored=GhastBuildJournal.readLedger(journal.directory(),GhastBuildJournal.readCheckpoint(journal.directory(),null).getAsJsonObject("deferredWork"));
            check(restored.size()==142 && restored.failures()==0,"resolved chunk cells survived the checkpoint");
            for(int x=0;x<142;x++)check(restored.excluded(new BlockPos(x,80,1)),"lost waiting cell "+x);
            check(GhastBuildJournal.readLedger(journal.directory(),previous).size()==742,"previous scan revision changed");
        }finally{journal.close();}
    }
    static void largeCheckpoint(Path base)throws Exception{
        mutableScanCheckpoint(base.resolve("mutable-scan"));
        var work=new GhastDeferredWork();
        for(int i=0;i<100001;i++)work.defer(new BlockPos(i,62,0),"stone","missing support",false);
        var journal=new GhastBuildJournal(base);
        try{
            var a=journal.ledger(work);var first=new BlockPos(0,62,0);
            journal.checkpoint(Map.of("deferredWork",a,"unresolvedOrder",true,"order","original"),List.of());
            journal.flush();check(journal.failure().isEmpty(),"original checkpoint "+journal.failure());
            // The ledger writer can commit the next revision before the checkpoint rename.
            work.resolved(first);work.defer(new BlockPos(-1,62,0),"stone","new position",false);
            var b=journal.ledger(work);journal.flush();
            var header=GhastBuildJournal.readCheckpoint(journal.directory(),null);
            check(header.get("unresolvedOrder").getAsBoolean()&&header.get("order").getAsString().equals("original"),"original intent lost");
            var old=GhastBuildJournal.readLedger(journal.directory(),header.getAsJsonObject("deferredWork"));
            check(old.size()==100001 && old.excluded(first),"previous revision cannot be restored");
            var latest=GhastBuildJournal.readLedger(journal.directory(),b);
            check(latest.size()==100001&&!latest.excluded(first)&&latest.excluded(new BlockPos(-1,62,0)),"delta delete/add lost");
            var zone=BuildZoneGrid.ZoneId.of(first);
            check(old.retainedIn(62,zone)==64 && latest.retainedIn(62,zone)==63
                && latest.retainedIn(62,new BuildZoneGrid.ZoneId(-1,0))==1,"zone counts lost across ledger revisions");
            check(Files.size(journal.directory().resolve("checkpoint.json"))<1024,"large backlog in checkpoint");
            var zipPath=BuildProjectHistory.export(base.resolve("portable.zip"),new JsonObject(),List.of(journal.directory()),base.resolveSibling("events.jsonl"));
            try(var zip=new java.util.zip.ZipFile(zipPath.toFile())){
                var entry=zip.stream().filter(e->e.getName().endsWith("/checkpoint.json")).findFirst().orElseThrow();
                try(var reader=new com.google.gson.stream.JsonReader(new java.io.InputStreamReader(zip.getInputStream(entry),java.nio.charset.StandardCharsets.UTF_8))){
                    int rows=0;boolean keptFirst=false;reader.beginObject();while(reader.hasNext()){
                        if(!reader.nextName().equals("deferredWork")){reader.skipValue();continue;}
                        reader.beginObject();while(reader.hasNext()){
                            if(!reader.nextName().equals("entries")){reader.skipValue();continue;}
                            reader.beginArray();while(reader.hasNext()){var row=JsonParser.parseReader(reader).getAsJsonObject();rows++;if(row.get("x").getAsInt()==0)keptFirst=true;}reader.endArray();
                        }reader.endObject();
                    }reader.endObject();check(keptFirst&&rows==100001,"export lost committed original ledger revision");
                }
                check(zip.getEntry("map-progress.json")!=null,"map receipt pages missing from archive");
            }
        }finally{journal.close();}
        var legacy=base.resolve("legacy");Files.createDirectories(legacy);var file=legacy.resolve("checkpoint.json");
        try(var w=Files.newBufferedWriter(file)){
            w.write("{\"deferredWork\":{\"version\":2,\"completedThrough\":60,\"entries\":[");
            String row=",\"y\":62,\"z\":0,\"wanted\":\"stone\",\"reason\":\""+"x".repeat(280)+"\",\"state\":\"waiting\"}";
            for(int i=0;i<100001;i++){if(i!=0)w.write(',');w.write("{\"x\":"+i+row);}
            w.write("]},\"unresolvedOrder\":true,\"order\":\"original\"}");
        }
        check(Files.size(file)>32L*1024*1024,"legacy fixture size");
        check(GhastBuildJournal.readCheckpoint(legacy,null).get("order").getAsString().equals("original"),"legacy original-only check");
        var recovered=new GhastDeferredWork[1];GhastBuildJournal.readCheckpoint(legacy,recovered);
        check(recovered[0].size()==100001 && recovered[0].completedThrough()==60,"legacy overflow");
        System.out.println("Recovered 100001 deferred positions and the original order from both a >32 MiB legacy checkpoint and two ledger revisions");
    }
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var dir=Path.of(args[0]);failedPageWrite(dir);var source=MapArtSource.read(dir.resolve("fixture.litematic"),args[1]);var route=new MapArtPath(source);
        check(source.pairs()==1199 && source.offsetX==0 && source.offsetZ==-5,"signed bounds or hole");
        var data=new BuildProjectData(dir.resolve("config/index.json"));var placement=new JsonObject();
        placement.addProperty("rotation","CLOCKWISE_90");placement.addProperty("mirror","FRONT_BACK");placement.addProperty("schematic",dir.resolve("fixture.litematic").toString());
        placement.addProperty("buildingType","MAP_ART");placement.add("origin",new Gson().toJsonTree(List.of(200,64,-200)));
        var project=data.create("地图画","a".repeat(24)+"/"+UUID.randomUUID(),"minecraft:overworld","signed transform",placement,args[1],"");
        var map=new MapArtWork(project);Path db=dir.resolve(MapArtProgress.FILE);
        try{map.bind(route,0,63,p->true,db);throw new AssertionError("height guard");}catch(IllegalArgumentException correct){check(correct.getMessage().contains("上界超出"),"height diagnostic");}
        map.bind(route,-64,384,p->true,db);
        var factory=GhastPlacementTest.class.getDeclaredMethod("world");factory.setAccessible(true);var level=(ClientLevel)factory.invoke(null);
        var f=GhastPlacementTest.class.getDeclaredField("cells");f.setAccessible(true);
        @SuppressWarnings("unchecked")var cells=(Map<BlockPos,BlockState>)f.get(null);
        var loading=GhastPlacementTest.class.getDeclaredField("chunksLoaded");loading.setAccessible(true);
        var first=map.window(level,128,false,0,0,false);check(first.size()==256,"prefetch 128 pairs");
        var base=new BlockPos(205,65+source.bottom(0,0),-200);
        check(first.containsKey(base)&&first.containsKey(base.above()),"negative region, mirror and 90 degree rotation");
        map.attempted(base);cells.put(base,first.get(base));map.window(level,128,false,0,0,true);
        check(map.progress.confirmed()==0,"prediction counted as receipt");
        cells.put(base.above(),Blocks.GLASS.defaultBlockState());map.echo(base.above(),cells.get(base.above()));map.progress.save();
        var restored=new MapArtWork(project);restored.bind(route,-64,384,p->true,db);
        check(restored.progress.confirmed()==1 && restored.window(level,128,false,0,0,false).containsKey(base),"glass-only restart");
        map.echo(base,first.get(base));map.echo(base,first.get(base));map.advance();check(map.progress.confirmed()==2 && map.progress.cursor>0,"duplicate echo counted twice");
        cells.remove(base);map.echo(base,Blocks.AIR.defaultBlockState());map.advance();check(map.progress.cursor==0&&map.progress.confirmed()==1,"rollback did not reopen");
        loading.setBoolean(null,false);map.window(level,128,false,0,0,true);check(map.progress.confirmed()==1,"unloaded chunk counted as air");loading.setBoolean(null,true);
        int segments=0,previous=-1;var verified=new HashSet<BlockPos>();
        while(!map.finished()){
            var batch=map.window(level,64,true,6.2,2.2,true);
            if(batch.isEmpty()){map.advance();continue;}
            var forecast=map.window(level,128,false,0,0,false);
            check(forecast.entrySet().containsAll(batch.entrySet()),"segment not covered by its supply forecast");
            for(var e:batch.entrySet()){map.attempted(e.getKey());cells.put(e.getKey(),e.getValue());map.echo(e.getKey(),e.getValue());verified.add(e.getKey());}
            map.advance();check(map.progress.cursor>previous,"frontier stalled");previous=map.progress.cursor;segments++;
        }
        check(map.remaining()==0 && map.progress.confirmed()==2398 && verified.size()==2397,"both halves and complete coverage");
        map.progress.save();restored=new MapArtWork(project);restored.bind(route,-64,384,p->true,db);check(restored.finished()&&restored.remaining()==0,"final checkpoint");
        map.echo(base,Blocks.AIR.defaultBlockState());map.retain(base);map.advance();map.progress.reopen();map.advance();
        check(map.progress.cursor==0&&map.remaining()==1&&map.progress.retained()==0,"explicit repair");
        largeCheckpoint(dir.resolve("journals"));
        System.out.println("Verified 2398 blocks across a hole and chunk boundaries in "+segments+" covering stands, including projection transforms, height guard, stock coverage, delayed confirmations, rollback and restart");
    }
}
