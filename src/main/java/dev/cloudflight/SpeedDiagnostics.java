package dev.cloudflight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Keeps independent observations visible for ten seconds, including after speed recovers. */
public final class SpeedDiagnostics {
    public static final long RETAIN_NS = 10_000_000_000L;
    public record Notice(String code, String text, long until) {}
    private final LinkedHashMap<String, Notice> notices = new LinkedHashMap<>();
    public boolean note(String code, String text, long now) {
        notices.values().removeIf(n -> n.until() <= now);
        Notice previous = notices.put(code, new Notice(code, text, now + RETAIN_NS));
        // Keep the latest distinct observations; a repeated status cannot evict another cause.
        if (previous == null && notices.size() > 6) notices.remove(notices.keySet().iterator().next());
        return previous == null;
    }
    public List<Notice> visible(long now) {
        notices.values().removeIf(n -> n.until() <= now);
        return new ArrayList<>(notices.values());
    }
    public static boolean slow(String phase, double phaseSeconds, double horizontal, double peak) {
        return phase.equals("cruise") && phaseSeconds >= 3 && (horizontal < 30 || peak > 80 && horizontal < peak * .35);
    }
}
