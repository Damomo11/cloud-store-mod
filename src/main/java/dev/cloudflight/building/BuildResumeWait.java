package dev.cloudflight.building;

/** One bounded, cancellable readiness wait per new game connection. */
public final class BuildResumeWait {
    public static final long WORLD_WAIT=10_000,MAX_WAIT=300_000;
    private long started,next;private boolean cancelled,finished;
    public void begin(long now){started=now;next=now+WORLD_WAIT;cancelled=finished=false;}
    public boolean poll(long now){if(cancelled||finished||now<next)return false;next=now+5000;return true;}
    public boolean expired(long now){return now-started>=MAX_WAIT;}
    public void cancel(){cancelled=true;}
    public void finish(){finished=true;}
    public boolean active(){return !cancelled&&!finished;}
}
