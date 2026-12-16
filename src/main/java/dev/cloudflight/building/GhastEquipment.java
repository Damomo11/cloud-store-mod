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
        return onTop(player.getBoundingBox(),player.onGround(),box);
    }

    static boolean onTop(AABB player, boolean onGround, AABB box) {
        // A delivery bot can shift a grounded player toward the rim. Require real
        // support under at least half of each foot axis, allowing 2 cm of sync jitter.
        double overlapX=Math.min(player.maxX,box.maxX)-Math.max(player.minX,box.minX);
        double overlapZ=Math.min(player.maxZ,box.maxZ)-Math.max(player.minZ,box.minZ);
        return onGround && Math.abs(player.minY-box.maxY)<=.08
            && overlapX>=player.getXsize()*.5-.02
            && overlapZ>=player.getZsize()*.5-.02;
    }

    private static int level(ItemStack stack, String id) {
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().unwrapKey().map(key -> key.identifier().toString().equals(id)).orElse(false))
                return entry.getIntValue();
        }
        return 0;
    }
}
