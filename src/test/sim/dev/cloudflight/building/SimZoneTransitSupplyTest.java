package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class SimZoneTransitSupplyTest {
    private static final int LOW=64, WALL_TOP=104;
    private static final BlockState STONE=Blocks.STONE.defaultBlockState();

    static void run(int limit)throws Throwable{
        fractionalEntry(limit,21.622098249994,43.99391547145);
        fractionalEntry(limit,21.02,43.99);
        tightStart(limit,"wall");
        tightStart(limit,"corner");
        tightStart(limit,"shaft");
        tightStart(limit,"capped");
        straightTransit(limit);
        sparseCorner(limit);
        sparseSupply(limit,true);
        sparseSupply(limit,false);
        checkQuoteMatch();
        for(int empty=0;empty<=5;empty++){
            shortCurrentBatch(limit,0,empty);shortCurrentBatch(limit,9,empty);
        }
        supplyAndTransit(limit);
        blocked(limit,true);
        blocked(limit,false);
        detourUnderRoof(limit);
        retryBeyondWall(limit);
    }
    private static BuildSimEngine setup(String name,int limit)throws Exception{
        var sim=new BuildSimEngine(name,1,limit);
        position(new Vec3(29.5,LOW+2.3,29.5));viewRadius=4;
        return sim;
    }
    private static void wall(int x){
        for(int z=-16;z<=95;z++)for(int y=LOW-2;y<WALL_TOP;y++)blocks.put(new BlockPos(x,y,z),STONE);
    }
    private static void foot(BlockPos pos){blueprint.put(pos,STONE);blocks.put(pos.below(),STONE);}
    private static Vec3 point(Object value){
        var xyz=(List<?>)value;
        return new Vec3(((Number)xyz.get(0)).doubleValue(),((Number)xyz.get(1)).doubleValue(),((Number)xyz.get(2)).doubleValue());
    }
    private static void fractionalEntry(int limit,double x,double z)throws Throwable{
        var sim=setup("fractional_transit_entry",limit);
        foot(new BlockPos(29,LOW,29));foot(new BlockPos(157,LOW,29));
        sim.start();while(!sim.run.plan.done())sim.run.plan.tick();
        for(var phase:List.of("back","preflight","choose"))sim.run.transition(phase,"fractional transit fixture");
        position(new Vec3(x,LOW+1.31453000680341,z));
        blocks.put(new BlockPos(21,LOW,41),Blocks.DIORITE_WALL.defaultBlockState());
        sim.run.layer=LOW;sim.run.activeZone=new BuildZoneGrid.ZoneId(0,0);
        double closest=Math.hypot(Math.IEEEremainder(24.5-x,1),Math.IEEEremainder(39.5-z,1));
        check(closest>.4,"fixture must put every lattice point outside the entry radius");
        sim.journal.observe=(event,data)->{if(event.equals("zone_transit_leg"))safeLeg(data);};
        sim.run.motion.zoneTransit.begin();
        while(GhastBuilder.active()&&sim.run.phase().equals("zone_transit")&&time<limit)sim.tick();
        check(sim.run.phase().equals("choose")&&collisions==0&&sim.count("zone_transit_blocked")==0,
            "fractional entry could not use its clear upper corridor: "+sim.run.status);
        check(Math.hypot(ghast.getX()-24.5,ghast.getZ()-39.5)<=.4,
            "transit ended at an approximate lattice cell instead of the entrance");
        System.out.println("FRACTIONAL_TRANSIT_ENTRY_OK closest_lattice="+closest+" collisions="+collisions);
    }
    private static void safeLeg(Map<String,?> data){
        var start=point(data.get("from"));var end=point(data.get("to"));
        double length=start.distanceTo(end);
        check(length<=32.000001 && length>0,"unbounded or empty leg: "+data);
        var body=ghast.getBoundingBox();var riderBox=GhastFlight.riderSpace(rider.getBoundingBox(),body);
        var area=body.minmax(riderBox).inflate(.25,0,.25);
        check(Math.max(start.y,end.y)+area.maxY-start.y<=World.getMinY()+World.getHeight(),"leg exceeded build height: "+data);
        int steps=(int)Math.ceil(length*2);
        for(int index=0;index<steps;index++){
            var step=end.subtract(start).scale(1d/steps);
            var swept=area.move(step.scale(index)).expandTowards(step);
            for(int chunkZ=(int)Math.floor(swept.minZ)>>4;chunkZ<=(int)Math.floor(swept.maxZ)>>4;chunkZ++)
                for(int chunkX=(int)Math.floor(swept.minX)>>4;chunkX<=(int)Math.floor(swept.maxX)>>4;chunkX++)
                    check(World.hasChunk(chunkX,chunkZ),"leg was planned into an unloaded chunk: "+data);
        }
    }
    private static void tightStart(int limit,String fixture)throws Throwable{
        var sim=setup("tight_transit_"+fixture,limit);
        if(fixture.equals("corner"))sim.run.debug=new BuildDebugTrace(sim.journal);
        // Scaled happy ghast flush with quartz. Reproduce a wall, an inside corner, then a narrow open shaft.
        double half=ghast.getBbWidth()*.5;
        boolean wall=fixture.equals("wall"),capped=fixture.equals("capped");
        float yaw=wall?-81.7f:13.22f;
        rider.setYRot(yaw);ghast.setYRot(yaw);
        position(new Vec3(30-half,LOW+(wall?1.296:1.267),wall?28.44:29.12));
        blocks.put(new BlockPos(30,LOW+1,29),STONE);
        if(!wall)for(int x=28;x<=30;x++)blocks.put(new BlockPos(x,LOW+1,30),STONE);
        if(capped || fixture.equals("shaft"))for(int x=27;x<=30;x++)for(int z=27;z<=30;z++)
            if(x==27||x==30||z==27||z==30)blocks.put(new BlockPos(x,LOW+1,z),STONE);
        foot(new BlockPos(-100,LOW,29));sim.add(Items.STONE,1);
        sim.journal.observe=(event,data)->{if(event.equals("zone_transit_leg"))safeLeg(data);};
        if(capped){
            blocks.put(new BlockPos(29,LOW+5,29),STONE);
            sim.start();while(time<limit && GhastBuilder.active())sim.tick();
            check(sim.count("zone_transit_blocked")==1 && sim.count("zone_transit_leg")==0 && collisions==0,
                "a ceiling over the rider must prevent a vertical escape");
            return;
        }
        sim.execute();
        check(sim.count("zone_transit_escape")==1 && sim.count("zone_transit_blocked")==0 && collisions==0,
            "tight transfer failed to regain clearance: "+fixture+" collisions="+collisions);
        if(fixture.equals("corner"))check(sim.run.debug!=null && sim.journal.debugMotion && sim.journal.debugFrames>20,"debug motion samples missing");
        else check(sim.journal.debugFrames==0,"debug should not run by default");
        System.out.println("TIGHT_TRANSIT_OK fixture="+fixture);
    }
    private static void straightTransit(int limit)throws Throwable{
        var sim=setup("straight_transit",limit);
        foot(new BlockPos(220,LOW,29));sim.add(Items.STONE,1);
        var moving=new ArrayList<Double>();
        sim.journal.observe=(event,data)->{
            if(event.equals("zone_transit_leg"))safeLeg(data);
            if(event.equals("zone_transit_continued"))moving.add(ghast.getDeltaMovement().length());
        };
        sim.execute();
        check(collisions==0 && moving.size()>=3 && moving.stream().allMatch(speed->speed>.05),
            "straight, loaded route must not park between segments: "+moving);
        System.out.println("STRAIGHT_TRANSIT_OK moving joins="+moving.size());
    }
    // Y116 in Trier had two blocks at the far corner after a detour to the zone centre.
    private static void sparseCorner(int limit)throws Throwable{
        var sim=setup("zone_sparse_corner",limit);
        position(new Vec3(59.3,LOW+1.4,57.9));
        foot(new BlockPos(128,LOW,4));foot(new BlockPos(129,LOW,4));sim.add(Items.STONE,2);
        var arrivals=new ArrayList<Vec3>();
        sim.journal.observe=(event,data)->{
            if(event.equals("zone_transit_leg")){safeLeg(data);arrivals.add(point(data.get("to")));}
        };
        sim.execute();
        check(!arrivals.isEmpty() && collisions==0 && sim.zonePlacements.size()==2,"sparse transit failed");
        var end=arrivals.getLast();
        check(Math.hypot(end.x-128.5,end.z-4.5)<7,"unnecessary trip to the centre before the corner: "+end);
    }
    private static void sparseSupply(int limit,boolean shared)throws Throwable{
        var sim=setup("sparse_shared_supply",limit);
        sim.buildStore=shared;
        for(int zone=0;zone<9;zone++)for(int x=28;x<32;x++)foot(new BlockPos(zone*64+x,LOW,29));
        sim.execute();
        System.out.println("SPARSE_SUPPLY shared="+shared+" posts="+sim.withdrawPosts+" quotes="+sim.quotes+" items="+sim.delivered+" ticks="+time);
        check(sim.withdrawPosts==(shared?1:3) && sim.quotes==(shared?2:7) && sim.orders.size()==sim.withdrawPosts && sim.delivered==36 && sim.debited==36
            && collisions==0 && GhastInventory.counts(false).getOrDefault(Items.STONE,0L)==0,"incorrect small-zone receipt or preview count");
    }
    private static void checkQuoteMatch(){
        var quote=com.google.gson.JsonParser.parseString("{\"withdrawRequestVersion\":1,\"requests\":[],\"shortages\":[],\"shortage\":[]}").getAsJsonObject();
        String key="minecraft:stone|"+"a".repeat(40);
        var row=new com.google.gson.JsonObject();row.addProperty("itemKey",key);row.addProperty("amount",64);
        var requests=quote.getAsJsonArray("requests");requests.add(row);
        check(GhastStock.sameRequest(quote,Map.of(key,64L)),"exact shared preview was discarded");
        check(!GhastStock.sameRequest(quote,Map.of(key,63L)) && !GhastStock.sameRequest(quote,Map.of(key,64L,"other",1L)),
            "partial order reused an inexact preview");
        requests.add(row.deepCopy());
        check(!GhastStock.sameRequest(quote,Map.of(key,64L)),"duplicate preview row reused");
        requests.remove(1);quote.getAsJsonArray("shortages").add(row);
        check(!GhastStock.sameRequest(quote,Map.of(key,64L)),"short preview reused");
    }
    // Y89: 20 funded actions, eight interleaved gaps, zero to five empty slots, and two large future zones.
    private static void shortCurrentBatch(int limit,int pickUp,int empty)throws Throwable{
        var sim=setup("zone_short_batch",limit);
        for(int x=0;x<28;x++){
            var pos=new BlockPos(x+16,LOW,29);
            foot(pos);
            if(x%4==0 || x==27)blueprint.put(pos,Blocks.COBBLESTONE.defaultBlockState());
        }
        for(int zone=1;zone<=2;zone++)for(int z=25;z<36;z++)for(int x=22;x<38;x++)foot(new BlockPos(64*zone+x,LOW,z));
        sim.add(Items.BEDROCK,(35-empty)*64);sim.add(Items.STONE,20-pickUp);
        sim.preview=reply->{
            for(String field:List.of("allocations","allocated"))
                reply.getAsJsonArray(field).asList().removeIf(v->v.getAsJsonObject().get("itemId").getAsString().equals("minecraft:cobblestone"));
        };
        sim.start();
        for(int tick=0;tick<limit && GhastBuilder.active();tick++)sim.tick();
        check(sim.withdrawPosts==(pickUp==0?0:1) && sim.delivered==pickUp && sim.zonePlacements.size()==20 && GhastInventory.emptySlots()==empty+1,
            "future stock crowded out the active batch: empty="+empty+" posts="+sim.withdrawPosts+" placed="+sim.zonePlacements.size()+" "+sim.run.status);
        check(sim.run.phase().equals("paused") && sim.run.status.contains("cobblestone") && sim.run.layer==LOW
            && sim.run.cells.current.size()==8 && sim.run.cells.nextBatch.isEmpty(),"unfunded positions lost: "+sim.run.status);
    }
    private static void supplyAndTransit(int limit)throws Throwable{
        var sim=setup("zone_cross_supply",limit);
        for(int zone=0;zone<3;zone++)for(int z=25;z<33;z++)for(int x=22;x<38;x++)foot(new BlockPos(64*zone+x,LOW,z));
        wall(55);
        var delayed=Set.of(GhastProjectionPlan.chunkKey(5,1),GhastProjectionPlan.chunkKey(5,2));unloaded.addAll(delayed);
        sim.add(Items.BEDROCK,27*64);
        check(GhastInventory.emptySlots()==9 && !GhastInventory.counts(false).containsKey(Items.STONE),"receipt fixture not initially empty of materials");
        check(!World.hasChunkAt(new BlockPos(157,LOW,29)),"far zone was loaded before flight");
        var legs=new ArrayList<Map<String,?>>();var waits=new ArrayList<Long>();
        sim.journal.observe=(event,data)->{
            if(event.equals("zone_transit_leg")){
                safeLeg(data);legs.add(data);
                if(legs.size()==1)sim.later(1,()->{
                    var transientBlock=new GhastRecovery.Transient(GhastRecovery.Cause.FLIGHT_BLOCKED,"模拟分段航路瞬时阻塞");
                    check(sim.run.motion.recoverFlight(transientBlock,GhastEquipment.read(rider)) && sim.run.phase().equals("zone_transit"),"recovery lost transfer state");
                });
            }
            if(event.equals("chunk_hover_wait") && data.get("site").equals("zone_transit")){
                waits.add(time);sim.later(25,()->unloaded.removeAll(delayed));
            }
            if(event.equals("zone_supply_window")){
                check(((List<?>)data.get("nextZones")).size()==2 && data.get("essential").equals(Map.of("minecraft:stone",128L))
                    && data.get("window").equals(Map.of("minecraft:stone",384L)),"unexpected lookahead: "+data);
                check(projectionWindow.size()==36 && !projectionWindow.contains(new net.minecraft.world.level.ChunkPos(5,1))
                    && sim.run.plan.targets().get(LOW).keySet().stream().allMatch(sim.run.activeZone::contains),"lookahead loaded or populated a remote region");
            }
        };
        sim.execute();
        check(sim.count("zone_supply_window")==1 && sim.count("supply_anchor")==1 && sim.withdrawPosts==1 && sim.orders.size()==1
            && sim.delivered==384 && sim.debited==384 && sim.zonePlacements.size()==384
            && GhastInventory.counts(false).getOrDefault(Items.STONE,0L)==0,"cross-zone pickup did not conserve or reuse all 384 items");
        check(collisions==0 && legs.size()>5 && sim.count("flight_recovery_wait")==1 && !waits.isEmpty()
            && sim.count("chunk_hover_timeout")==0,"wall, recovery or load wait not exercised: "+sim.journal.events);
        check(legs.stream().anyMatch(leg->{var from=point(leg.get("from"));var to=point(leg.get("to"));return to.y>=WALL_TOP && to.y>from.y+2;})
            && legs.stream().anyMatch(leg->{var from=point(leg.get("from"));var to=point(leg.get("to"));return from.x<55 && to.x>56 && from.y>=WALL_TOP;}),
            "route did not climb and cross the high wall");
        System.out.println("ZONE_TRANSIT_SUPPLY_OK loaded segments, high-wall clearance, bounded load wait, one 384-item withdrawal, zero collisions");
    }
    private static void blocked(int limit,boolean sealed)throws Throwable{
        var sim=setup(sealed?"zone_sealed":"zone_chunk_timeout",limit);foot(new BlockPos(157,LOW,29));
        if(sealed){
            for(int x=24;x<=34;x++)for(int z=24;z<=34;z++)for(int y=LOW;y<=LOW+11;y++)
                if(x==24||x==34||z==24||z==34||y==LOW||y==LOW+11)blocks.put(new BlockPos(x,y,z),STONE);
        }else unloaded.add(GhastProjectionPlan.chunkKey(12,-1));
        var diagnostics=new ArrayList<Map<String,?>>();
        sim.journal.observe=(event,data)->{
            if(event.equals("zone_transit_leg"))safeLeg(data);
            if(event.equals("zone_transit_blocked") || event.equals("chunk_hover_timeout"))diagnostics.add(data);
        };
        sim.start();while(time<limit && GhastBuilder.active())sim.tick();
        check(collisions==0 && sim.machine.state()==GhastBuildMachine.State.PAUSED && diagnostics.size()==1,
            "blocked zone hit an obstacle or failed to pause: "+sim.run.status+" "+sim.journal.lastFault);
        if(sealed){
            var event=diagnostics.getFirst();String coordinates=event.get("x")+", "+event.get("y")+", "+event.get("z");
            check(event.get("x").equals(34) && sim.journal.lastFault.contains("区间通道在 ("+coordinates+") 被已建方块阻挡")
                && sim.journal.lastFault.contains("目标分区 "+event.get("zone")) && sim.count("chunk_hover_wait")==0,"missing solid obstruction coordinates: "+sim.journal.lastFault);
        }else check(diagnostics.getFirst().get("ticks").equals(200) && sim.count("chunk_hover_wait")==1 && ghast.getX()>152
            && sim.journal.lastFault.contains("等待分区 ZoneId[zx=2, zz=0] 区块加载超时"),"halo timeout lost its entrance, limit or zone: "+sim.journal.lastFault);
    }
    private static void detourUnderRoof(int limit)throws Throwable{
        var sim=setup("zone_under_roof",limit);foot(new BlockPos(157,LOW,29));
        for(int x=24;x<=42;x++)for(int z=24;z<=36;z++)for(int y=LOW;y<=LOW+11;y++){
            boolean exit=z==24 && x>=26 && x<=30 && y>LOW && y<LOW+8;
            if(!exit && (x==24||x==42||z==24||z==36||y==LOW||y==LOW+11))blocks.put(new BlockPos(x,y,z),STONE);
        }
        var escaped=new ArrayList<Vec3>();sim.journal.observe=(event,data)->{
            if(!event.equals("zone_transit_leg"))return;
            safeLeg(data);var end=point(data.get("to"));if(end.z<24)escaped.add(end);
        };
        sim.execute();
        check(!escaped.isEmpty() && collisions==0,"transit did not backtrack around the blocked ascent");
    }
    private static void retryBeyondWall(int limit)throws Throwable{
        var sim=setup("zone_wall_retry",limit);wall(55);wall(119);
        var lantern=Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true);
        var targets=new ArrayList<BlockPos>();
        for(int zone=0;zone<3;zone++){
            var pos=new BlockPos(29+64*zone,LOW,29);targets.add(pos);
            blueprint.put(pos,lantern);blueprint.put(pos.above(),STONE);blocks.put(pos.above().east(),STONE);
        }
        sim.journal.observe=(event,data)->{
            if(event.equals("zone_transit_leg"))safeLeg(data);
            if(event.equals("deferred_retry_started"))check(targets.stream().allMatch(pos->sim.serverState(pos.above())==STONE
                && sim.serverState(pos).isAir()) && sim.run.completedZones.size()==3 && sim.run.confirmed==3,"retry preceded the complete upper layer");
        };
        sim.execute();
        check(collisions==0 && sim.run.confirmed==blueprint.size() && sim.run.cells.deferred.failures()==0 && sim.run.plan.unverifiedZones()==0
            && sim.count("deferred_retry_started")==1 && sim.run.deferredRetryZonesDone.size()==3 && sim.count("deferred_retry_zone_completed")==3
            && sim.count("zone_retry_layer_entry")>=2,"wall retry did not descend and close its zoned ledger: "+sim.journal.events);
        check(sim.withdrawPosts==2 && sim.count("retry_supply_window")==1,
            "the three recorded hanging lamps should share one pickup even with the far zones unloaded: "+sim.withdrawPosts);
        System.out.println("ZONE_WALL_RETRY_OK confirmed=6 retained=0 unverifiedZones=0 collisions=0; transfer/descent after all three upper zones");
    }
}
