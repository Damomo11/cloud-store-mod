package dev.cloudflight;

import dev.cloudflight.building.GhastPackBatch;

public final class GhastPackBatchTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        var batch=new GhastPackBatch(20*64,64);long loose=20*64,ack=10;
        for(int i=0;i<19;i++){
            check(batch.transferable(loose,64),"next confirmed stack unavailable");batch.submitted(loose,64,ack);
            check(!batch.transferable(loose-64,64),"predicted update released another transfer");
            check(!batch.acknowledge(loose-64,ack,true),"old server acknowledgement released transfer");
            check(!batch.acknowledge(loose-64,ack+1,false),"cursor item ignored");
            check(!batch.acknowledge(loose-32,ack+1,true),"partial inventory update treated as full transfer");
            loose-=64;ack++;check(batch.acknowledge(loose,ack,true),"matching real update did not release next stack");
        }
        check(loose==64&&batch.stacks()==19&&!batch.transferable(loose,64),"working stack was packed or counts lost");
        check(batch.baseline()-batch.confirmed()==19*64,"whole-box conservation baseline was reset per stack");
        try{batch.submitted(loose,64,ack);throw new AssertionError("packed working reserve");}catch(IllegalStateException expected){}
        var mismatch=new GhastPackBatch(128,0);mismatch.submitted(128,64,1);check(!mismatch.acknowledge(0,2,true),"unexplained inventory loss accepted");
        System.out.println("Passed continuous packing: 19 stacks in one open box, real acknowledgement gate, partial update, cursor, exact baseline and working reserve");
    }
}
