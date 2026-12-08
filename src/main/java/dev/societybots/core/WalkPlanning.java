package dev.societybots.core;

/** Small legs keep the loaded-world search bounded even for a 64-block destination. */
public final class WalkPlanning {
    public static final int MAX_DISTANCE = 64;
    public static final int SEGMENT_LENGTH = 8;
    private WalkPlanning() {}

    public static boolean inRange(Routes.Pos from, Routes.Pos to) {
        return distance(from, to) <= MAX_DISTANCE;
    }

    public static double distance(Routes.Pos from, Routes.Pos to) {
        return Math.sqrt(Math.pow((double)to.x() - from.x(), 2)
            + Math.pow((double)to.y() - from.y(), 2) + Math.pow((double)to.z() - from.z(), 2));
    }

    public static Routes.Pos segment(Routes.Pos from, Routes.Pos to) {
        double distance = distance(from, to);
        if (distance <= SEGMENT_LENGTH) return to;
        double scale = SEGMENT_LENGTH / distance;
        return new Routes.Pos(from.x() + (int)Math.round(((double)to.x() - from.x()) * scale),
            from.y() + (int)Math.round(((double)to.y() - from.y()) * scale),
            from.z() + (int)Math.round(((double)to.z() - from.z()) * scale));
    }
}
