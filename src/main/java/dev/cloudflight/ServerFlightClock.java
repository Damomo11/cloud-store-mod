package dev.cloudflight;

/** Observed server progress, including delivery jitter; never an exact item-use acknowledgement. */
public final class ServerFlightClock {
    private final long[] ticks=new long[4],received=new long[4];
    private int count;
    private Object world;
    private double rttMillis=100;
    public void reset(){count=0;world=null;rttMillis=100;}
    public void time(Object currentWorld,long gameTick,long now){
        if(world!=currentWorld||(count>0&&gameTick<ticks[count-1])){count=0;world=currentWorld;}
        if(count==4){System.arraycopy(ticks,1,ticks,0,3);System.arraycopy(received,1,received,0,3);count=3;}
        ticks[count]=gameTick;received[count]=now;count++;
    }
    public void pong(double milliseconds){
        if(Double.isFinite(milliseconds)&&milliseconds>=0&&milliseconds<=30000)rttMillis=milliseconds;
    }
    public boolean measured(){return count>=2;}
    public double ticksPerSecond(){
        if(count<2)return 20;
        long elapsed=received[count-1]-received[0],advanced=ticks[count-1]-ticks[0];
        return elapsed<=0?20:Math.max(0,Math.min(20,advanced*1e9/elapsed));
    }
    public boolean fresh(long now){
        if(count<2)return true;
        double period=(received[count-1]-received[0])/(double)(count-1);
        return now-received[count-1]<=Math.max(2e9,period*2+250e6);
    }
    public double rttMillis(){return rttMillis;}
    public double ageMillis(long now){return count==0?-1:(now-received[count-1])/1e6;}
}
