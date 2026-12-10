package dev.cloudflight.building;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Material for a consecutive sequence of complete placement actions, in order of leaving reach. */
final class LayerSupplyRoute {
    record Prefix<T>(int end, Map<T,Long> demand) {}

    static <T> Prefix<T> prefix(List<Map<T,Long>> uses,int start,Map<T,Long> carried,long freeSlots,
                                ToIntFunction<T> mergeRoom,ToIntFunction<T> stackSize,Predicate<T> reusable){
        var wanted=new LinkedHashMap<T,Long>();
        var capacity=new HashMap<T,Long>();
        int end=start;
        for(;end<uses.size();end++){
            var use=uses.get(end);
            long extra=0;
            for(var e:use.entrySet()){
                T item=e.getKey();
                long before=wanted.getOrDefault(item,0L);
                long after=reusable.test(item)?Math.max(before,e.getValue()):before+e.getValue();
                long existing=capacity.computeIfAbsent(item,k->carried.getOrDefault(k,0L)+mergeRoom.applyAsInt(k));
                int size=stackSize.applyAsInt(item);
                extra+=Math.ceilDiv(Math.max(0,after-existing),size)-Math.ceilDiv(Math.max(0,before-existing),size);
            }
            if(extra>freeSlots)break;
            freeSlots-=extra;
            use.forEach((item,n)->wanted.merge(item,n,reusable.test(item)?Math::max:Long::sum));
        }
        return new Prefix<>(end,Collections.unmodifiableMap(wanted));
    }

    static <T> List<Integer> stops(List<Map<T,Long>> uses,Map<T,Long> initial,int slots,
                                   ToIntFunction<T> stackSize,Predicate<T> reusable){
        var have=new HashMap<>(initial);var stops=new ArrayList<Integer>();
        for(int i=0;i<uses.size();i++){
            var use=uses.get(i);
            if(use.entrySet().stream().anyMatch(e->have.getOrDefault(e.getKey(),0L)<e.getValue())){
                stops.add(i);
                long occupied=have.entrySet().stream().mapToLong(e->Math.ceilDiv(e.getValue(),stackSize.applyAsInt(e.getKey()))).sum();
                var batch=prefix(uses,i,have,Math.max(0,slots-occupied),item->{
                    int size=stackSize.applyAsInt(item);
                    return (int)((size-have.getOrDefault(item,0L)%size)%size);
                },stackSize,reusable);
                if(batch.end()==i)break;
                batch.demand().forEach((item,n)->have.merge(item,n,Math::max));
            }
            use.forEach((item,n)->{if(!reusable.test(item))have.merge(item,-n,Long::sum);});
        }
        return List.copyOf(stops);
    }
}
