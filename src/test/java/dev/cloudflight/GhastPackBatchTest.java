package dev.cloudflight;

import dev.cloudflight.building.GhastPackBatch;
import java.util.*;

public final class GhastPackBatchTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        var batch=new GhastPackBatch<String>(Map.of("stone",20*64L,"glass",128L,"torch",3L));
        var predicted=new HashMap<String,Long>(Map.of("stone",20*64L,"glass",128L,"torch",3L));
        // TSL normally sends no per-click packet when client prediction is correct.
        // Stage many stacks in one window; closed source contents are checked separately.
        for(int i=0;i<19;i++){
            batch.submitted("stone",64);predicted.merge("stone",-64L,Long::sum);
            check(batch.matches(predicted,true),"balanced silent stack cannot be staged in the same window");
            check(!batch.matches(predicted,false),"cursor residue permitted another transfer");
        }
        batch.submitted("glass",64);predicted.put("glass",64L);
        check(batch.stacks()==20&&batch.stacks("stone")==19&&batch.changes().get("stone")==19*64L,"mixed whole-box batch lost its original baseline");
        check(batch.matches(predicted,true),"mixed materials cannot share one window");
        var wrong=new HashMap<>(predicted);wrong.put("stone",1280L);
        check(!batch.matches(wrong,true),"server rollback accepted as the entire submitted batch");
        wrong=new HashMap<>(predicted);wrong.put("glass",96L);
        check(!batch.matches(wrong,true),"partial balanced transfer accepted instead of the submitted amount");
        wrong=new HashMap<>(predicted);wrong.put("torch",4L);
        check(!batch.matches(wrong,true),"unexplained change to another item was ignored");
        wrong=new HashMap<>(predicted);wrong.put("foreign",1L);
        check(!batch.matches(wrong,true),"unexpected item gain was hidden");
        try{batch.submitted("stone",65);throw new AssertionError("moved more than the expected loose stock");}catch(IllegalStateException expected){}
        try{batch.submitted("stone",0);throw new AssertionError("empty transfer accepted");}catch(IllegalStateException expected){}
        var take=new GhastPackBatch<String>(Map.of("stone",60L,"torch",1L));
        take.submitted("stone",-4);take.submitted("glass",-64);take.submitted("glass",-64);
        check(take.matches(Map.of("stone",64L,"glass",128L,"torch",1L),true),"mixed withdrawal and partial merge did not conserve items");
        check(!take.matches(Map.of("stone",64L,"glass",64L,"torch",1L),true),"missing second withdrawal accepted");
        check(!take.matches(Map.of("stone",64L,"glass",128L,"torch",1L),false),"withdrawal finished with a held cursor");
        System.out.println("Passed silent mixed batches, whole-session quantities, rollback, partial updates, foreign changes and cursor conservation");
    }
}
