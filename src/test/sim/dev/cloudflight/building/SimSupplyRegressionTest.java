package dev.cloudflight.building;

import com.google.gson.*;
import java.util.List;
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
        trackedWithdrawal(limit);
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

        var dry=Blocks.OAK_SLAB.defaultBlockState();

        var tight=new BuildSimEngine("one_receipt_slot",1,limit);tight.add(Items.BEDROCK,35*64);target(ORIGIN,dry.setValue(BlockStateProperties.WATERLOGGED,true));
        tight.execute();check(tight.orders.size()==2 && tight.delivered==2 && tight.buckets==1,"one slot must fund the block first and then water");

        var composter=new BuildSimEngine("composter_level",1,limit);target(ORIGIN,Blocks.COMPOSTER.defaultBlockState().setValue(ComposterBlock.LEVEL,3));
        composter.execute(Set.of(ORIGIN));check(composter.delivered==1 && "堆肥桶需要指定投入物或等待熟成，保留现有内容".equals(composter.journal.lastDeferred.get("reason")),"composter triggered extra supply or bypassed safe deferral: "+composter.journal.lastDeferred);
        defaultInventoryPolicy(limit);
        System.setProperty("tslhub.autoMerge","true");
        try{
            var wet=new BuildSimEngine("water_bucket_stacks",1,limit);
            for(int index=0;index<40;index++){
                var pos=ORIGIN.offset(index%8,0,index/8);target(pos,dry.setValue(BlockStateProperties.WATERLOGGED,true));blocks.put(pos,dry);
            }
            wet.execute();check(wet.buckets==40 && rider.getInventory().countItem(Items.BUCKET)==40 && !wet.inventory.clicks.isEmpty() && GhastInventory.emptySlots()>10,"empty buckets not consolidated during resupply");
            inventoryMerge();inventoryFaults();manualPause(false);manualPause(true);
        }finally{System.clearProperty("tslhub.autoMerge");}
        SimTraceBacklogTest.run();
    }
    private static void defaultInventoryPolicy(int limit)throws Throwable{
        check(!GhastInventory.autoMergeEnabled(),"automatic pickup enabled by default");
        var roomy=new BuildSimEngine("default_merge_disabled",1,limit);
        roomy.inventory.stock(5,new ItemStack(Items.BUCKET,5));roomy.inventory.stock(4,new ItemStack(Items.BUCKET,2));
        target(ORIGIN,Blocks.STONE.defaultBlockState());roomy.execute();
        check(roomy.orders.size()==1 && roomy.inventory.clicks.isEmpty() && roomy.inventory.slots.getItem(5).getCount()==5,"work or resupply probed the cursor by default");
        var full=new BuildSimEngine("manual_space",1,limit);full.add(Items.BEDROCK,36*64);
        full.inventory.stock(5,new ItemStack(Items.BUCKET,5));full.inventory.stock(4,new ItemStack(Items.BUCKET,2));
        target(ORIGIN,Blocks.STONE.defaultBlockState());full.start();
        for(int tick=0;tick<limit && GhastBuilder.active();tick++)full.tick();
        check(full.run.phase().equals("paused") && full.run.status.contains("手动整理背包") && full.orders.isEmpty() && full.inventory.clicks.isEmpty(),"no room: "+full.run.status);
        var carried=new BuildSimEngine("manual_cursor",1,limit);target(ORIGIN,Blocks.STONE.defaultBlockState());carried.start();
        rider.inventoryMenu.setCarried(new ItemStack(Items.DIAMOND));
        for(int tick=0;tick<limit && GhastBuilder.active();tick++)carried.tick();
        check(carried.run.phase().equals("paused") && carried.run.status.contains("光标") && carried.orders.isEmpty() && carried.inventory.clicks.isEmpty()
            && rider.inventoryMenu.getCarried().is(Items.DIAMOND),"default mode disturbed player's cursor");
    }
    private static void manualPause(boolean pendingCorrection)throws Exception{
        var sim=new BuildSimEngine("manual_merge_pause",1,0);sim.inventory.stock(0,new ItemStack(Items.STONE,60));sim.inventory.stock(35,new ItemStack(Items.STONE,10));
        target(ORIGIN,Blocks.STONE.defaultBlockState());sim.start();
        var inventory=sim.run.stock.inventory;check(inventory.mergeOneStack(),"missing partial stacks");
        for(int ticks=0;ticks<8;ticks++){time++;sim.drain();}
        inventory.tickMerge();
        for(int ticks=0;ticks<8;ticks++){time++;sim.drain();}
        var packet=new net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket(pendingCorrection?35:6,new ItemStack(Items.DIRT));sim.inventory.receive(packet);
        GhastBuilder.pause("玩家核对背包");inventory.cancel();
        for(int ticks=0;ticks<8;ticks++){time++;sim.drain();}
        if(pendingCorrection)check(sim.inventory.clicks.equals(List.of(35,36)) && sim.inventory.menu.getCarried().getCount()==6 && inventory.mergeNotice().contains("原槽 35"),"returned through pending source correction");
        else check(sim.inventory.clicks.equals(List.of(35,36,35)) && sim.inventory.slots.getItem(0).getCount()==64 && sim.inventory.slots.getItem(35).getCount()==6
            && sim.inventory.menu.getCarried().isEmpty() && inventory.mergeNotice().contains("尚未确认"),"manual pause lost or duplicated the six-item remainder");
        check(!GhastBuilder.active() && sim.run.status.contains(inventory.mergeNotice()) && !GhastPacketTrace.applied(rider.connection,packet)
            && !GhastPacketTrace.pendingInventory(rider.inventoryMenu.containerId,35,0),"paused receipt authorized more work");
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
    private static void trackedWithdrawal(int limit)throws Throwable{
        var sim=new BuildSimEngine("tracked_retry",1,limit);
        target(ORIGIN,Blocks.STONE.defaultBlockState());target(ORIGIN.east(),Blocks.STONE.defaultBlockState());
        sim.execute();
        check(sim.withdrawPosts==2 && sim.orders.size()==1 && sim.debited==2 && sim.delivered==2
            && sim.count("withdraw_intent")==1 && sim.count("delivery_verified")==1,"original replay charged or delivered twice");
        String id=sim.orders.keySet().iterator().next();
        check(sim.statusReads.stream().allMatch(row->row.get("requestId").getAsString().equals(id))
            && sim.statusReads.stream().map(row->row.get("status").getAsString()).distinct().toList().equals(List.of("not_found","running","delivered")),"client did not poll original: "+sim.statusReads);
        var receipt=sim.statusReads.getLast().getAsJsonObject("receipt");var lines=receipt.getAsJsonArray("delivered");var line=lines.get(0).getAsJsonObject();
        check(receipt.get("outcome").getAsString().equals("delivered") && lines.size()==1 && line.get("amount").getAsInt()==2
            && line.get("itemId").getAsString().equals("minecraft:stone") && line.get("itemKey").getAsString().equals("minecraft:stone|"+"a".repeat(40)),"wrong original receipt: "+receipt);

        String withdraw="/api/action/withdraw";var body=new JsonObject();body.addProperty("targetUsername","Builder");
        var item=line.deepCopy();item.remove("itemId");item.addProperty("looseOnly",true);var items=new JsonArray();items.add(item);body.add("items",items);
        for(String route:List.of(withdraw,withdraw+"/status")){
            for(String invalid:new String[]{null," ","00000000-0000-0000-0000-000000000000"}){
                if(invalid==null)body.remove("requestId");else body.addProperty("requestId",invalid);
                try{sim.cloudReply(route,body);throw new AssertionError("accepted invalid wire ID: "+invalid);}catch(IllegalArgumentException rejected){check(rejected.getMessage().contains("编号无效"),"wrong rejection");}
            }
        }
        body.addProperty("requestId",id);sim.cloudReply(withdraw,body);
        item.addProperty("amount",3);
        try{sim.cloudReply(withdraw,body);throw new AssertionError("accepted changed order contents");}catch(IllegalArgumentException rejected){check(rejected.getMessage().contains("内容不一致"),"wrong conflict");}
        time+=400;sim.drain();check(sim.debited==2 && sim.delivered==2 && sim.cloudReply(withdraw+"/status",body).getAsJsonObject("withdrawal").get("receipt").equals(receipt),"retry changed a settled order");
    }
    private static void inventoryMerge()throws Exception{
        var sim=new BuildSimEngine("inventory_merge",1,0);var inventory=rider.getInventory();
        for(int slot=0;slot<31;slot++)sim.inventory.stock(slot,new ItemStack(Items.BUCKET));
        var named=new ItemStack(Items.BUCKET);named.set(DataComponents.CUSTOM_NAME,Component.literal("do not merge"));sim.inventory.stock(31,named);
        sim.inventory.stock(32,new ItemStack(Items.STONE,45));sim.inventory.stock(33,new ItemStack(Items.STONE,30));
        rider.inventoryMenu.setCarried(new ItemStack(Items.DIRT));
        try{sim.run.stock.inventory.mergeOneStack();throw new AssertionError("cursor was overwritten");}catch(IllegalStateException expected){}rider.inventoryMenu.setCarried(ItemStack.EMPTY);
        rider.containerMenu=allocate(net.minecraft.world.inventory.ShulkerBoxMenu.class);
        try{sim.run.stock.inventory.mergeOneStack();throw new AssertionError("merged through an external window");}catch(IllegalStateException expected){}rider.containerMenu=rider.inventoryMenu;
        int merges=0;while(sim.run.stock.inventory.mergeOneStack()){
            check(++merges<=31,"nonconvergent inventory merge");
            while(sim.run.stock.inventory.merging()){time++;sim.drain();sim.run.stock.inventory.tickMerge();}
        }
        check(inventory.getItem(0).getCount()==16 && inventory.getItem(16).getCount()==15 && ItemStack.matches(inventory.getItem(31),named)
            && inventory.getItem(32).getCount()==64 && inventory.getItem(33).getCount()==11 && GhastInventory.emptySlots()==31
            && rider.inventoryMenu.getCarried().isEmpty(),"incorrect stack limits, component matching or cursor remainder");
        for(int index=0;index<36;index++)check(ItemStack.matches(inventory.getItem(index),sim.inventory.slots.getItem(index)),"authoritative split "+index);
    }
    private static void inventoryFaults()throws Throwable{
        for(var fault:SimInventory.Fault.values()){
            var connection=rider.connection;
            var sim=new BuildSimEngine("merge_fault",1,2000);sim.inventory.fault=fault;sim.minDelay=sim.maxDelay=4;
            sim.inventory.predict=true;
            rider.getInventory().setSelectedSlot(1);
            sim.add(Items.BEDROCK,36*64);
            var buckets=new ItemStack(Items.BUCKET,10);buckets.set(DataComponents.CUSTOM_NAME,Component.literal("tagged"));
            sim.inventory.stock(0,buckets);sim.inventory.stock(35,buckets.copyWithCount(9));
            sim.inventory.stock(8,new ItemStack(Items.DIRT,19));sim.inventory.stock(9,new ItemStack(Items.DIRT,14));
            target(ORIGIN,Blocks.STONE.defaultBlockState());sim.start();
            int before=-1;
            for(int tick=0;tick<sim.limit && GhastBuilder.active();tick++){
                sim.tick();
                if(before<0 && !sim.inventory.clicks.isEmpty())before=sim.quotes;
                if(sim.run.stock.inventory.merging() && GhastBuilder.active()){
                    check(before==sim.quotes && sim.orders.isEmpty(),"disputed slot funded an order: "+fault);
                    check(!sim.run.executor.selectSlot(Items.BEDROCK) && GhastBuilder.waitingForMaterialSwitch(Blocks.AIR.defaultBlockState(),new net.minecraft.world.item.Item[]{Items.DIRT}),"material switch during dispute: "+fault);
                }
            }
            for(int tick=0;tick<10;tick++){time++;sim.drain();}
            set(rider,"connection",connection);mc.player=rider;
            check(before>=0 && !GhastBuilder.active(),"merge did not finish: "+fault+" "+sim.journal.lastFault);
            var slots=sim.inventory.slots;var cursor=sim.inventory.menu.getCarried();
            int total=0;for(var stack:java.util.List.of(slots.getItem(0),slots.getItem(35),cursor))if(stack.is(Items.BUCKET))total+=stack.getCount();
            check(total==19,"server two-slot/cursor total: "+fault);
            if(Set.of(SimInventory.Fault.NONE,SimInventory.Fault.FULL_REFRESH,SimInventory.Fault.UNRELATED,SimInventory.Fault.PLAYER_SLOT).contains(fault)){
                check(sim.serverState(ORIGIN).is(Blocks.STONE) && sim.orders.size()==1 && cursor.isEmpty() && slots.getItem(0).getCount()==16 && slots.getItem(35).getCount()==3
                    && slots.getItem(8).getCount()==33 && sim.inventory.clicks.equals(java.util.List.of(35,36,35,9,44)),"committed wrong slots or failed to fund: "+sim.inventory.clicks);
            }else{
                check(sim.orders.isEmpty() && before==sim.quotes && "paused".equals(sim.run.phase()),"dispute did not pause: "+fault+" "+sim.run.status);
                if(fault!=SimInventory.Fault.CANCEL_FIRST){
                    check(sim.run.stock.inventory.merging() && sim.count("merge_cancelled")==1 && sim.run.status.contains("原槽 35") && sim.run.status.contains("光标")
                        && sim.run.status.contains("9") && sim.run.status.contains("bucket"),"pause lost residual evidence: "+fault+" "+sim.run.status);
                    sim.run.stock.inventory.cancel();
                }
                if(fault==SimInventory.Fault.CANCEL_SECOND || fault==SimInventory.Fault.CANCEL_FIRST){
                    check(sim.run.status.contains("未执行") && cursor.isEmpty() && ItemStack.matches(slots.getItem(35),buckets.copyWithCount(9)) && slots.getItem(0).getCount()==10
                        && sim.inventory.clicks.equals(fault==SimInventory.Fault.CANCEL_SECOND?List.of(35,36,35):List.of(35)),"cancelled pickup was replayed: "+sim.inventory.clicks);
                }else{
                    check(sim.inventory.clicks.size()==1 && cursor.getCount()==9 && slots.getItem(0).getCount()==10,"blind recovery click: "+fault);
                    check(fault==SimInventory.Fault.PICKUP?slots.getItem(35).is(Items.DIAMOND):slots.getItem(35).isEmpty(),"wrong source after abort: "+fault);
                }
            }
        }
        System.out.println("Inventory: authoritative slots 9/35/36/44, remainder, components, cancellation/resync/pickup/window/epoch/missing receipt PASS");
    }
}
