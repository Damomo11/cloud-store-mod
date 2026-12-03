package dev.cloudflight;

/** Values are copied at takeoff; editing the saved options cannot alter an active flight. */
public record FlightOptions(int durabilityPercent, boolean fastMode, Charge launchCharge, Charge cruiseCharge) {
    public enum ChargeMode { FIXED, ADAPTIVE }
    public record Charge(ChargeMode mode, int ticks) {
        public Charge {
            java.util.Objects.requireNonNull(mode, "蓄力模式不能为空");
            if (ticks < 10 || ticks > 100) throw new IllegalArgumentException("蓄力请输入 10–100 的整数 tick");
        }
        public boolean adaptive() { return mode == ChargeMode.ADAPTIVE; }
        public String label() { return (adaptive() ? "自适应 " : "固定 ") + ticks + "t"; }
    }
    public static final Charge DEFAULT_LAUNCH = new Charge(ChargeMode.FIXED, 10);
    public static final Charge DEFAULT_CRUISE = new Charge(ChargeMode.FIXED, 26);
    public static final FlightOptions DEFAULT = new FlightOptions(20, false);
    public FlightOptions(int durabilityPercent) { this(durabilityPercent, false); }
    public FlightOptions(int durabilityPercent, boolean fastMode) { this(durabilityPercent, fastMode, DEFAULT_LAUNCH, DEFAULT_CRUISE); }
    public FlightOptions {
        if (durabilityPercent < 1 || durabilityPercent > 95)
            throw new IllegalArgumentException("耐久下限请输入 1–95 的整数百分比");
        // Missing fields in pre-0.6.0 coordinate files keep the coordinates and other options intact.
        if (launchCharge == null) launchCharge = DEFAULT_LAUNCH;
        if (cruiseCharge == null) cruiseCharge = DEFAULT_CRUISE;
    }
    public int minimumRemaining(int maximum) {
        if (maximum <= 0) throw new IllegalArgumentException("装备最大耐久无效");
        return (int)Math.ceil(maximum * durabilityPercent / 100d);
    }
}
