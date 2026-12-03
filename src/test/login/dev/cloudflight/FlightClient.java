package dev.cloudflight;

public final class FlightClient {
    public String serverScope() { return "a".repeat(24); }
    public boolean flying() { return false; }
    public boolean repairing() { return false; }
    public void notifyUser(String message) {}
    public static String message(Throwable error) { return error.getMessage(); }
}
