package dev.cloudflight.building;
import java.util.*;
import net.minecraft.world.item.Item;
public final class GhastInventory {
    public static final Map<Item,Long> loose=new HashMap<>();
    public static int reads;
    public static Map<Item,Long> counts(boolean boxes){if(boxes)throw new AssertionError("Cloud direct mode consulted portable boxes");reads++;return Map.copyOf(loose);}
}
