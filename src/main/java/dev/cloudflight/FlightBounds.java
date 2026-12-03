package dev.cloudflight;

import java.util.OptionalDouble;

/** A conservative terrain ceiling, usable only while a recovery remains above buildable blocks. */
public final class FlightBounds {
    private FlightBounds() {}
    public static OptionalDouble upperSurface(double y,double vy,double pitch,double maximumY,double distance,double descentDistance){
        if(!Double.isFinite(y)||!Double.isFinite(vy)||!Double.isFinite(pitch)||!Double.isFinite(maximumY)
            ||!Double.isFinite(distance)||!Double.isFinite(descentDistance)||descentDistance<0||distance<=descentDistance)return OptionalDouble.empty();
        // 24 ticks cover 1.2 seconds of recovery. Apply two Riptide III impulses
        // downwards immediately, then use free fall (without elytra lift or drag).
        double downwardImpulse=Math.max(0,6*Math.sin(Math.toRadians(pitch)));
        double lowest=y+Math.min(0,vy-downwardImpulse)*24-.04*24*25;
        return lowest>=maximumY+8?OptionalDouble.of(maximumY+1):OptionalDouble.empty();
    }
}
