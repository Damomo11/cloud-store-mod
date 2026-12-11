package dev.cloudflight.building;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.storage.TagValueInput;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimCheckpointCTest {
    private static final BlockPos BASE=new BlockPos(0,64,0);
    private static final BlockState STONE=Blocks.STONE.defaultBlockState(),COBBLE=Blocks.COBBLESTONE.defaultBlockState();

    static void run(int limit)throws Throwable{
        var sim=new BuildSimEngine("sign_support",1,limit);
        var bell=Blocks.BELL.defaultBlockState();
        support(Direction.UP,Blocks.OAK_SIGN.defaultBlockState(),true);
        support(Direction.UP,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_banner")).defaultBlockState(),true);
        support(Direction.DOWN,Blocks.OAK_HANGING_SIGN.defaultBlockState(),true);
        support(Direction.UP,bell.setValue(BellBlock.ATTACHMENT,BellAttachType.FLOOR),true);
        support(Direction.DOWN,bell.setValue(BellBlock.ATTACHMENT,BellAttachType.CEILING),true);
        for(var side:Direction.Plane.HORIZONTAL){
            support(side,Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING,side),true);
            support(side,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_wall_banner")).defaultBlockState().setValue(WallBannerBlock.FACING,side),true);
            support(side,bell.setValue(BellBlock.ATTACHMENT,BellAttachType.SINGLE_WALL).setValue(BellBlock.FACING,side.getOpposite()),true);
        }
        support(Direction.UP,Blocks.CHEST.defaultBlockState(),false);
        support(Direction.EAST,Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING,Direction.NORTH),false);
        var hanging=Blocks.OAK_WALL_HANGING_SIGN.defaultBlockState().setValue(WallHangingSignBlock.FACING,Direction.NORTH);
        support(Direction.EAST,hanging,true);
        blocks.put(BASE.east(2),STONE);support(Direction.EAST,hanging,false);blocks.remove(BASE.east(2));
        var doubleBell=bell.setValue(BellBlock.ATTACHMENT,BellAttachType.DOUBLE_WALL).setValue(BellBlock.FACING,Direction.EAST);
        support(Direction.EAST,doubleBell,true);support(Direction.WEST,doubleBell,true);
        blocks.put(BASE.east(2),STONE);support(Direction.EAST,doubleBell,false);blocks.remove(BASE.east(2));

        var signPos=BASE.above();var signState=Blocks.OAK_SIGN.defaultBlockState();
        blueprint.put(BASE,STONE);blocks.put(BASE,COBBLE);blocks.put(signPos,signState);
        var sign=new SignBlockEntity(signPos,signState);
        var text=TagParser.parseCompoundFully("{front_text:{messages:['keep this sign','','','']}}");
        var registries=mc.level.registryAccess();sign.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING,registries,text));
        var saved=sign.saveCustomOnly(registries);check(saved.toString().contains("keep this sign"),"fixture lost sign text");
        blockEntities.put(signPos,sign);var free=BASE.east(3);blueprint.put(free,STONE);blocks.put(free.below(),STONE);
        sim.execute(Set.of(BASE));
        check(sim.miningStarts==0 && sim.miningContinues==0 && sim.mining==0 && sim.serverState(BASE)==COBBLE
            && sim.serverState(signPos)==signState && blockEntities.get(signPos)==sign && saved.equals(sign.saveCustomOnly(registries))
            && sim.serverState(free)==STONE,"support or sign changed, or unrelated work stopped");
        check(sim.journal.deferredAtScan==1 && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel")) && sim.run.cells.deferred.entries().getFirst().reason().contains("支撑现有告示牌"),"missing support ledger");
        var protocol=Configs.Generic.EASY_PLACE_PROTOCOL;var previous=protocol.getOptionListValue();
        try{
            for(var mode:List.of(EasyPlaceProtocol.AUTO,EasyPlaceProtocol.NONE)){
                protocol.setOptionListValue(mode);manualMaterials(limit);
            }
            legalPlacements(limit);
        }finally{protocol.setOptionListValue(previous);}
    }
    private static void support(Direction side,BlockState neighbor,boolean expected){
        blocks.put(BASE,COBBLE);var pos=BASE.relative(side);blocks.put(pos,neighbor);
        var reason=GhastMiningGuard.protectionAt(mc.level,BASE,COBBLE);
        check((reason!=null)==expected,side+" "+neighbor+" support protection: "+reason);blocks.remove(pos);
    }
    private static void manualMaterials(int limit)throws Throwable{
        var sim=new BuildSimEngine("material_actions",1,limit);var targets=new LinkedHashSet<BlockPos>();
        for(var block:List.of(Blocks.FARMLAND,Blocks.DIRT_PATH,Blocks.WATER_CAULDRON,Blocks.LAVA_CAULDRON,Blocks.POWDER_SNOW_CAULDRON)){
            var pos=BASE.east(targets.size());targets.add(pos);blueprint.put(pos,block.defaultBlockState());blocks.put(pos.below(),STONE);
        }
        var free=BASE.south(2);blueprint.put(free,STONE);blocks.put(free.below(),STONE);
        var cache=MaterialCache.getInstance();
        check(cache.getItems(Blocks.FARMLAND.defaultBlockState()).getFirst().is(Items.DIRT),"missing real farmland alias");
        var full=Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL,3);
        check(cache.getItems(full).stream().map(stack->stack.getItem()).toList().equals(List.of(Items.CAULDRON,Items.WATER_BUCKET)),"missing real cauldron components");
        blueprint.put(BASE.east(2),full);
        sim.execute(targets);
        for(var pos:targets){
            var wanted=blueprint.get(pos);check(sim.run.plan.manualPlacementReason(pos,wanted,Blocks.AIR.defaultBlockState())!=null
                && sim.run.plan.placementCosts(wanted).isEmpty() && sim.run.stock.requiredItem(pos,wanted).isEmpty() && sim.serverState(pos).isAir(),"non-executable material: "+wanted);
        }
        check(sim.serverState(free)==STONE && sim.attempts==1 && sim.miningStarts==0 && sim.debited==1 && sim.delivered==1
            && sim.count("print_stalled")==0 && sim.journal.deferredAtScan==targets.size() && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel"))
            && sim.run.cells.deferred.entries().stream().allMatch(entry->entry.reason().contains("人工放置")),"manual targets ordered materials, stalled or attempted a repair");
    }
    private static void legalPlacements(int limit)throws Throwable{
        var sim=new BuildSimEngine("legal_material_actions",1,limit);
        var torch=Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING,Direction.WEST);
        var coral=Blocks.DEAD_BRAIN_CORAL_WALL_FAN.defaultBlockState().setValue(BaseCoralWallFanBlock.FACING,Direction.WEST).setValue(BlockStateProperties.WATERLOGGED,false);
        var stairs=Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        blueprint.put(BASE,torch);blocks.put(BASE.east(),STONE);
        blueprint.put(BASE.south(2),coral);blocks.put(BASE.south(2).east(),STONE);
        blueprint.put(BASE.east(4),stairs);blocks.put(BASE.east(4),Blocks.WATER.defaultBlockState());
        blueprint.put(BASE.east(6),Blocks.CAULDRON.defaultBlockState());
        var door=Blocks.OAK_DOOR.defaultBlockState();var foot=BASE.east(8);
        blueprint.put(foot,door);blueprint.put(foot.above(),door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
        var bed=BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:red_bed")).defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        blueprint.put(BASE.south(5),bed);blueprint.put(BASE.south(5).east(),bed.setValue(BedBlock.PART,BedPart.HEAD));
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.EAST).setValue(ChestBlock.TYPE,ChestType.LEFT);
        var left=BASE.south(5).east(5);blueprint.put(left,chest);blueprint.put(left.relative(ChestBlock.getConnectedDirection(chest)),chest.setValue(ChestBlock.TYPE,ChestType.RIGHT));
        for(var pos:blueprint.keySet())if(!blueprint.containsKey(pos.below()))blocks.put(pos.below(),STONE);
        sim.execute();check(sim.attempts==8 && sim.miningStarts==0 && sim.count("print_stalled")==0,"legal forms were not built directly");
    }
}
