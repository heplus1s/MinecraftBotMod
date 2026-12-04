package dev.societybots.core;

/** Inventory/station observations only. No items are created by this planner. */
public final class Stage0Policy {
    public enum Step { WOOD, STONE_TOOLS, FURNACE, SMELT, IRON_TOOLS, COMPLETE }
    private Stage0Policy() {}
    public static Step next(boolean wooden, boolean stone, boolean furnace, boolean ingots, boolean iron) {
        if (iron) return Step.COMPLETE;
        if (!stone && !wooden) return Step.WOOD;
        if (!stone) return Step.STONE_TOOLS;
        if (!furnace) return Step.FURNACE;
        return ingots ? Step.IRON_TOOLS : Step.SMELT;
    }
}
