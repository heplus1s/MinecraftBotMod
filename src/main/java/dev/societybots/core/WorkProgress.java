package dev.societybots.core;

/** Shared block arrival and bounded preparation policy; no inventory mutations. */
public final class WorkProgress {
    public static final long PREPARATION_TICKS = 1200L;
    private long lastProgress = -1;
    public void begin(long now) { if (lastProgress < 0) lastProgress = now; }
    public long age(long now) { return lastProgress < 0 ? -1 : now - lastProgress; }
    public void clear() { lastProgress = -1; }
    public void progress(long now) { lastProgress = now; }
    public boolean expired(long now) { return lastProgress >= 0 && (now < lastProgress || now - lastProgress >= PREPARATION_TICKS); }
    public static boolean arrived(int x, int y, int z, int tx, int ty, int tz) {
        return Math.abs((long)x - tx) <= 1 && Math.abs((long)y - ty) <= 1 && Math.abs((long)z - tz) <= 1;
    }
    public static boolean near(double x, double y, double z, double tx, double ty, double tz) {
        return Math.hypot(x - tx, z - tz) <= 0.48 && Math.abs(y - ty) <= 0.6;
    }
    public static boolean standby(Employment employment, boolean assigned) {
        return employment.employer() != null && employment.scheme() != Employment.Scheme.INDEPENDENT && !assigned;
    }
}
