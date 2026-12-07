package dev.cloudflight.building;

import java.util.*;
import java.util.function.ToIntFunction;

/** Whole-layer lookahead based on missing materials, after carried loose and boxed stock. */
public final class GhastMaterialWindow {
    public record Window<T>(Map<T,Long> demand,int layers,long missingUnits,long looseSlots) {}
    private GhastMaterialWindow() {}
    public static int receiptSlots(int empty) {
        return empty<=0 ? 0 : Math.max(1,empty-3);
    }
    /** Direct deliveries need room for the material palette plus three working slots. */
    public static int startSlots(int materialKinds){
        if(materialKinds<0)throw new IllegalArgumentException("工程材料种类无效");
        return materialKinds==0?27:(int)Math.min(27,3L+materialKinds);
    }
    /** Box slots are storage only. Every physical receipt still uses the real free inventory slots. */
    public static int emptyBoxesNeeded(long missingStackSlots,int pickupSlots,int boxStorageSlots){
        long excess=Math.max(0,missingStackSlots-Math.max(0,pickupSlots)-Math.max(0,boxStorageSlots));
        return (int)Math.min(Math.max(0,pickupSlots-6),Math.min(4,Math.ceilDiv(excess,26L)));
    }
    public static <T> Window<T> plan(Iterable<Map<T,Long>> layers,Map<T,Long> carried,int availableSlots,ToIntFunction<T> stackSize) {
        if(availableSlots<1)throw new IllegalArgumentException("需要至少一个收货余位");
        Map<T,Long> selected=new LinkedHashMap<>();int count=0;long selectedMissing=0,selectedSlots=0;
        for(var row:layers) {
            var candidate=new LinkedHashMap<>(selected);row.forEach((item,n)->candidate.merge(item,n,Long::sum));
            long missing=0,slots=0;
            for(var e:candidate.entrySet()) {
                long gap=Math.max(0,e.getValue()-carried.getOrDefault(e.getKey(),0L));
                int limit=stackSize.applyAsInt(e.getKey());if(limit<1)throw new IllegalArgumentException("无效的物品堆叠上限");
                missing+=gap;slots+=Math.ceilDiv(gap,(long)limit);
            }
            if(!selected.isEmpty() && slots>availableSlots)break;
            selected=candidate;count++;selectedMissing=missing;selectedSlots=slots;
            // A large first layer is retained for the existing bounded partial-batch allocator.
            if(slots>availableSlots)break;
        }
        return new Window<>(Collections.unmodifiableMap(selected),count,selectedMissing,selectedSlots);
    }
}
