package dev.cloudflight.building;
import java.util.*;import net.minecraft.world.item.*;
public final class GhastInventory {public static Map<Item,Long> have=Map.of();public static Map<Item,Long> counts(boolean boxes){return new LinkedHashMap<>(have);}public static int emptySlots(){return 36;}public static boolean box(ItemStack stack){return stack.getItem() instanceof BlockItem b&&b.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock;}public static List<Map<String,Object>> snapshot(){return List.of();}}
