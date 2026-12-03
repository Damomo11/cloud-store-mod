package dev.cloudflight;

import dev.cloudflight.reconnect.ReconnectPolicy;
import static dev.cloudflight.reconnect.ReconnectPolicy.Action.*;
import static dev.cloudflight.reconnect.ReconnectPolicy.View.*;

public final class ReconnectPolicyTest {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) {
        var policy = new ReconnectPolicy();
        check(policy.step(DISCONNECTED, true, 0) == NONE, "off by default");
        policy.enable(true);
        check(policy.step(DISCONNECTED, false, 0) == NONE, "unknown server cannot reconnect");
        long now = 100;
        for (long delay : new long[] {5000, 10000, 20000, 30000, 30000}) {
            check(policy.step(DISCONNECTED, true, now) == RETURN_TO_LIST, "failed connection returns to list");
            check(policy.retryAt() == now + delay, "bounded exponential backoff");
            check(policy.step(SERVER_LIST, true, now + delay - 1) == NONE, "must wait full delay");
            check(policy.step(OTHER, true, now + delay) == NONE, "do not interrupt prompts or settings");
            check(policy.step(SERVER_LIST, true, now + delay) == CONNECT, "retry after wait");
            now += delay + 1;
            check(policy.step(CONNECTING, true, now) == NONE, "allow connection to progress");
        }
        policy.step(CONNECTED, true, now);
        check(policy.failures() == 0 && policy.retryAt() < 0, "success resets failures and pending retry");
        policy.step(CONNECTING, true, now);
        check(policy.step(CONNECTING, true, now + 59999) == NONE, "watchdog must not fire early");
        check(policy.step(CONNECTING, true, now + 60000) == CANCEL_TO_LIST, "stuck login must cancel natively");
        check(policy.retryAt() == now + 65000, "watchdog also schedules a delayed retry");
        check(policy.step(TITLE, true, now + 60001) == NONE, "returning to title cancels current cycle");
        check(policy.step(SERVER_LIST, true, now + 90000) == NONE, "manual return must not reconnect");
        policy.step(DISCONNECTED, true, now);
        policy.enable(false);
        check(policy.step(SERVER_LIST, true, now + 100000) == NONE, "disable cancels scheduled retry");
        System.out.println("Passed reconnect backoff, list return, watchdog, prompt, success and disable checks");
    }
}
