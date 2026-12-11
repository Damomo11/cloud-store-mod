package dev.cloudflight.building;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.util.EasyPlaceProtocol;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import static dev.cloudflight.building.BuildSimEngine.check;
import static dev.cloudflight.building.SimClient.*;

final class SimMiningToolTest {
    private static final BlockPos POS=new BlockPos(0,64,0);
    private static final BlockState STONE=Blocks.STONE.defaultBlockState(),COBBLE=Blocks.COBBLESTONE.defaultBlockState();

    static void run(int limit)throws Throwable{
        var protocol=Configs.Generic.EASY_PLACE_PROTOCOL;var previous=protocol.getOptionListValue();
        try{
            protocol.setOptionListValue(EasyPlaceProtocol.NONE);
            hotbarAndBackpack(limit);specialTools(limit);interrupt(limit,true);interrupt(limit,false);
            refuseDamaged(limit);inventoryGuards(limit);materialSwap(limit);selectionAndHandSpeed(limit);
        }finally{protocol.setOptionListValue(previous);}
        System.out.println("Mining tools: authoritative hands, ordered hotbar/SWAP, repair, enchantments, durability, abort/restart and fallback speed PASS");
    }
    private static BuildSimEngine fixture(BlockState actual,BlockState wanted,int limit)throws Exception{
        var sim=new BuildSimEngine("mining_tools",1,limit);
        blocks.put(POS.below(),STONE);blocks.put(POS,actual);blueprint.put(POS,wanted);
        sim.inventory.stock(0,new ItemStack(wanted.getBlock().asItem()));sim.park(POS.getY());return sim;
    }
    private static void step(BuildSimEngine sim){
        time++;sim.drain();mc.gameMode.tick();sim.run.ticks++;sim.run.executor.tick();sim.drain();sim.run.prune();
    }
    private static void finish(BuildSimEngine sim){
        var wanted=blueprint.get(POS);
        while(time<Math.min(400,sim.limit) && sim.serverState(POS)!=wanted)step(sim);
        check(sim.serverState(POS)==wanted && !sim.run.cells.current.containsKey(POS),"missing repair receipt: "+sim.serverState(POS)+" -> "+wanted);
    }
    private static void assertHand(BuildSimEngine.MiningUse use,ItemStack expected){
        check(use.tick()>use.switchTick() && ItemStack.isSameItemSameComponents(expected,use.clientHand())
            && ItemStack.isSameItemSameComponents(expected,use.serverHand()),"mining before sync or with wrong tool: "+use+" expected="+expected);
    }
    private static void switchAndRepair(BuildSimEngine sim,ItemStack tool,int target,int swaps){
        step(sim);int switchTick=sim.run.ticks;
        check(sim.lastSwitchTick==switchTick && rider.getInventory().getSelectedSlot()==target && sim.inventory.swaps==swaps
            && ItemStack.isSameItemSameComponents(rider.getMainHandItem(),tool),"did not select "+tool+" into slot "+target);
        sim.run.executor.tick();
        check(sim.miningStarts==0 && sim.miningContinues==0,"mined in selection tick");
        step(sim);var first=sim.miningToolsUsed.getFirst();
        check(first.start() && first.tick()==switchTick+1 && first.switchTick()==switchTick && sim.mining==0
            && POS.equals(sim.miningPos) && sim.miningProgress>0f,"missing next-tick progressive start: "+first);
        finish(sim);
        check(sim.mining==1 && sim.miningStarts==1 && sim.miningContinues>0 && sim.miningToolsUsed.size()<=12,"expected one fast repair with "+tool);
        for(var use:sim.miningToolsUsed)assertHand(use,tool);
        for(var inventory:List.of(rider.getInventory(),sim.inventory.slots)){
            var used=inventory.getItem(target);
            check(used.is(tool.getItem()) && used.getDamageValue()==tool.getDamageValue()+1,"repair did not spend exactly one durability: "+used);
        }
    }
    private static void hotbarAndBackpack(int limit)throws Exception{
        var stairs=Blocks.COBBLESTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.EAST);
        var sim=fixture(stairs.setValue(StairBlock.HALF,Half.TOP).setValue(StairBlock.FACING,Direction.WEST),stairs,limit);
        var pick=new ItemStack(Items.DIAMOND_PICKAXE);sim.inventory.stock(4,pick);switchAndRepair(sim,pick,4,0);

