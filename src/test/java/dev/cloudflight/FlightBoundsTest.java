package dev.cloudflight;

public final class FlightBoundsTest {
    public static void main(String[] args){
        if(FlightBounds.upperSurface(431,0,0,383,5000,1500).orElseThrow()!=384)throw new AssertionError("High level flight has a conservative terrain ceiling");
        if(FlightBounds.upperSurface(399,0,0,383,5000,1500).isPresent())throw new AssertionError("Low clearance cannot cover the recovery horizon");
        if(FlightBounds.upperSurface(431,-2,20,383,5000,1500).isPresent())throw new AssertionError("Fast descent must retain received-chunk checks");
        if(FlightBounds.upperSurface(431,0,0,383,1500,1500).isPresent())throw new AssertionError("Terminal flight cannot substitute a ceiling for terrain");
        if(FlightBounds.upperSurface(415,0,0,383,5000,1500).isEmpty())throw new AssertionError("The exact recovery boundary is safe");
        if(FlightBounds.upperSurface(414.99,0,0,383,5000,1500).isPresent())throw new AssertionError("Below the recovery boundary is unknown");
        if(FlightBounds.upperSurface(Double.NaN,0,0,383,5000,1500).isPresent())throw new AssertionError("Non-finite state is unknown");
        if(FlightBounds.upperSurface(431,0,5,383,5000,1500).isEmpty())throw new AssertionError("A small downward aim remains inside the conservative envelope");
        if(FlightBounds.upperSurface(431,0,30,383,5000,1500).isPresent())throw new AssertionError("An impending steep downward boost cannot assume clear air");
        for(int maximum:new int[]{255,319,383}){
            double bound=FlightBounds.upperSurface(maximum+48,0,0,maximum,5000,1500).orElseThrow();
            if(bound!=maximum+1)throw new AssertionError("The upper bound must fit the native heightmap/map contract");
        }
        System.out.println("Passed 12 world-ceiling, map-contract, recovery-envelope and terminal-isolation checks");
    }
}
