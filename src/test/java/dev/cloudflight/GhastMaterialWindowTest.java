package dev.cloudflight;

import dev.cloudflight.building.GhastMaterialWindow;
import java.util.*;

public final class GhastMaterialWindowTest {
    public static void main(String[] args) {
        var layers=List.of(Map.of("stone",64L,"ladder",1L),Map.of("stone",64L,"ladder",1L),Map.of("stone",64L,"ladder",1L));
        var held=GhastMaterialWindow.plan(layers,Map.of("stone",192L),2,item->64);
        if(held.layers()!=3 || held.missingUnits()!=3 || held.looseSlots()!=1 || held.demand().get("ladder")!=3)
            throw new AssertionError("carried box contents must let one refill cover several layers");
        var full=GhastMaterialWindow.plan(layers,Map.of(),2,item->64);
        if(full.layers()!=1 || full.looseSlots()!=2)throw new AssertionError("future layers must not crowd out the current layer");
        var partial=GhastMaterialWindow.plan(List.of(Map.of("stone",1000L),Map.of("torch",1L)),Map.of(),2,item->64);
        if(partial.layers()!=1 || partial.demand().get("stone")!=1000 || partial.demand().containsKey("torch"))
            throw new AssertionError("large current layer must remain eligible for partial delivery");
        var stack=GhastMaterialWindow.plan(List.of(Map.of("stone",32L),Map.of("stone",32L),Map.of("stone",1L)),Map.of(),1,item->64);
        if(stack.layers()!=2 || stack.demand().get("stone")!=64)throw new AssertionError("fill a planned stack before requesting another slot");
        var sixteen=GhastMaterialWindow.plan(List.of(Map.of("sign",8L),Map.of("sign",8L),Map.of("sign",1L)),Map.of(),1,item->16);
        if(sixteen.layers()!=2 || sixteen.demand().get("sign")!=16)throw new AssertionError("respect actual stack size");
        var empty=GhastMaterialWindow.plan(List.<Map<String,Long>>of(),Map.of(),1,item->64);
        if(empty.layers()!=0 || !empty.demand().isEmpty())throw new AssertionError("empty projection");
        try{GhastMaterialWindow.plan(layers,Map.of(),0,item->64);throw new AssertionError("invalid capacity accepted");}
        catch(IllegalArgumentException expected){}
        int boxes=GhastMaterialWindow.emptyBoxesNeeded(120,24,0);
        if(boxes!=4||GhastMaterialWindow.emptyBoxesNeeded(24,24,0)!=0||GhastMaterialWindow.emptyBoxesNeeded(120,24,108)!=0||GhastMaterialWindow.emptyBoxesNeeded(120,4,0)!=0)
            throw new AssertionError("empty boxes must be bounded by useful storage and pickup headroom");
        var many=Collections.nCopies(12,Map.of("stone",640L));
        var before=GhastMaterialWindow.plan(many,Map.of(),24,i->64);
        var boxed=GhastMaterialWindow.plan(many,Map.of(),24-boxes+27*boxes,i->64);
        if(before.layers()!=2||boxed.layers()!=12)throw new AssertionError("box-aware lookahead did not reduce refill landings from six to one");
        // Incoming loose items must still be chunked at 20 physical slots, even with 108 box slots.
        if(boxed.looseSlots()!=120||24-boxes!=20)throw new AssertionError("storage and immediate pickup capacity confused");
        System.out.println("Passed boxed-stock lookahead, current-layer priority, partial batches, exact stack capacity and non64-stack checks");
    }
}
