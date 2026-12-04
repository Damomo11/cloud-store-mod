package dev.cloudflight.building;

/** One open box, sequential stack transfers. Predicted inventory changes never release the next click. */
public final class GhastPackBatch {
    private final long baseline,keep;
    private long confirmed,pending=-1,acknowledgement;
    private int stacks;
    public GhastPackBatch(long loose,long keep){
        if(keep<0||loose<keep)throw new IllegalArgumentException("装盒保留量无效");baseline=confirmed=loose;this.keep=keep;
    }
    public boolean transferable(long loose,int count){return pending<0&&count>0&&loose==confirmed&&loose-count>=keep;}
    public void submitted(long loose,int count,long ack){
        if(!transferable(loose,count))throw new IllegalStateException("上一堆装盒尚未确认或工作用料不足");
        pending=loose-count;acknowledgement=ack;
    }
    public boolean acknowledge(long loose,long ack,boolean cursorEmpty){
        if(pending<0||ack<=acknowledgement||!cursorEmpty||loose!=pending)return false;
        confirmed=pending;pending=-1;stacks++;return true;
    }
    public long baseline(){return baseline;}
    public long confirmed(){return confirmed;}
    public int stacks(){return stacks;}
}
