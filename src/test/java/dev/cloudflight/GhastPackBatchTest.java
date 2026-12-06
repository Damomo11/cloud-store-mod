package dev.cloudflight;

import dev.cloudflight.building.GhastPackBatch;
import static dev.cloudflight.building.GhastPackBatch.Progress.*;

public final class GhastPackBatchTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        var batch=new GhastPackBatch(20*64,64);long loose=20*64,ack=10;
        for(int i=0;i<19;i++){
            check(batch.transferable(loose,64),"next confirmed stack unavailable");batch.submitted(loose,64,ack);
            check(!batch.transferable(loose-64,64),"predicted update released another transfer");
            long added=(i+1)*64L;
            check(batch.observe(loose-64,added,ack,true,3)==WAIT,"old server acknowledgement released transfer");
            check(batch.observe(loose-64,added,ack+1,false,12)==WAIT,"cursor item ignored");
            check(batch.observe(loose-32,added,ack+1,true,12)==WAIT,"partial inventory update treated as full transfer");
            check(batch.observe(loose-64,added-1,ack+1,true,12)==WAIT,"unrelated packet concealed missing box contents");
            loose-=64;ack++;check(batch.observe(loose,added,ack,true,3)==NEXT_STACK,"matching real update did not release next stack");
        }
        check(loose==64&&batch.stacks()==19&&!batch.transferable(loose,64),"working stack was packed or counts lost");
        check(batch.baseline()-batch.confirmed()==19*64,"whole-box conservation baseline was reset per stack");
        try{batch.submitted(loose,64,ack);throw new AssertionError("packed working reserve");}catch(IllegalStateException expected){}
        var mismatch=new GhastPackBatch(128,0);mismatch.submitted(128,64,1);check(mismatch.observe(0,64,2,true,20)==WAIT,"unexplained inventory loss accepted");

        // The recorded TSL session kept the opening state ID after both successful pickup clicks.
        var silent=new GhastPackBatch(292,64);
        silent.submitted(292,64,3);
        check(silent.observe(228,64,3,true,10)==CLOSE_TO_VERIFY,"silently accepted stack timed out in the open box");
        check(!silent.transferable(228,64),"another click was allowed before the source box was read back");
        check(!silent.matchesTransfer(228,0,true),"stale source contents after closing counted as a transfer");
        check(!silent.matchesTransfer(292,0,true),"rollback of both clicks counted as success");
        check(!silent.matchesTransfer(260,32,true),"a smaller balanced transfer counted as the requested full stack");
        check(!silent.matchesTransfer(228,64,false),"a held cursor counted as finished");
        check(silent.matchesTransfer(228,64,true) && silent.stacks()==1,"the actual closed box and loose stock failed reconciliation");

        var mixed=new GhastPackBatch(228,64);
        mixed.submitted(228,64,1);
        check(mixed.observe(164,64,2,true,4)==NEXT_STACK,"first server-confirmed stack was lost");
        mixed.submitted(164,64,2);
        check(mixed.observe(100,128,2,true,10)==CLOSE_TO_VERIFY && mixed.matchesTransfer(100,128,true) && mixed.stacks()==2,
            "closing a silent last stack lost an earlier confirmed stack");
        System.out.println("Passed server-confirmed batches, silent clicks, delayed source contents, rollback and working stock checks");
    }
}
