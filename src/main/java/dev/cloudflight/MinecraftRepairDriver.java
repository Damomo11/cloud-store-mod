package dev.cloudflight;

import dev.cloudflight.compat.MinecraftCompat;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;

/** Native operations use ordinary slot swaps; nothing is dropped, used, or unequipped. */
final class MinecraftRepairDriver implements RepairController.Driver {
    private final FlightClient app;
    private record StackKey(ItemStack value) {
        @Override public boolean equals(Object other) {return other instanceof StackKey key && ItemStack.matches(value, key.value);}
        @Override public int hashCode() {return ItemStack.hashItemAndComponents(value) * 31 + value.getCount();}
    }
    MinecraftRepairDriver(FlightClient app) {this.app = app;}
    private RepairController.Item item(ItemStack stack, EquipmentSlot slot) {
        ItemStack normalized = stack.copy();if (normalized.isDamageableItem()) normalized.setDamageValue(0);
        boolean mending = stack.getEnchantments().entrySet().stream().anyMatch(entry -> entry.getIntValue() > 0 && entry.getKey().value().matchingSlot(slot)
            && !entry.getKey().value().getEffects(EnchantmentEffectComponents.REPAIR_WITH_XP).isEmpty());
        return new RepairController.Item(new StackKey(normalized), stack.getHoverName().getString(), stack.getDamageValue(), mending && stack.isDamageableItem());
    }
    @Override public RepairController.Frame frame() {
        Minecraft mc = Minecraft.getInstance();var player = mc.player;
        if (player == null || mc.level == null || mc.getConnection() == null)
            return new RepairController.Frame(player, mc.level, mc.getConnection(), "", false, false, false, false, -1, new FlightData.Point(0, 0, 0), 0, List.of(), List.of());
        List<RepairController.Item> inventory = new ArrayList<>(), worn = new ArrayList<>();
        for (int slot = 0; slot < 36; slot++) inventory.add(item(player.getInventory().getItem(slot), EquipmentSlot.MAINHAND));
        for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND)) worn.add(item(player.getItemBySlot(slot), slot));
        Screen screen = MinecraftCompat.screen(mc);
        boolean ownScreen = screen == null || screen instanceof dev.cloudflight.ui.shell.HubShellScreen;
        boolean safe = ownScreen && player.containerMenu == player.inventoryMenu && player.containerMenu.getCarried().isEmpty();
        return new RepairController.Frame(player, mc.level, mc.getConnection(), player.getName().getString(), mc.getCurrentServer() != null && !app.flying() && player.isAlive(),
            safe, player.onGround() && !player.isFallFlying(), player.isUsingItem(), player.getInventory().getSelectedSlot(), app.position(), player.getHealth(), inventory, worn);
    }
    @Override public void select(int hotbar) {
        var mc = Minecraft.getInstance();if (mc.player.getInventory().getSelectedSlot() == hotbar) return;
        mc.player.getInventory().setSelectedSlot(hotbar);mc.getConnection().send(new ServerboundSetCarriedItemPacket(hotbar));
    }
    @Override public void swap(int inventorySlot, int hotbar) {
        var mc = Minecraft.getInstance();var menu = mc.player.containerMenu;
        if (menu != mc.player.inventoryMenu || !menu.getCarried().isEmpty()) throw new IllegalStateException("背包交换需要空光标和玩家背包");
        for (int i = 0; i < menu.slots.size(); i++) if (menu.getSlot(i).container == mc.player.getInventory() && menu.getSlot(i).getContainerSlot() == inventorySlot) {
            mc.gameMode.handleContainerInput(menu.containerId, i, hotbar, ContainerInput.SWAP, mc.player);return;
        }
        throw new IllegalStateException("找不到待修物品的背包栏位");
    }
    @Override public void request() {Minecraft.getInstance().getConnection().sendChat("!修装备");}
    @Override public void notice(String message) {app.notifyUser(message);}
}
