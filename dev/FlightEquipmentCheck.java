package dev.cloudflight;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class FlightEquipmentCheck {
    public static void main(String[] args){
        var armor=new ItemStack(Items.NETHERITE_CHESTPLATE);
        if(FlightController.isGlider(armor))throw new AssertionError("Ordinary armor cannot glide");
        armor.set(DataComponents.GLIDER,Unit.INSTANCE);
        if(!FlightController.isGlider(armor)||armor.getMaxDamage()!=592)throw new AssertionError("Fused armor uses its glide component and its own durability");
        var wings=new ItemStack(Items.ELYTRA);
        if(!FlightController.isGlider(wings))throw new AssertionError("Ordinary elytra remain supported");
        armor.setDamageValue(armor.getMaxDamage()-1);
        if(FlightController.isGlider(armor))throw new AssertionError("Unusable glider must be rejected");
        if(FlightController.isGlider(ItemStack.EMPTY))throw new AssertionError("Empty chest slot must be rejected");
        System.out.println("Passed 5 native item/component glider and fused-armor checks");
    }
}
