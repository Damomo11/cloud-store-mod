package dev.cloudflight.building;

import java.util.Set;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

final class BuildToolSelector {
    private BuildToolSelector(){}

    private static final Set<Block> SILK_BLOCKS=Set.of(Blocks.GLASS,Blocks.GLASS_PANE,Blocks.TINTED_GLASS,
        Blocks.ICE,Blocks.PACKED_ICE,Blocks.BLUE_ICE,Blocks.GLOWSTONE,Blocks.SEA_LANTERN,Blocks.BOOKSHELF,Blocks.CHISELED_BOOKSHELF,
        Blocks.SCULK,Blocks.SCULK_VEIN,Blocks.SCULK_SENSOR,Blocks.CALIBRATED_SCULK_SENSOR,Blocks.SCULK_CATALYST,Blocks.SCULK_SHRIEKER,
        Blocks.DEAD_TUBE_CORAL_BLOCK,Blocks.DEAD_BRAIN_CORAL_BLOCK,Blocks.DEAD_BUBBLE_CORAL_BLOCK,Blocks.DEAD_FIRE_CORAL_BLOCK,Blocks.DEAD_HORN_CORAL_BLOCK,
        Blocks.MYCELIUM,Blocks.GRASS_BLOCK,Blocks.PODZOL,Blocks.MELON);

    static boolean isSafeTool(ItemStack stack){
        if(stack.isEmpty() || !stack.isDamageableItem())return true;
        int max=stack.getMaxDamage();
        return max-stack.getDamageValue()>Math.min(10,Math.max(1,max/10));
    }
    static boolean prefersSilkTouch(BlockState state){
        var block=state.getBlock();
        return SILK_BLOCKS.contains(block) || block instanceof StainedGlassBlock || block instanceof StainedGlassPaneBlock
            || block instanceof AmethystClusterBlock || block instanceof CoralBlock || block instanceof BaseCoralPlantTypeBlock;
    }
    private static int enchantmentLevel(ItemStack stack,ResourceKey<Enchantment> key){
        for(var entry:stack.getEnchantments().entrySet())
            if(key.equals(entry.getKey().unwrapKey().orElse(null)))return entry.getIntValue();
        return 0;
    }
    static boolean hasSilkTouch(ItemStack stack){return enchantmentLevel(stack,Enchantments.SILK_TOUCH)>0;}
    static int efficiencyLevel(ItemStack stack){return enchantmentLevel(stack,Enchantments.EFFICIENCY);}

    static float destroyProgress(BlockState state,ItemStack stack){
        float hardness=state.getBlock().defaultDestroyTime();
        if(hardness<0)return 0f;
        if(hardness==0)return 1f;
        float speed=stack.getDestroySpeed(state);
        if(speed>1f){
            int level=efficiencyLevel(stack);
            if(level>0)speed+=level*level+1;
        }
        int divisor=!state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state)?30:100;
        return speed/hardness/divisor;
    }

    static int bestSlot(LocalPlayer player,BlockState state){
        var inv=player.getInventory();int selected=inv.getSelectedSlot(),best=-1;
        boolean preferSilk=prefersSilkTouch(state),bestSilk=false,bestCorrect=false,bestNonDamageable=false;
        float bestProgress=0f;
        for(int slot=0;slot<36;slot++){
            var stack=inv.getItem(slot);
            if(!isSafeTool(stack))continue;
            boolean silk=preferSilk && hasSilkTouch(stack),correct=state.requiresCorrectToolForDrops() && stack.isCorrectToolForDrops(state);
            boolean nonDamageable=!stack.isDamageableItem();float progress=destroyProgress(state,stack);
            int order=Boolean.compare(silk,bestSilk);
            if(order==0 && Math.abs(progress-bestProgress)>1e-6f)order=Float.compare(progress,bestProgress);
            if(order==0)order=Boolean.compare(correct,bestCorrect);
            if(order==0)order=Boolean.compare(nonDamageable,bestNonDamageable);
            if(best<0 || order>0 || order==0 && slot==selected){
                best=slot;bestSilk=silk;bestProgress=progress;bestCorrect=correct;bestNonDamageable=nonDamageable;
            }
        }
        return best;
    }
}
