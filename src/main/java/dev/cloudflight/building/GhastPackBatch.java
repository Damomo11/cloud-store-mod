package dev.cloudflight.building;

import java.util.*;

/** Tentative transfers within one open box. Only the closed source item can commit this ledger. */
public final class GhastPackBatch<T> {
    private final Map<T,Long> baseline;
    private final Map<T,Long> changes=new LinkedHashMap<>();
    private final Map<T,Integer> stacks=new LinkedHashMap<>();
    public GhastPackBatch(Map<T,Long> loose){
        baseline=Map.copyOf(loose);
        if(baseline.values().stream().anyMatch(n->n<0))throw new IllegalArgumentException("背包数量无效");
    }
    /** Positive changes enter the box; negative changes leave it. Never records a successful receipt. */
    public void submitted(T item,int change){
        if(change==0 || Math.subtractExact(expected(item),change)<0)throw new IllegalStateException("盒内搬运数量无效");
        changes.merge(item,(long)change,Math::addExact);stacks.merge(item,1,Integer::sum);
    }
    public long baseline(T item){return baseline.getOrDefault(item,0L);}
    public long expected(T item){return Math.subtractExact(baseline(item),changes.getOrDefault(item,0L));}
    public Map<T,Long> changes(){return Collections.unmodifiableMap(changes);}
    public int stacks(T item){return stacks.getOrDefault(item,0);}
    public int stacks(){return stacks.values().stream().mapToInt(Integer::intValue).sum();}
    public boolean matches(Map<T,Long> loose,boolean cursorEmpty){
        if(!cursorEmpty)return false;
        var items=new HashSet<T>(baseline.keySet());items.addAll(changes.keySet());items.addAll(loose.keySet());
        for(var item:items)if(loose.getOrDefault(item,0L)<0 || loose.getOrDefault(item,0L)!=expected(item))return false;
        return true;
    }
}
