package dev.cloudflight.building;
import java.util.*;
import net.minecraft.world.item.Item;
/** Physical inventory snapshots supplied by the isolated receipt simulator. */
public final class GhastInventory {
    public static Map<Item,Long> have=Map.of();
    public static Map<Item,Long> counts(boolean boxes){return have;}
    public static int workingSlots(Set<Item> items){return 27;}
    public static int mergeRoom(Item item){return 0;}
    public static int empty=27;
    public static int emptySlots(){return empty;}
    static boolean autoMergeEnabled(){return false;}
    void requireClosed(){}
    boolean mergeOneStack(){throw new AssertionError("automatic merge is disabled");}
    String mergeNotice(){return "";}
    public void cancel(){}
    boolean merging(){return false;}
    void tickMerge(){throw new AssertionError("no merge pending");}
    public boolean active(){return false;}
    public String step(){return "";}
}
