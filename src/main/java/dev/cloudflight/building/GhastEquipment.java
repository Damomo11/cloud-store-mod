package dev.cloudflight.building;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

public record GhastEquipment(UUID mount, boolean driver, boolean onBack, boolean harness, boolean chest, String pose) {
    public static GhastEquipment read(LocalPlayer player) {
        if (player == null) return new GhastEquipment(null, false, false, false, false, "等待进入世界");
        HappyGhast ghast = player.getVehicle() instanceof HappyGhast g ? g : null;
        boolean driver = ghast != null && ghast.getControllingPassenger() == player;
        if (ghast == null && !player.isPassenger()) {
            ghast = player.level().getEntitiesOfClass(HappyGhast.class, player.getBoundingBox().inflate(2),
                g -> onTop(player, g.getBoundingBox())).stream().min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
        }
        boolean onBack = ghast != null && !player.isPassenger() && onTop(player, ghast.getBoundingBox());
        ItemStack armor = player.getItemBySlot(EquipmentSlot.CHEST);
        boolean harness = ghast != null && harness(ghast);
        boolean chest = (armor.is(ItemTags.CHEST_ARMOR) || armor.is(Items.ELYTRA)) && level(armor,"nova_structures:outreach") >= 4;
        String pose = driver ? "驾驶位" : onBack ? "站在乐魂背顶" : player.isPassenger() ? "其他乘客位" : "未坐上乐魂驾驶位";
        return new GhastEquipment(ghast == null ? null : ghast.getUUID(), driver, onBack, harness, chest, pose);
    }

    static boolean harness(HappyGhast ghast){
        var gear=ghast.getItemBySlot(EquipmentSlot.BODY);
        return gear.is(ItemTags.HARNESSES) && level(gear,"tsl:serenity")>=1 && level(gear,"tsl:juvenile_form")>=3;
    }

    private static boolean onTop(LocalPlayer player, AABB box) {
        double margin = Math.min(.15, Math.min(box.getXsize(), box.getZsize()) / 4);
        return Math.abs(player.getY() - box.maxY) <= .08
            && player.getX() >= box.minX + margin && player.getX() <= box.maxX - margin
            && player.getZ() >= box.minZ + margin && player.getZ() <= box.maxZ - margin;
    }

    private static int level(ItemStack stack, String id) {
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().unwrapKey().map(key -> key.identifier().toString().equals(id)).orElse(false))
                return entry.getIntValue();
        }
        return 0;
    }
}
