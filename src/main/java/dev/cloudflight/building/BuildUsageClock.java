package dev.cloudflight.building;

import java.time.Instant;
import java.util.*;

/** Monotonic observed work time; explicit pauses and long unobserved gaps are separate. */
public final class BuildUsageClock {
    private long previous, accumulated, total;
    private boolean initialized, working;
    private String phase="";
    public long activeMillis(){return total;}
    public void restore(long millis){
        if(initialized||millis<0)throw new IllegalStateException("累计运行时间无效");
        total=millis;
    }
    public List<Map<String,?>> update(String next,boolean active,Instant at,long nanos) {
        var result=new ArrayList<Map<String,?>>();long gap=0;
        if(initialized&&working){long elapsed=Math.max(0,(nanos-previous)/1_000_000);if(elapsed>30_000)gap=elapsed;else {accumulated+=elapsed;total+=elapsed;}}
        if(working&&(!active||!phase.equals(next)||accumulated>=5000||gap>0)){
            if(accumulated>0||gap>0)result.add(Map.of("phase",phase,"activeMillis",accumulated,"unobservedMillis",Math.min(gap,604_800_000L),"measuredAt",at.toString()));
            accumulated=0;
        }
        initialized=true;previous=nanos;working=active;phase=next;return result;
    }
}
