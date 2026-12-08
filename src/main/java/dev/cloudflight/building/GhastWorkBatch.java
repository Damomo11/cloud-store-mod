package dev.cloudflight.building;

import java.util.*;
import java.util.function.ToIntFunction;

/** Ordered route demand, bounded by real working slots; give each upcoming material space first. */
public final class GhastWorkBatch {
    private GhastWorkBatch(){}
    public static <T> Map<T,Integer> plan(Map<T,Long> demand,Map<T,Long> available,int slots,ToIntFunction<T> stackSize){
        if(slots<0)throw new IllegalArgumentException("工作背包容量无效");
        var wanted=new LinkedHashMap<T,Integer>();var result=new LinkedHashMap<T,Integer>();
        for(var e:demand.entrySet()){
            int size=stackSize.applyAsInt(e.getKey());if(size<1 || e.getValue()<0)throw new IllegalArgumentException("路线用料数量无效");
            long have=available.getOrDefault(e.getKey(),0L);if(have<0)throw new IllegalArgumentException("随身用料数量无效");
            if(e.getValue()==0 || have==0)continue;
            int need=(int)Math.min(Integer.MAX_VALUE,Math.min(have,e.getValue()));
            wanted.put(e.getKey(),need);
            if(result.size()<slots)result.put(e.getKey(),Math.min(size,need));
        }
        int used=result.size();boolean added=true;
        while(used<slots && added){
            added=false;
            for(var item:List.copyOf(result.keySet())){
                int count=result.get(item),need=wanted.get(item);if(count>=need)continue;
                result.put(item,(int)Math.min(need,(long)count+stackSize.applyAsInt(item)));used++;added=true;
                if(used==slots)break;
            }
        }
        return Collections.unmodifiableMap(result);
    }
    /** Fill existing partial stacks first, then share real receipt slots across the ordered materials. */
    public static <T> Map<T,Long> pickup(Map<T,Long> need,Map<T,Long> available,int freeSlots,ToIntFunction<T> room,ToIntFunction<T> stackSize){
        if(freeSlots<0)throw new IllegalArgumentException("收货空位无效");
        var result=new LinkedHashMap<T,Long>();
        for(var e:need.entrySet()){
            long count=Math.min(e.getValue(),available.getOrDefault(e.getKey(),0L));int merge=room.applyAsInt(e.getKey());
            if(count<0 || merge<0 || stackSize.applyAsInt(e.getKey())<1)throw new IllegalArgumentException("收货数量无效");
            long take=Math.min(count,merge);if(take>0)result.put(e.getKey(),take);
        }
        boolean added=true;
        while(freeSlots>0 && added){
            added=false;
            for(var e:need.entrySet()){
                var item=e.getKey();long left=Math.min(e.getValue(),available.getOrDefault(item,0L))-result.getOrDefault(item,0L);
                if(left<=0)continue;result.merge(item,Math.min(left,stackSize.applyAsInt(item)),Long::sum);freeSlots--;added=true;
                if(freeSlots==0)break;
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
