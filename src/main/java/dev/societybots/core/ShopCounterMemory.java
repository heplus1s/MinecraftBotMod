package dev.societybots.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Bounded observed-counter memory. A remembered entry never substitutes for live registry checks. */
public final class ShopCounterMemory {
    public static final int RANGE = 48;
    public record Site(UUID marker, String dimension, int x, int y, int z) {}
    public record Stand(int x, int y, int z) {}
    private final LinkedHashMap<UUID, Site> sites = new LinkedHashMap<>();
    public static boolean withinRange(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz <= RANGE * RANGE;
    }
    public void observe(Site site, double x, double y, double z) {
        if (!withinRange(site.x() + .5 - x, site.y() - y, site.z() + .5 - z)) return;
        sites.remove(site.marker());
        sites.put(site.marker(), site);
        while (sites.size() > 16) sites.remove(sites.keySet().iterator().next());
    }
    public void forget(UUID marker) { sites.remove(marker); }
    public List<Site> recalled(String dimension, double x, double y, double z) {
        return sites.values().stream().filter(s -> s.dimension().equals(dimension))
                .sorted(Comparator.comparingDouble(s -> square(s.x() + .5 - x) + square(s.y() - y) + square(s.z() + .5 - z)))
                .toList();
    }
    private static double square(double n) { return n * n; }
    /** Candidate heights follow the counter, never the visitor's current Y. Terrain decides the stand. */
    public static List<Stand> approaches(int x, int y, int z) {
        var result = new ArrayList<Stand>();
        for (int dy : new int[]{0, -1, 1, -2, 2, -3, 3})
            for (int radius = 1; radius <= 3; radius++)
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                    result.add(new Stand(x + d[0] * radius, y + dy, z + d[1] * radius));
        return List.copyOf(result);
    }
}
