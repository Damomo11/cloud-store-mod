package dev.cloudflight;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Recognize this server's request envelopes and paired, tokenized buttons only. */
public final class TeleportRequests {
    public enum Direction { COME, TRAVEL }
    public record Request(String player, Direction direction, String command) {}
    private static final Pattern MESSAGE = Pattern.compile("^(?:\\[\\d{2}:\\d{2}:\\d{2}\\]\\s*)?(?:≡\\s*TSL\\s*»|\\[TSL\\])\\s*([A-Za-z0-9_]{3,16})\\s+(想传送到你身边|请求传送到你的位置|请求你传送到他的位置)\\s*[（(]\\d{1,3}\\s*秒内有效[）)]\\s*\\[接受\\]\\s*\\[拒绝\\]\\s*$");
    private static final Pattern ACTION = Pattern.compile("^/tsl tpa (accept|deny) ([A-Za-z0-9_-]{1,256})$");
    private final Map<String, Long> accepted = new LinkedHashMap<>();

    public static Request parse(String message, List<String> commands) {
        var match = MESSAGE.matcher(message);
        if (!match.matches()) return null;
        Set<String> accepts = new HashSet<>(), denies = new HashSet<>();
        for (String command : commands) {
            var action = ACTION.matcher(command);
            if (action.matches()) (action.group(1).equals("accept") ? accepts : denies).add(action.group(2));
        }
        if (accepts.size() != 1 || !denies.equals(accepts)) return null;
        return new Request(match.group(1), match.group(2).equals("请求你传送到他的位置") ? Direction.TRAVEL : Direction.COME,
            "tsl tpa accept " + accepts.iterator().next());
    }
    public boolean shouldAccept(Request request, GeneralData.Rule rule, long now) {
        accepted.values().removeIf(at -> now - at >= 60_000);
        if (request == null || !rule.enabled() || !rule.allows(request.player()) || accepted.containsKey(request.command())) return false;
        accepted.put(request.command(), now);
        while (accepted.size() > 128) accepted.remove(accepted.keySet().iterator().next());
        return true;
    }
    public void clear() { accepted.clear(); }
}
