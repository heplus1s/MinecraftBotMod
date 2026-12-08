package dev.societybots.core;

import java.util.Objects;

/** Shared movement-only watchdog. Changing a goal cannot hide a stationary actor. */
public final class MovementWatchdog<T> {
    public static final long STUCK_TICKS = 200;
    private long since = Long.MIN_VALUE;
    private double x, z;
    private T failedTarget;
    private int failures;

    public boolean stalled(long now, double px, double py, double pz) {
        double dx = px - x, dz = pz - z;
        // Repeated jumps against a wall are not walking progress. A step also moves horizontally.
        if (since == Long.MIN_VALUE || now < since || dx * dx + dz * dz >= 0.25) {
            progress(now, px, py, pz);
            return false;
        }
        return now - since >= STUCK_TICKS;
    }

    public void progress(long now, double px, double py, double pz) {
        since = now; x = px; z = pz;
    }

    public boolean failed(T target) {
        failures = Objects.equals(failedTarget, target) ? failures + 1 : 1;
        failedTarget = target;
        return failures >= 2;
    }

    public void clear() { since = Long.MIN_VALUE; failedTarget = null; failures = 0; }
}