        sim=fixture(STONE,COBBLE,limit);sim.inventory.stock(18,pick);switchAndRepair(sim,pick,0,1);
        sim=fixture(STONE,COBBLE,limit);sim.inventory.stock(0,new ItemStack(Items.DIAMOND_AXE));
        sim.inventory.stock(3,new ItemStack(Items.COBBLESTONE));sim.inventory.stock(18,pick);switchAndRepair(sim,pick,1,1);
        check(sim.inventory.slots.getItem(0).is(Items.DIAMOND_AXE),"pick SWAP displaced a hotbar tool");
    }
    private static ItemStack enchanted(Item item,ResourceKey<Enchantment> key,int level){
        var stack=new ItemStack(item);stack.enchant(mc.level.registryAccess().getOrThrow(key),level);return stack;
    }
    private static ItemStack worn(Item item,int remaining){
        var tool=new ItemStack(item);tool.setDamageValue(tool.getMaxDamage()-remaining);return tool;
    }
    private static void specialTools(int limit)throws Exception{
        var sim=fixture(Blocks.OAK_PLANKS.defaultBlockState(),COBBLE,limit);var axe=new ItemStack(Items.DIAMOND_AXE);
        sim.inventory.stock(1,new ItemStack(Items.DIAMOND_PICKAXE));sim.inventory.stock(6,axe);switchAndRepair(sim,axe,6,0);
        for(var glass:List.of(Blocks.GLASS,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:blue_stained_glass")))){
            sim=fixture(glass.defaultBlockState(),COBBLE,limit);var silk=enchanted(Items.IRON_PICKAXE,Enchantments.SILK_TOUCH,1);
            sim.inventory.stock(1,new ItemStack(Items.IRON_PICKAXE));sim.inventory.stock(2,silk);switchAndRepair(sim,silk,2,0);
        }
        sim=fixture(STONE,COBBLE,limit);var fast=enchanted(Items.DIAMOND_PICKAXE,Enchantments.EFFICIENCY,5);
        sim.inventory.stock(1,new ItemStack(Items.DIAMOND_PICKAXE));sim.inventory.stock(5,fast);switchAndRepair(sim,fast,5,0);
        check(sim.miningToolsUsed.size()==2,"efficiency V diamond pick did not mine stone in two hits");
        sim=fixture(STONE,COBBLE,limit);var fragile=worn(Items.NETHERITE_PICKAXE,5);var iron=new ItemStack(Items.IRON_PICKAXE);
        sim.inventory.stock(1,fragile);sim.inventory.stock(7,iron);switchAndRepair(sim,iron,7,0);
        check(ItemStack.isSameItemSameComponents(fragile,sim.inventory.slots.getItem(1)),"wore out the fragile netherite pick");
    }
    private static void interrupt(int limit,boolean damage)throws Exception{
        var sim=fixture(STONE,COBBLE,limit);var first=worn(Items.NETHERITE_PICKAXE,11);var spare=new ItemStack(Items.IRON_PICKAXE);
        sim.inventory.stock(0,first);sim.inventory.stock(1,new ItemStack(Items.COBBLESTONE));sim.inventory.stock(5,spare);
        step(sim);step(sim);check(sim.miningStarts==1 && sim.miningContinues==1 && sim.miningProgress>0f,"expected active mining");
        var atLimit=worn(Items.NETHERITE_PICKAXE,10);
        if(damage)sim.inventory.stock(0,atLimit);else rider.getInventory().setSelectedSlot(8);
        step(sim);
        check(sim.miningStarts==1 && sim.miningContinues==1 && sim.miningPos==null && sim.miningProgress==0f
            && !sim.run.executor.mining() && rider.getInventory().getSelectedSlot()==(damage?5:0),"did not abort and reselect after inventory change");
        step(sim);check(sim.miningStarts==2 && sim.miningToolsUsed.getLast().start(),"did not restart after sync");finish(sim);
        for(int index=0;index<sim.miningToolsUsed.size();index++)assertHand(sim.miningToolsUsed.get(index),damage && index>=2?spare:first);
        check(sim.mining==1 && sim.inventory.slots.getItem(0).getDamageValue()==atLimit.getDamageValue(),"consumed netherite past its safety floor");
    }
    private static void refuseDamaged(int limit)throws Exception{
        var sim=fixture(STONE,COBBLE,limit);var fragile=worn(Items.NETHERITE_PICKAXE,1);
        for(int slot=0;slot<36;slot++)sim.inventory.stock(slot,fragile);
        check(BuildToolSelector.bestSlot(rider,STONE)==-1,"accepted a damaged-only inventory");step(sim);
        check(sim.miningStarts==0 && sim.miningContinues==0 && sim.miningToolsUsed.isEmpty() && sim.serverState(POS)==STONE
            && "CELL_DEFER".equals(sim.journal.lastDeferred.get("faultLevel"))
            && sim.run.cells.deferred.entries().getFirst().reason().contains("工具耐久不足"),"did not retain unsafe cell");
        for(int slot=0;slot<36;slot++)check(ItemStack.isSameItemSameComponents(fragile,sim.inventory.slots.getItem(slot)),"damaged tool in slot "+slot);
    }
    private static void inventoryGuards(int limit)throws Exception{
        var sim=fixture(STONE,COBBLE,limit);var pick=new ItemStack(Items.DIAMOND_PICKAXE);
        sim.inventory.stock(4,pick);sim.inventory.stock(6,new ItemStack(Items.DIRT));
        rider.containerMenu=ChestMenu.oneRow(7,rider.getInventory());step(sim);rider.containerMenu=rider.inventoryMenu;
        rider.inventoryMenu.setCarried(new ItemStack(Items.STICK));step(sim);rider.inventoryMenu.setCarried(ItemStack.EMPTY);
        check(sim.lastSwitchTick==-1 && sim.miningStarts==0,"mined or switched in disputed inventory");
        check(sim.run.executor.selectSlot(Items.DIRT),"fixture could not change material");sim.run.executor.tick();
        check(rider.getInventory().getSelectedSlot()==6 && sim.miningStarts==0,"second selection or premature mining in material-switch tick");
        switchAndRepair(sim,pick,4,0);
    }
    private static void materialSwap(int limit)throws Exception{
        var sim=fixture(Blocks.AIR.defaultBlockState(),COBBLE,limit);var pick=new ItemStack(Items.DIAMOND_PICKAXE);
        sim.inventory.stock(0,pick);sim.inventory.stock(18,new ItemStack(Items.COBBLESTONE));step(sim);
        check(sim.serverState(POS)==COBBLE && sim.inventory.swaps==1 && sim.inventory.slots.getSelectedSlot()==1
            && rider.getInventory().getSelectedSlot()==1 && ItemStack.isSameItemSameComponents(pick,sim.inventory.slots.getItem(0)),"placing material displaced the pick");
    }
    private static void selectionAndHandSpeed(int limit)throws Throwable{
        var sim=fixture(STONE,COBBLE,limit);var torch=Blocks.TORCH.defaultBlockState();var pick=new ItemStack(Items.DIAMOND_PICKAXE);
        sim.inventory.stock(0,pick);sim.inventory.stock(3,pick);sim.inventory.stock(35,pick);rider.getInventory().setSelectedSlot(3);
        check(BuildToolSelector.bestSlot(rider,STONE)==3 && BuildToolSelector.bestSlot(rider,torch)==1,"selected-slot tie or instant-block tool wear");
        rider.getInventory().setSelectedSlot(7);
        check(BuildToolSelector.bestSlot(rider,STONE)==0 && BuildToolSelector.bestSlot(rider,torch)==7,"hotbar/index tie or pointless hand switch");
        for(var block:List.of(Blocks.GLASS_PANE,BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:cyan_stained_glass_pane")),Blocks.TINTED_GLASS,Blocks.ICE,Blocks.PACKED_ICE,Blocks.BLUE_ICE,
            Blocks.GLOWSTONE,Blocks.SEA_LANTERN,Blocks.BOOKSHELF,Blocks.AMETHYST_CLUSTER,Blocks.SMALL_AMETHYST_BUD,Blocks.SCULK,Blocks.SCULK_VEIN,
            Blocks.CALIBRATED_SCULK_SENSOR,Blocks.BRAIN_CORAL_BLOCK,Blocks.TUBE_CORAL_FAN,Blocks.FIRE_CORAL_WALL_FAN,Blocks.GRASS_BLOCK,Blocks.MYCELIUM,
            Blocks.PODZOL,Blocks.MELON))check(BuildToolSelector.prefersSilkTouch(block.defaultBlockState()),"missing Silk Touch preference: "+block);
        check(!BuildToolSelector.prefersSilkTouch(STONE) && BuildToolSelector.destroyProgress(Blocks.BEDROCK.defaultBlockState(),pick)==0f
            && BuildToolSelector.destroyProgress(torch,pick)==1f,"invalid hardness or Silk Touch preference");
        for(int max:List.of(9,50,250)){
            var tool=new ItemStack(Items.IRON_PICKAXE);tool.set(DataComponents.MAX_DAMAGE,max);int floor=max==9?1:max==50?5:10;
            tool.setDamageValue(max-floor);check(!BuildToolSelector.isSafeTool(tool),"allowed tool at floor for "+max);
            tool.setDamageValue(max-floor-1);check(BuildToolSelector.isSafeTool(tool),"rejected tool above floor for "+max);
        }
        sim=new BuildSimEngine("hand_stone",1,limit);blueprint.put(POS,COBBLE);blocks.put(POS,STONE);blocks.put(POS.below(),STONE);
        sim.inventory.stock(3,new ItemStack(Items.COBBLESTONE));sim.execute();
        int hits=sim.miningToolsUsed.size();check(sim.mining==1 && hits>=150 && hits<=151,"bare stone took "+hits+" hits");
        for(var use:sim.miningToolsUsed)assertHand(use,ItemStack.EMPTY);
    }
}
