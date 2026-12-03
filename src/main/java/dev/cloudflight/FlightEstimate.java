package dev.cloudflight;

import java.util.Locale;

/** Calibrated from the clean 5,000 / 10,000 block outbound arrival measurements. */
public final class FlightEstimate {
    public static final double SPEED = 191.3140785820454;
    public static final double OVERHEAD = 24.726626399736006;
    private FlightEstimate() {}
    public static double seconds(double distance) {
        if (!Double.isFinite(distance) || distance < 0) throw new IllegalArgumentException("距离无效");
        return distance < .2 ? 0 : distance / SPEED + OVERHEAD;
    }
    public static boolean calibrated(double distance) { return distance >= 5000 && distance <= 10000; }
    public static String duration(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) return "—";
        long rounded = Math.round(seconds);
        return rounded < 60 ? rounded + " 秒" : String.format(Locale.ROOT, "%d 分 %02d 秒", rounded / 60, rounded % 60);
    }
    public static int requiredRemaining(int maximum, double distance) {
        return requiredRemaining(maximum, distance, FlightOptions.DEFAULT);
    }
    public static int requiredRemaining(int maximum, double distance, FlightOptions options) {
        return options.minimumRemaining(maximum) + (int)Math.ceil(maximum * .1 * distance / 10000);
    }
}
