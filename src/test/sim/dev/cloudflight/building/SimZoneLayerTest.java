package dev.cloudflight.building;

import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

import fi.dy.masa.litematica.selection.Box;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class SimZoneLayerTest {
    private static final int LOW=64;

    static void run(int limit)throws Throwable{
        var sim=new BuildSimEngine("zone_layer",1,limit);
        position(new Vec3(29.5,LOW+2,29.5));viewRadius=4;
        bounds=List.of(new Box(new BlockPos(0,LOW,0),new BlockPos(191,LOW+1,191),"192x2x192"));
        for(int zoneZ=0;zoneZ<3;zoneZ++)for(int zoneX=0;zoneX<3;zoneX++){
            var cell=new BlockPos(zoneX*64+29,LOW,zoneZ*64+29);
            foot(cell,Blocks.STONE.defaultBlockState());blueprint.put(cell.above(),Blocks.COBBLESTONE.defaultBlockState());
        }
        var far=new BlockPos(157,LOW+1,157);blocks.put(far,blueprint.get(far));
        var door=new BlockPos(64,LOW,30);var doorState=Blocks.OAK_DOOR.defaultBlockState();
        foot(door,doorState);blueprint.put(door.above(),doorState.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
        bed(new BlockPos(63,LOW,34),Direction.EAST);bed(new BlockPos(34,LOW,64),Direction.NORTH);
        foot(new BlockPos(64,LOW,37),Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST));
        foot(new BlockPos(37,LOW,64),Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.SOUTH));
        var torch=new BlockPos(63,LOW,40);var ladder=new BlockPos(40,LOW,63);
        foot(torch.east(),Blocks.STONE.defaultBlockState());foot(ladder.south(),Blocks.STONE.defaultBlockState());
        blueprint.put(torch,Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING,Direction.WEST));
        blueprint.put(ladder,Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,Direction.NORTH));

        check(!World.hasChunkAt(far),"far zone was loaded at startup");
        var preflight=realPlacement(bounds,blueprint,BlockPos.ZERO);placement=preflight;
        var plan=new GhastProjectionPlan();while(!plan.done())plan.tick();
        check(plan.zoned() && plan.unknown()==0 && plan.totalTargets()==blueprint.size() && plan.unverifiedZones()==18
            && plan.zoningSummary().contains("当前已就绪首区") && plan.targets().isEmpty(),"offline preflight did not distinguish remote work");
        check(plan.previewDemand().get(redBed().asItem())==2 && plan.previewDemand().get(Items.OAK_DOOR)==1,"offline material estimate counted both halves");
        check(plan.scanZone(LOW,new BuildZoneGrid.ZoneId(2,2))==GhastProjectionPlan.ZoneScan.WAITING_CHUNKS,"unloaded zone was accepted");
        check(plan.scanZone(LOW,new BuildZoneGrid.ZoneId(0,0))==GhastProjectionPlan.ZoneScan.READY && projectionWindow.size()==36,
            "first zone did not load with its halo");
        check(plan.targets().get(LOW).keySet().stream().allMatch(new BuildZoneGrid.ZoneId(0,0)::contains),"halo became a construction target");

        sim.execute();
        check(sim.run.plan.unverifiedZones()==0 && sim.run.confirmed==blueprint.size() && sim.run.remainingBlocks()==0
            && sim.run.cells.deferred.entries().isEmpty() && sim.count("placement_deferred")==0,"zone ledger did not close cleanly");
        check(sim.count("zone_completed")==18 && sim.count("deferred_retry_started")==0 && !World.hasChunkAt(new BlockPos(29,LOW,29)),
            "layer barrier or final unload not exercised");
        check(sim.journal.zones.subList(0,9).stream().allMatch(row->row.get("layer").equals(LOW))
            && sim.journal.zones.subList(9,18).stream().allMatch(row->row.get("layer").equals(LOW+1)),"advanced with unfinished zones on the lower layer");
        var lastLower=sim.journal.zones.get(8);
        check(((Number)lastLower.get("confirmed")).longValue()==blueprint.keySet().stream().filter(pos->pos.getY()==LOW).count(),"lower layer lacked receipts");
        long barrier=((Number)lastLower.get("tick")).longValue();
        check(!sim.journal.zoneReceipts.isEmpty() && sim.journal.zoneReceipts.stream().allMatch(receipt->
            receipt.layer()==LOW ? receipt.tick()<=barrier : receipt.layer()==LOW+1 && receipt.tick()>barrier),"server receipts crossed the layer barrier");
        var spent=new HashMap<Item,Integer>();var placed=new HashSet<BlockPos>();
        for(var action:sim.zonePlacements){
            check(placed.add(action.pos()),"duplicate item consumption at "+action.pos());
            check(action.pos().getY()==LOW || action.tick()>barrier,"explicit upper-layer placement before all nine lower zones");
            spent.merge(action.item(),1,Integer::sum);
        }
        long primary=blueprint.entrySet().stream().filter(entry->!GhastPlacement.secondary(entry.getValue()) && !entry.getKey().equals(far)).count();
        check(placed.size()==primary && spent.get(redBed().asItem())==2 && spent.get(Items.OAK_DOOR)==1,"automatic halves consumed an extra item or work was skipped");
        check(sim.run.plan.matchesAt(door.above(),blueprint.get(door.above()),sim.serverState(door.above()))
            && sim.run.plan.matchesAt(torch,blueprint.get(torch),sim.serverState(torch)) && sim.run.plan.matchesAt(ladder,blueprint.get(ladder),sim.serverState(ladder)),"wrong seam structure");
        checkTransforms(false);
        System.out.println("Zone layers: 3x3, two layers, dynamic view, exact receipts and seam materials PASS");
        deferredAfterLayer(limit);
    }
    private static void deferredAfterLayer(int limit)throws Throwable{
        var sim=new BuildSimEngine("zone_delayed",1,limit);
        position(new Vec3(29.5,LOW+2,29.5));viewRadius=4;
        var lantern=new BlockPos(29,LOW,29);var far=lantern.offset(64,0,0);var unsupported=lantern.offset(3,0,0);
        var stone=Blocks.STONE.defaultBlockState();
        foot(far,stone);blueprint.put(far.above(),stone);blueprint.put(lantern.above(),stone);
        blueprint.put(lantern,Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING,true));
        blueprint.put(unsupported,Blocks.TORCH.defaultBlockState());
        sim.execute(Set.of(unsupported));
        check(sim.journal.zones.size()==5 && sim.journal.zones.subList(2,4).stream().allMatch(zone->Objects.equals(zone.get("layer"),LOW+1))
            && Objects.equals(sim.journal.zones.getLast().get("afterLayer"),LOW+1),"retry started before all upper-layer zones confirmed");
        check(sim.run.confirmed==4 && sim.run.cells.deferred.failures()==1 && sim.run.plan.unverifiedZones()==0,
            "zoned retry did not close the confirmed/retained ledger");
        System.out.println("Zone retry: all upper zones before retry, one resolved and one retained PASS");
    }
    private static void foot(BlockPos pos,BlockState state){blueprint.put(pos,state);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());}
    private static Block redBed(){return BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_bed"));}
    private static void bed(BlockPos foot,Direction direction){
        var state=redBed().defaultBlockState().setValue(BedBlock.FACING,direction);
        foot(foot,state);foot(foot.relative(direction),state.setValue(BedBlock.PART,BedPart.HEAD));
    }
    static void checkTransforms(boolean realWindow)throws Exception{
        new BuildSimEngine("zone_transforms",1,0);
        var first=new Box(new BlockPos(8,2,12),new BlockPos(5,3,14),"西段");
        var second=new Box(new BlockPos(74,4,2),new BlockPos(76,4,5),"东段");
        var empty=new Box(new BlockPos(-92,5,-10),new BlockPos(-90,6,-8),"全空段");
        var source=Map.of(new BlockPos(5,2,12),Blocks.STONE.defaultBlockState(),new BlockPos(8,3,14),Blocks.DIRT.defaultBlockState(),
            new BlockPos(76,4,5),Blocks.OAK_PLANKS.defaultBlockState());
        var origin=new BlockPos(-54,64,-60);placement=realPlacement(List.of(first,second,empty),source,origin);
        set(placement,"rotation",Rotation.CLOCKWISE_90);set(placement,"mirror",Mirror.FRONT_BACK);
        var resolved=Map.of(origin.offset(-12,2,-5),Blocks.STONE.defaultBlockState(),origin.offset(-14,3,-8),Blocks.DIRT.defaultBlockState(),
            origin.offset(-5,4,-76),Blocks.OAK_PLANKS.defaultBlockState());
        blueprint.putAll(resolved);
        var plan=new GhastProjectionPlan();while(!plan.done())plan.tick();
        check(plan.zoned() && plan.minY()==66 && plan.maxY()==70 && plan.totalTargets()==resolved.size()
            && plan.zonesAt(69).isEmpty() && plan.zonesAt(70).isEmpty(),"transformed bounds, empty region or source count");
        for(var pos:resolved.keySet())check(plan.zonesAt(pos.getY()).equals(Set.of(BuildZoneGrid.ZoneId.of(pos))),"transformed signed region offset: "+pos);
        check(plan.previewDemand().equals(Map.of(Items.STONE,1L,Items.DIRT,1L,Items.OAK_PLANKS,1L)),"transformed material totals");
        if(realWindow){
            var near=origin.offset(-12,2,-5);var far=origin.offset(-5,4,-76);
            var target=new GhastTargetWorld(mc,placement);blocks.put(near.below(),Blocks.STONE.defaultBlockState());
            target.focusZone(BuildZoneGrid.ZoneId.of(near));
            check(target.world().getChunkSource().getLoadedChunksCount()==36 && target.world().getBlockState(near).is(Blocks.STONE)
                && target.world().getBlockState(near.below()).is(Blocks.STONE),"real target window lost transformed data or external foundation");
            target.focusZone(BuildZoneGrid.ZoneId.of(far));
            check(target.world().getChunkSource().getLoadedChunksCount()==36 && target.world().getBlockState(far).is(Blocks.OAK_PLANKS)
                && !target.world().getChunkSource().hasChunk(near.getX()>>4,near.getZ()>>4),"real target window did not evict the previous chunk");
            var edits=BuildMaterialRules.change(new com.google.gson.JsonObject(),"minecraft:stone","minecraft:cobblestone");
            edits=BuildMaterialRules.change(edits,"minecraft:oak_planks",BuildMaterialRules.OMIT);
            target=new GhastTargetWorld(mc,placement,new BuildMaterialRules(edits));
            target.focusZone(BuildZoneGrid.ZoneId.of(near));
            check(target.world().getBlockState(near).is(Blocks.COBBLESTONE) && target.world().getBlockState(near.below()).is(Blocks.STONE),
                "material replacement affected external foundation or missed transformed region");
            target.focusZone(BuildZoneGrid.ZoneId.of(far));
            check(target.world().getBlockState(far).isAir(),"omitted block reached printer");
            System.out.println("Real target window: transformed regions, material adjustments, external foundation, 36 chunks and eviction PASS");
        }
    }
}
