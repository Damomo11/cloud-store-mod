package dev.cloudflight;

import java.util.OptionalDouble;

/** Future map adapter. Return fresh, cached column heights only; no network I/O on the game thread.
 * Empty means unknown, never known air. Live loaded columns take precedence.
 */
@FunctionalInterface
public interface FlightMap {
    FlightMap NONE = (dimension, x, z) -> OptionalDouble.empty();
    OptionalDouble surfaceY(String dimension, int x, int z);
}
