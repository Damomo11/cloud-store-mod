package dev.cloudflight.building;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Simulate consuming a fixed route and loading the longest consecutive prefix that fits each handoff. */
final class LayerSupplyRoute {
    static <T> List<Integer> stops(List<Map<T,Long>> uses,Map<T,Long> initial,int slots,
                                   ToIntFunction<T> stackSize,Predicate<T> reusable){
        var have=new HashMap<>(initial);var stops=new ArrayList<Integer>();
        for(int i=0;i<uses.size();i++){
            var use=uses.get(i);
            if(use.entrySet().stream().anyMatch(e->have.getOrDefault(e.getKey(),0L)<e.getValue())){
                stops.add(i);
                long occupied=have.entrySet().stream().mapToLong(e->Math.ceilDiv(e.getValue(),stackSize.applyAsInt(e.getKey()))).sum();
                long free=Math.max(0,slots-occupied);
                var wanted=new HashMap<T,Long>();
                for(int j=i;j<uses.size();j++){
                    var next=uses.get(j);long extra=0;
                    for(var e:next.entrySet()){
                        var item=e.getKey();long count=wanted.getOrDefault(item,0L),carried=have.getOrDefault(item,0L);
                        long after=reusable.test(item)?Math.max(count,e.getValue()):count+e.getValue();
                        int size=stackSize.applyAsInt(item);
                        extra+=Math.ceilDiv(Math.max(carried,after),size)-Math.ceilDiv(Math.max(carried,count),size);
                    }
                    if(extra>free){
                        // This inventory cannot receive even the first action. The controller will
                        // recheck real merge room at the anchor; further stops cannot yet be forecast.
                        if(j==i)return List.copyOf(stops);
                        break;
                    }
                    free-=extra;
                    next.forEach((item,n)->wanted.merge(item,n,reusable.test(item)?Math::max:Long::sum));
                }
                wanted.forEach((item,n)->have.merge(item,n,Math::max));
            }
            use.forEach((item,n)->{if(!reusable.test(item))have.merge(item,-n,Long::sum);});
        }
        return List.copyOf(stops);
    }
}
