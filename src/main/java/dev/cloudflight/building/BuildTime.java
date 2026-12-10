package dev.cloudflight.building;

import java.util.function.LongSupplier;

final class BuildTime {
    static LongSupplier clock=System::currentTimeMillis;
    static long now(){return clock.getAsLong();}
    private BuildTime(){}
}
