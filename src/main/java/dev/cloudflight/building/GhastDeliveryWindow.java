package dev.cloudflight.building;

/** Relative to real pickup progress and the first confirmed idle state, not order creation time. */
public final class GhastDeliveryWindow {
    private long idleAt,noticeAt,changeAt,fullAt;
    public void reset(){idleAt=noticeAt=changeAt=fullAt=0;}
    public void inventory(long now,boolean full,boolean changed){
        if(changed)changeAt=now;
        if(!full)fullAt=0;else if(fullAt==0||changed)fullAt=now;
    }
    public void task(long now,boolean active){if(active)idleAt=0;else if(idleAt==0)idleAt=now;}
    public void notice(long now){noticeAt=now;}
    public boolean fullStable(long now){return fullAt!=0&&now-fullAt>=1000;}
    public boolean settled(long now){return idleAt!=0&&now-Math.max(idleAt,Math.max(changeAt,noticeAt))>=5000;}
    public boolean unconfirmedTooLong(long now){return idleAt!=0&&now-Math.max(idleAt,Math.max(changeAt,noticeAt))>=30000;}
    public long idleAt(){return idleAt;}
    public long noticeAt(){return noticeAt;}
}
