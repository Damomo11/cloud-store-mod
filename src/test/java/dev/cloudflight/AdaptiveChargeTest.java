package dev.cloudflight;

public final class AdaptiveChargeTest {
    private static int checks;
    private static final long SECOND=1_000_000_000L;
    private static void check(boolean condition,String reason){checks++;if(!condition)throw new AssertionError(reason);}
    private static ServerFlightClock clock(long secondTick){
        var clock=new ServerFlightClock();Object world=new Object();clock.time(world,0,0);clock.time(world,secondTick,SECOND);clock.pong(60);return clock;
    }
    public static void main(String[] args){
        var fast=clock(20);var slow=clock(10);var charge=new AdaptiveCharge();
        check(!charge.ready(30,SECOND,new ServerFlightClock()),"No release without observed server progression");
        charge.using(true,SECOND);
        check(!charge.ready(40,2*SECOND,fast),"Local full animation cannot bypass the server-time estimate");
        check(!charge.ready(19,2_400_000_000L,fast),"Wall time cannot bypass the local use counter");
        check(charge.ready(27,2_400_000_000L,fast),"Stable 20 TPS permits release after the conservative margin");
        check(!charge.ready(27,2_400_000_000L,slow),"Ten TPS requires a longer hold than twenty TPS");
        check(charge.requiredMillis(slow)>2_600&&charge.requiredMillis(fast)<1_400,"Server slowdown scales holding time");
        charge.using(false,2_400_000_000L);charge.using(true,2_500_000_000L);
        check(!charge.ready(40,2_600_000_000L,fast),"Interrupted item use resets the hold duration");
        check(!charge.ready(40,5*SECOND,fast),"Stale server progress prevents release");
        Object world=new Object();fast.time(world,100,5*SECOND);fast.time(world,120,6*SECOND);
        check(charge.ready(40,6*SECOND,fast),"Fresh progression resumes a held charge");
        fast.time(new Object(),0,7*SECOND);
        check(!fast.measured(),"Dimension change clears prior timing");
        var frozen=clock(0);check(frozen.ticksPerSecond()==0&&!charge.ready(100,SECOND,frozen),"Frozen server time cannot release");
        var stable=clock(20);var learning=new AdaptiveCharge();
        for(int i=0;i<4;i++){long t=(i+1)*SECOND;learning.released(t);learning.feedback(t+100_000_000L);learning.settle(t+900_000_000L,stable);}
        check(learning.paddingTicks()==5,"Repeated positive propulsion slowly reduces the margin");
        learning.released(10*SECOND);learning.settle(11*SECOND,stable);
        check(learning.paddingTicks()==7,"Missing propulsion backs off rather than speeding up");
        learning.released(12*SECOND);learning.feedback(12*SECOND+100_000_000L);learning.correction(12*SECOND+200_000_000L);learning.settle(13*SECOND,stable);
        check(learning.paddingTicks()==9,"Server correction overrides apparently positive motion");
        for(int i=0;i<50;i++)learning.correction(14*SECOND+i);
        check(learning.paddingTicks()==20,"Backoff stays bounded");
        learning.using(true,SECOND);learning.cancel();
        check(!learning.ready(100,2*SECOND,stable),"Cancel cannot leave an armed release");
        double before=charge.requiredMillis(stable);stable.pong(400);
        check(charge.requiredMillis(stable)>before,"Delayed replies increase the transit margin");
        stable.pong(Double.NaN);check(stable.rttMillis()==400,"Invalid RTT cannot poison timing");
        var reset=new ServerFlightClock();Object same=new Object();reset.time(same,100,0);reset.time(same,120,SECOND);reset.time(same,5,2*SECOND);
        check(!reset.measured(),"Server clock rollback discards previous samples");
        reset.time(same,25,2*SECOND);check(Double.isFinite(reset.ticksPerSecond())&&reset.ticksPerSecond()<=20,"Bunched arrivals never imply more than twenty TPS");
        System.out.println("Passed "+checks+" adaptive charge and observed server clock checks");
    }
}
