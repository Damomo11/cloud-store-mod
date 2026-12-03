package dev.cloudflight.reconnect;

/** Clock-driven retry decisions, independent of Minecraft screens and networking. */
public final class ReconnectPolicy {
    public enum View { CONNECTED, CONNECTING, DISCONNECTED, SERVER_LIST, TITLE, OTHER }
    public enum Action { NONE, RETURN_TO_LIST, CANCEL_TO_LIST, CONNECT }
    public static final long CONNECT_TIMEOUT_MS = 60_000;
    private boolean enabled;
    private int failures;
    private long retryAt = -1, connectingSince = -1;

    public boolean enabled() { return enabled; }
    public int failures() { return failures; }
    public long retryAt() { return retryAt; }
    public void enable(boolean value) { enabled = value; reset(); }
    public void reset() { failures = 0; retryAt = connectingSince = -1; }
    public void attempting(long now) { retryAt = -1; connectingSince = now; }
    private void failed(long now) {
        failures = Math.min(failures + 1, 1000);
        retryAt = now + Math.min(30_000L, 5_000L << Math.min(failures - 1, 3));
        connectingSince = -1;
    }

    public Action step(View view, boolean targetKnown, long now) {
        if (!enabled || !targetKnown) return Action.NONE;
        if (view == View.CONNECTED) { reset();return Action.NONE; }
        if (view == View.CONNECTING) {
            if (connectingSince < 0) attempting(now);
            if (now - connectingSince < CONNECT_TIMEOUT_MS) return Action.NONE;
            failed(now);return Action.CANCEL_TO_LIST;
        }
        connectingSince = -1;
        if (view == View.DISCONNECTED) { failed(now);return Action.RETURN_TO_LIST; }
        // Returning to the title screen intentionally ends the current retry cycle.
        if (view == View.TITLE) { reset();return Action.NONE; }
        if (view == View.SERVER_LIST && retryAt >= 0 && now >= retryAt) {
            attempting(now);return Action.CONNECT;
        }
        return Action.NONE;
    }
}
