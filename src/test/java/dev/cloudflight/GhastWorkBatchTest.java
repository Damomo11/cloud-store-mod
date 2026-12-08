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
                check(e.getValue()<=stock.get(e.getKey())&&e.getValue()<=demand.get(e.getKey()),"planned more than available stock or route demand");
            }
            check(used<=slots,"working load exceeds physical slot budget");
        }
        check(GhastWorkBatch.plan(Map.of("glass",5L),stock,4,GhastWorkBatchTest::size).get("glass")==5,
            "route demand of five blocks forced a refill back to a whole stack");
        var floor=GhastWorkBatch.plan(Map.of("stone",256L),stock,12,GhastWorkBatchTest::size);
        check(floor.get("stone")==256,"flat floor still loads only one stack per printing interruption");
        var concrete=GhastWorkBatch.plan(Map.of("white_concrete",6000L),Map.of("white_concrete",6000L),24,GhastWorkBatchTest::size);
        check(concrete.get("white_concrete")==1536,"single-material floor did not fill the usable backpack beyond the former four-stack cap");
        for(int slots=1;slots<=33;slots++){
            var bulk=GhastWorkBatch.plan(Map.of("white_concrete",6000L),Map.of("white_concrete",6000L),slots,GhastWorkBatchTest::size);
            check(bulk.get("white_concrete")==slots*64,"single-material batch does not grow with actual capacity");
        }
        check(GhastWorkBatch.plan(Map.of("white_concrete",800L),Map.of("white_concrete",6000L),24,GhastWorkBatchTest::size).get("white_concrete")==800,"bulk refill exceeded the remaining floor demand");
        check(GhastWorkBatch.plan(Map.of("white_concrete",6000L),Map.of("white_concrete",127L),24,GhastWorkBatchTest::size).get("white_concrete")==127,"bulk refill exceeded stock");
        var layer222=new LinkedHashMap<String,Long>();
        layer222.put("sandstone_wall",26L);layer222.put("sandstone",26L);layer222.put("black_concrete",62L);
        layer222.put("blackstone",538L);layer222.put("dark_oak_trapdoor",20L);layer222.put("dark_oak_fence",10L);layer222.put("dark_oak_button",18L);
        var captured=GhastWorkBatch.plan(layer222,layer222,27,GhastWorkBatchTest::size);
        check(captured.size()==7&&captured.get("dark_oak_button")==18&&captured.values().stream().mapToInt(i->i).sum()==700,
            "captured Y222 palette did not carry the late-supported attachments in the first batch");
        var bigLayer=new LinkedHashMap<String,Long>();bigLayer.put("stone",6000L);bigLayer.put("button",18L);bigLayer.put("lantern",4L);bigLayer.put("bed",2L);
        var reserved=GhastWorkBatch.plan(bigLayer,bigLayer,27,GhastWorkBatchTest::size);
        check(reserved.get("button")==18&&reserved.get("lantern")==4&&reserved.get("bed")==2&&reserved.get("stone")==23*64,
            "bulk body material consumed slots reserved for later support-dependent work");
        var many=new LinkedHashMap<String,Long>();for(int i=0;i<40;i++)many.put("material"+i,2L);
        var limited=GhastWorkBatch.plan(many,many,27,GhastWorkBatchTest::size);
        check(limited.size()==27&&limited.containsKey("material0")&&limited.containsKey("material26")&&!limited.containsKey("material27"),
            "a palette larger than the backpack exceeded capacity or reordered immediate route priorities");
        var first=new LinkedHashMap<String,Long>();first.put("glass",1L);first.put("stone",100L);
        check(GhastWorkBatch.plan(first,stock,1,GhastWorkBatchTest::size).keySet().equals(Set.of("glass")),"immediate missing material lost priority");
        check(GhastWorkBatch.plan(Map.of("absent",10L),stock,20,GhastWorkBatchTest::size).isEmpty(),"planner invented boxed stock");
        check(GhastWorkBatch.plan(Map.of("bed",3L),stock,3,GhastWorkBatchTest::size).get("bed")==3,"non-stackable building materials did not reserve separate slots");
        check(GhastWorkBatch.plan(Map.of("stone",Long.MAX_VALUE),stock,24,GhastWorkBatchTest::size).get("stone")==1536,"huge route request overflowed or exceeded the usable slot budget");
        try{GhastWorkBatch.plan(demand,stock,-1,GhastWorkBatchTest::size);throw new AssertionError("negative capacity accepted");}catch(IllegalArgumentException expected){}
        try{GhastWorkBatch.plan(demand,stock,4,item->0);throw new AssertionError("invalid stack size accepted");}catch(IllegalArgumentException expected){}
        var need=new LinkedHashMap<String,Long>();need.put("stone",180L);need.put("glass",90L);need.put("bed",3L);
        var room=Map.of("stone",10,"glass",4);
        var pickup=GhastWorkBatch.pickup(need,stock,3,i->room.getOrDefault(i,0),GhastWorkBatchTest::size);
        check(pickup.equals(Map.of("stone",74L,"glass",68L,"bed",1L)),"one bulk material took the slot needed by the upcoming palette");
        check(GhastWorkBatch.pickup(Map.of("stone",5L),stock,0,i->10,GhastWorkBatchTest::size).get("stone")==5,"small net refill topped up to a full stack or needed an empty slot");
        check(GhastWorkBatch.pickup(Map.of("stone",50L),Map.of("stone",7L),3,i->10,GhastWorkBatchTest::size).get("stone")==7,"pickup exceeded quoted physical stock");
        for(int slots=0;slots<=24;slots++){
            var batch=GhastWorkBatch.pickup(need,stock,slots,i->room.getOrDefault(i,0),GhastWorkBatchTest::size);long used=0;
            for(var e:batch.entrySet()){
                used+=Math.ceilDiv(Math.max(0,e.getValue()-room.getOrDefault(e.getKey(),0)),(long)size(e.getKey()));
                check(e.getValue()<=need.get(e.getKey())&&e.getValue()<=stock.get(e.getKey()),"pickup exceeded net demand or stock");
            }
            check(used<=slots,"pickup exceeded actual receipt slots after filling existing stacks");
        }
        check(GhastWorkBatch.pickup(need,Map.of(),8,i->0,GhastWorkBatchTest::size).isEmpty(),"pickup invented unavailable material");
        try{GhastWorkBatch.pickup(need,stock,-1,i->0,GhastWorkBatchTest::size);throw new AssertionError("negative receipt slots accepted");}catch(IllegalArgumentException expected){}
        System.out.println("Passed route quantities, mixed palettes, bulk pickup, merge space, non-stackables, shortages and physical slot bounds");
    }
}
