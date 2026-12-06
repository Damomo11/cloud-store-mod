package dev.cloudflight.building;

/** One open box. A silent click can trigger a close, but cannot release another transfer. */
public final class GhastPackBatch {
    public enum Progress { WAIT, NEXT_STACK, CLOSE_TO_VERIFY }
    private static final int SILENT_TICKS = 10;
    private final long baseline,keep;
    private long confirmed,pending=-1,acknowledgement;
    private int stacks;
    public GhastPackBatch(long loose,long keep){
        if(keep<0||loose<keep)throw new IllegalArgumentException("装盒保留量无效");baseline=confirmed=loose;this.keep=keep;
    }
    public boolean transferable(long loose,int count){return pending<0&&count>0&&loose==confirmed&&loose-count>=keep;}
    public void submitted(long loose,int count,long ack){
        if(!transferable(loose,count))throw new IllegalStateException("上一堆装盒尚未确认或工作用料不足");
        pending=loose-count;acknowledgement=ack;stacks++;
    }
    public boolean matchesTransfer(long loose,long addedToBox,boolean cursorEmpty) {
        long expected = pending >= 0 ? pending : confirmed;
        return cursorEmpty && addedToBox > 0 && loose == expected && addedToBox == baseline - expected;
    }
    public Progress observe(long loose,long addedToBox,long ack,boolean cursorEmpty,int ticks) {
        if (pending < 0 || !matchesTransfer(loose,addedToBox,cursorEmpty)) return Progress.WAIT;
        if (ack <= acknowledgement) return ticks >= SILENT_TICKS ? Progress.CLOSE_TO_VERIFY : Progress.WAIT;
        confirmed = pending;
        pending = -1;
        return Progress.NEXT_STACK;
    }
    public long baseline(){return baseline;}
    public long confirmed(){return confirmed;}
    public int stacks(){return stacks;}
}
