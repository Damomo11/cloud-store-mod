package dev.cloudflight;

import dev.cloudflight.building.GhastWorkBatch;
import java.util.*;

public final class GhastWorkBatchTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static int size(String item){return item.equals("bed")?1:64;}
    public static void main(String[] args){
        var demand=new LinkedHashMap<String,Long>();demand.put("stone",300L);demand.put("glass",130L);demand.put("torch",1L);demand.put("bed",3L);
        var stock=Map.of("stone",2000L,"glass",130L,"torch",1L,"bed",3L);
        var mixed=GhastWorkBatch.plan(demand,stock,6,GhastWorkBatchTest::size);
        check(mixed.size()==4&&mixed.get("stone")==128&&mixed.get("glass")==128&&mixed.get("torch")==1&&mixed.get("bed")==1,"one material consumed space reserved for other upcoming materials");
        for(int slots=0;slots<=24;slots++){
            var plan=GhastWorkBatch.plan(demand,stock,slots,GhastWorkBatchTest::size);
            int used=0;
            for(var e:plan.entrySet()){
                used+=(e.getValue()+size(e.getKey())-1)/size(e.getKey());
                check(e.getValue()<=stock.get(e.getKey())&&e.getValue()<=4*size(e.getKey()),"planned unavailable material or an unbounded working load");
            }
            check(used<=slots,"working load exceeds physical slot budget");
        }
        var floor=GhastWorkBatch.plan(Map.of("stone",256L),stock,12,GhastWorkBatchTest::size);
        check(floor.get("stone")==256,"flat floor still loads only one stack per printing interruption");
        var first=new LinkedHashMap<String,Long>();first.put("glass",1L);first.put("stone",100L);
        check(GhastWorkBatch.plan(first,stock,1,GhastWorkBatchTest::size).keySet().equals(Set.of("glass")),"immediate missing material lost priority");
        check(GhastWorkBatch.plan(Map.of("absent",10L),stock,20,GhastWorkBatchTest::size).isEmpty(),"planner invented boxed stock");
        check(GhastWorkBatch.plan(Map.of("bed",3L),stock,3,GhastWorkBatchTest::size).get("bed")==3,"non-stackable building materials did not reserve separate slots");
        check(GhastWorkBatch.plan(Map.of("stone",Long.MAX_VALUE),stock,24,GhastWorkBatchTest::size).get("stone")==256,"huge route request overflowed or filled the whole backpack");
        try{GhastWorkBatch.plan(demand,stock,-1,GhastWorkBatchTest::size);throw new AssertionError("negative capacity accepted");}catch(IllegalArgumentException expected){}
        try{GhastWorkBatch.plan(demand,stock,4,item->0);throw new AssertionError("invalid stack size accepted");}catch(IllegalArgumentException expected){}
        System.out.println("Passed route material priority, mixed palettes, 256-block floor batch, non-stackables, shortages and slot bounds");
    }
}
