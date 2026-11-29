package dev.societybots.core;

/** Deterministic minimum self-preservation, independent of local language model availability. */
public final class SurvivalPolicy {
    public enum Need { NONE, EAT, RETREAT, FORAGE }

    private SurvivalPolicy() {}

    public static Need decide(boolean taskActive, boolean threatened, int food, float health, boolean eligibleFood) {
        if (taskActive) return Need.NONE; // never seize an established movement or held-item lease
        if (threatened) return Need.RETREAT;
        if (!needsFood(food, health)) return Need.NONE;
        return eligibleFood ? Need.EAT : Need.FORAGE;
    }

    /** Lacking food does not let a Bot ignore hunger and resume paid work. */
    public static boolean mustSuspend(boolean threatened, int food, float health) {
        return threatened || needsFood(food, health);
    }

    public static boolean lowHealth(float health) {
        return Float.isFinite(health) && health > 0 && health <= 10;
    }

    private static boolean needsFood(int food, float health) {
        return food >= 0 && Float.isFinite(health) && health > 0 && food <= (lowHealth(health) ? 17 : 14);
    }

    /** Prefer replenishment over wasting a full meal when a smaller food fills as much. */
    public static int foodPriority(int currentFood, int restoration, int saturationTenths) {
        if (currentFood < 0 || currentFood >= 20 || restoration <= 0 || restoration > 20
                || saturationTenths < 0 || saturationTenths > 160) return -1;
        int deficit = 20 - currentFood;
        return Math.min(deficit, restoration) * 1_000 + saturationTenths - 200 * Math.max(0, restoration - deficit);
    }

    public static boolean movesAway(double currentDistanceSquared, double proposedDistanceSquared) {
        return Double.isFinite(currentDistanceSquared) && Double.isFinite(proposedDistanceSquared)
                && currentDistanceSquared >= 0 && proposedDistanceSquared >= currentDistanceSquared + 0.25;
    }
}
