package dev.cloudflight;

/** Conservative client-side release timing, learned from stable propulsion and corrections. */
public final class AdaptiveCharge {
    private long heldAt=-1,releasedAt=-1,feedbackAt=-1,correctedAt=-1;
    private int padding=6,successes;
    private String adjustment="initial";
    public void using(boolean using,long now){if(!using)heldAt=-1;else if(heldAt<0)heldAt=now;}
    public double requiredMillis(ServerFlightClock clock){
        return requiredMillis(clock,20);
    }
    public double requiredMillis(ServerFlightClock clock,int targetTicks){
        return (targetTicks+padding)*1000/Math.max(1,clock.ticksPerSecond())+Math.min(500,clock.rttMillis()*.5);
    }
    public boolean ready(int localTicks,long now,ServerFlightClock clock){
        return ready(localTicks,now,clock,20);
    }
    public boolean ready(int localTicks,long now,ServerFlightClock clock,int targetTicks){
        settle(now,clock);
        return localTicks>=targetTicks&&heldAt>=0&&releasedAt<0&&clock.measured()&&clock.fresh(now)&&clock.ticksPerSecond()>0
            &&now-heldAt>=requiredMillis(clock,targetTicks)*1e6;
    }
    public void released(long now){releasedAt=now;feedbackAt=-1;heldAt=-1;}
    public void feedback(long now){if(releasedAt>=0&&now>=releasedAt)feedbackAt=now;}
    public void correction(long now){
        correctedAt=now;padding=Math.min(20,padding+2);successes=0;adjustment="position_correction";
    }
    public void settle(long now,ServerFlightClock clock){
        if(releasedAt<0||now-releasedAt<Math.max(800,clock.rttMillis()*2+200)*1e6)return;
        if(correctedAt>=releasedAt){successes=0;adjustment="position_correction";}
        else if(feedbackAt>=releasedAt){
            adjustment="stable_motion";
            if(++successes>=4){padding=Math.max(2,padding-1);successes=0;}
        }else{padding=Math.min(20,padding+2);successes=0;adjustment="no_propulsion_feedback";}
        releasedAt=-1;
    }
    public void cancel(){heldAt=-1;releasedAt=-1;feedbackAt=-1;}
    public int paddingTicks(){return padding;}
    public String adjustment(){return adjustment;}
    public double heldMillis(long now){return heldAt<0?0:(now-heldAt)/1e6;}
}
