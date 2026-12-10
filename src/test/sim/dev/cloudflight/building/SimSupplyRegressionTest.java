package dev.cloudflight.building;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimSupplyRegressionTest {
    private static final BlockPos ORIGIN=new BlockPos(0,64,0);
    private static void target(BlockPos pos,BlockState state){
        blueprint.put(pos,state);blocks.put(pos.below(),Blocks.STONE.defaultBlockState());
    }
    static void run(int limit)throws Throwable{
        compositePlacements(limit);
        var variants=new BuildSimEngine("first_click_forms",1,limit);
        target(ORIGIN,Blocks.DEAD_BRAIN_CORAL_WALL_FAN.defaultBlockState().setValue(BaseCoralWallFanBlock.FACING,Direction.WEST).setValue(BlockStateProperties.WATERLOGGED,false));
        blocks.put(ORIGIN.east(),Blocks.STONE.defaultBlockState());
        target(ORIGIN.south(2),Blocks.DEAD_TUBE_CORAL_FAN.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,false));
        var sign=Blocks.OAK_SIGN.defaultBlockState();var signPos=ORIGIN.east(3);target(signPos,sign.setValue(BlockStateProperties.ROTATION_16,2));
        for(int rotation=0;rotation<16;rotation++){
            var wanted=sign.setValue(BlockStateProperties.ROTATION_16,rotation);
            check(GhastNativePlacement.click(rider,net.minecraft.world.phys.Vec3.atCenterOf(signPos).add(0,3,0),signPos,wanted,
                (net.minecraft.world.item.BlockItem)Items.OAK_SIGN,new ItemStack(Items.OAK_SIGN))!=null,"missing sign rotation "+rotation);
        }
        var hanging=Blocks.OAK_WALL_HANGING_SIGN.defaultBlockState().setValue(WallHangingSignBlock.FACING,Direction.NORTH);
        check(GhastPlacement.nativeItem(hanging) && GhastPlacement.nativeSide(hanging,Direction.EAST) && GhastPlacement.nativeSide(hanging,Direction.WEST)
            && !GhastPlacement.nativeSide(hanging,Direction.SOUTH),"wall hanging sign must attach on either end of its bar");
        var hangingPos=ORIGIN.east(7);var hangingItem=(net.minecraft.world.item.BlockItem)hanging.getBlock().asItem();
        for(var side:java.util.List.of(Direction.EAST,Direction.WEST)){
            var anchor=hangingPos.relative(side);blocks.put(anchor,Blocks.STONE.defaultBlockState());
            var click=GhastNativePlacement.click(rider,net.minecraft.world.phys.Vec3.atCenterOf(hangingPos).add(0,2,0),hangingPos,hanging,hangingItem,new ItemStack(hangingItem));
            check(click!=null && click.hit().getBlockPos().equals(anchor),"missing native hanging-sign anchor "+side);blocks.remove(anchor);
        }
        variants.execute();check(variants.nativeClicks==3 && variants.attempts==3 && variants.mining==0 && variants.delivered==3,"variants consumed extra materials or sent a wrong first click");

        var failed=new BuildSimEngine("persistent_wrong_type",1,limit);target(ORIGIN,Blocks.STONE.defaultBlockState());failed.execute(Set.of(ORIGIN));
        int bound=1+BuildCellLedger.MAX_SHORTAGE_RETRIES;
        check(failed.count("printer_protocol_rejected")==1 && failed.nativeClicks>0 && failed.count("replacement_next_batch")>0,"wrong block ID did not train a native retry across refills");
        check(failed.orders.size()==bound && failed.delivered==bound && "CELL_DEFER".equals(failed.journal.lastDeferred.get("faultLevel"))
            && failed.journal.lastDeferred.get("reason").toString().contains("补料"),"rework budget did not stop purchases: "+failed.journal.lastDeferred);

        var boxes=new BuildSimEngine("loose_box_blocks",1,limit);target(ORIGIN,Blocks.SHULKER_BOX.defaultBlockState());
        target(ORIGIN.east(),net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse("minecraft:red_shulker_box")).defaultBlockState());
        boxes.execute();check(boxes.delivered==2 && boxes.orders.size()==1,"empty building boxes not delivered as loose stock");

        var wet=new BuildSimEngine("water_bucket_stacks",1,limit);var dry=Blocks.OAK_SLAB.defaultBlockState();
        for(int index=0;index<40;index++){
            var pos=ORIGIN.offset(index%8,0,index/8);target(pos,dry.setValue(BlockStateProperties.WATERLOGGED,true));blocks.put(pos,dry);
        }
        wet.execute();check(wet.buckets==40 && rider.getInventory().countItem(Items.BUCKET)==40 && GhastInventory.emptySlots()>10,"empty buckets not consolidated during resupply");

        var tight=new BuildSimEngine("one_receipt_slot",1,limit);tight.add(Items.BEDROCK,35*64);target(ORIGIN,dry.setValue(BlockStateProperties.WATERLOGGED,true));
        tight.execute();check(tight.orders.size()==2 && tight.delivered==2 && tight.buckets==1,"one slot must fund the block first and then water");

        var composter=new BuildSimEngine("composter_level",1,limit);target(ORIGIN,Blocks.COMPOSTER.defaultBlockState().setValue(ComposterBlock.LEVEL,3));
        composter.execute(Set.of(ORIGIN));check(composter.delivered==1 && "没有安全的状态交互".equals(composter.journal.lastDeferred.get("reason")),"composter triggered extra supply or bypassed safe deferral: "+composter.journal.lastDeferred);
        inventoryMerge();
    }
    private static void compositePlacements(int limit)throws Throwable{
        var sim=new BuildSimEngine("composite_placements",1,limit);
        var pot=ORIGIN.east(2);var cake=ORIGIN.east(4);
        var lit=BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:light_blue_candle_cake")).defaultBlockState().setValue(BlockStateProperties.LIT,true);
        target(pot,Blocks.POTTED_DANDELION.defaultBlockState());
        target(cake,lit);
        target(ORIGIN,Blocks.STONE.defaultBlockState());blueprint.put(ORIGIN.above(),Blocks.STONE.defaultBlockState());
        sim.add(Items.STONE,2);
        sim.execute(Set.of(pot,cake));
        check(sim.orders.isEmpty() && sim.attempts==2 && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel"))
            && sim.run.cells.deferred.entries().stream().allMatch(entry->entry.reason().contains("人工放置")),
            "composite targets caused a pickup or lost their manual placement reason: "+sim.run.cells.deferred.entries());
        var ignition=new BuildSimEngine("existing_candle_cake",1,limit);
        target(cake,lit);blocks.put(cake,lit.setValue(BlockStateProperties.LIT,false));
        ignition.execute();check(ignition.candles==1 && ignition.delivered==1,"existing candle cake needs only ignition");
    }
    private static void inventoryMerge()throws Exception{
        var sim=new BuildSimEngine("inventory_merge",1,0);var inventory=rider.getInventory();
        for(int slot=0;slot<31;slot++)inventory.setItem(slot,new ItemStack(Items.BUCKET));
        var named=new ItemStack(Items.BUCKET);named.set(DataComponents.CUSTOM_NAME,Component.literal("do not merge"));inventory.setItem(31,named);
        inventory.setItem(32,new ItemStack(Items.STONE,45));inventory.setItem(33,new ItemStack(Items.STONE,30));
        rider.inventoryMenu.setCarried(new ItemStack(Items.DIRT));
        check(!sim.run.stock.inventory.mergeOneStack(),"cursor was overwritten");rider.inventoryMenu.setCarried(ItemStack.EMPTY);
        rider.containerMenu=allocate(net.minecraft.world.inventory.ShulkerBoxMenu.class);
        check(!sim.run.stock.inventory.mergeOneStack(),"merged through an external window");rider.containerMenu=rider.inventoryMenu;
        int merges=0;while(sim.run.stock.inventory.mergeOneStack())check(++merges<=31,"nonconvergent inventory merge");
        check(inventory.getItem(0).getCount()==16 && inventory.getItem(16).getCount()==15 && inventory.getItem(31)==named
            && inventory.getItem(32).getCount()==64 && inventory.getItem(33).getCount()==11 && GhastInventory.emptySlots()==31
            && rider.inventoryMenu.getCarried().isEmpty(),"incorrect stack limits, component matching or cursor remainder");
    }
}
