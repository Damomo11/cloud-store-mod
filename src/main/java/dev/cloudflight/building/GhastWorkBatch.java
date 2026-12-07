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
            int need=Math.toIntExact(Math.min(have,Math.min(4L*size,Math.max(size,e.getValue()))));
            wanted.put(e.getKey(),need);
            if(result.size()<slots)result.put(e.getKey(),Math.min(size,need));
        }
        int used=result.size();boolean added=true;
        while(used<slots && added){
            added=false;
            for(var item:List.copyOf(result.keySet())){
                int count=result.get(item),need=wanted.get(item);if(count>=need)continue;
                result.put(item,Math.min(need,count+stackSize.applyAsInt(item)));used++;added=true;
                if(used==slots)break;
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
