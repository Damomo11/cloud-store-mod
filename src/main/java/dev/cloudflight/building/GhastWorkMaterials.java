package dev.cloudflight.building;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.BlockState;

/** The printer chooses the action; the coordinator remembers its inputs only for that world state. */
public final class GhastWorkMaterials {
    private GhastWorkMaterials() {}
    public record Requirement(BlockState actual,List<Item> items) {
        public Requirement {items=List.copyOf(items);}
        public boolean current(BlockState state){return actual==state;}
        public boolean ready(Map<Item,Long> loose,Predicate<Item> toolHeld){
            return items.isEmpty() || items.stream().anyMatch(item->loose.getOrDefault(item,0L)>0
                || item.getDefaultInstance().isDamageableItem() && toolHeld.test(item));
        }
        public Item preferred(Item held){return items.contains(held)?held:items.isEmpty()?Items.AIR:items.getFirst();}
    }
    public static Requirement observe(BlockState actual,Item[] items){
        return new Requirement(actual,items==null?List.of():Arrays.stream(items).filter(Objects::nonNull).filter(i->i!=Items.AIR).distinct().toList());
    }
    /** Already installed components remain usable, such as a flower pot or half of a double slab. */
    public static Map<Item,Long> remaining(List<ItemStack> wanted,List<ItemStack> actual){
        var result=new LinkedHashMap<Item,Long>();
        for(var stack:wanted)if(!stack.isEmpty())result.merge(stack.getItem(),(long)stack.getCount(),Long::sum);
        for(var stack:actual)if(!stack.isEmpty())result.computeIfPresent(stack.getItem(),(item,n)->Math.max(0,n-stack.getCount()));
        result.values().removeIf(n->n==0);return result;
    }
}
