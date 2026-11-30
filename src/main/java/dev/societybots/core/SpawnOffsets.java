package dev.societybots.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Bounded, deterministic nearest-first candidates within three blocks of a command origin. */
public final class SpawnOffsets {
    public record Offset(int x, int y, int z) {
        public int distanceSquared() { return x*x+y*y+z*z; }
    }

    private static final List<Offset> NEAR = build();
    private SpawnOffsets() {}
    public static List<Offset> near() { return NEAR; }

    private static List<Offset> build() {
        var result = new ArrayList<Offset>();
        for(int dy=-2;dy<=2;dy++) for(int dx=-3;dx<=3;dx++) for(int dz=-3;dz<=3;dz++) {
            var offset = new Offset(dx,dy,dz);
            if(offset.distanceSquared()<=9) result.add(offset);
        }
        result.sort(Comparator.comparingInt(Offset::distanceSquared)
                .thenComparingInt(o -> Math.abs(o.y()))
                .thenComparing(Comparator.comparingInt(Offset::y).reversed())
                .thenComparingInt(Offset::x)
                .thenComparingInt(Offset::z));
        return List.copyOf(result);
    }
}
