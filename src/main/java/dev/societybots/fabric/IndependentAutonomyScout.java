package dev.societybots.fabric;

import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.SurvivalSkills.Skill;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;

/** Per-resident scout admission and selection; no world reads or movement side effects. */
final class IndependentAutonomyScout {
    static final int REGION_RADIUS = 8;
    static final int MAX_REGIONS = 64;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DZ = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] HEIGHTS = {0, 1, -1, 2, -2, 3, -3, 4, -4, 8, -8};

    enum Selection {
        FOUND("loaded_wilderness_route"), EXHAUSTED("no_reachable_scout_route"), COOLDOWN("scout_cooldown");
        private final String reason;
        Selection(String reason) { this.reason = reason; }
        String reason() { return reason; }
    }

    // Separate from the short resource retry map: capacity pressure must not erase live failures.
    private final Map<BlockPos, Integer> regions = new HashMap<>();
    private Integer saturatedUntil;
    private Integer skillUntil;

    void expire(int now) {
        regions.values().removeIf(deadline -> IndependentAutonomyPolicy.ready(now, deadline));
        if (saturatedUntil != null && IndependentAutonomyPolicy.ready(now, saturatedUntil)) saturatedUntil = null;
        if (skillUntil != null && IndependentAutonomyPolicy.ready(now, skillUntil)) skillUntil = null;
    }

    boolean permits(Skill skill, int now) {
        expire(now);
        return skill != Skill.EXPLORE_WILDERNESS || skillUntil == null;
    }

    Skill automaticSkill(Skill requested, int now, int timber, boolean starterToolsMissing) {
        if (permits(requested, now)) return requested;
        // Actually start a local action even when the brain's last result now describes crafting.
        return timber < 16 ? Skill.CHOP_TREE : starterToolsMissing ? Skill.CRAFT_AND_SMELT : Skill.MINE_RESOURCE;
    }

    void coolDown(int now) {
        skillUntil = IndependentAutonomyPolicy.scoutRetryAfter(now);
    }

    void routeFailed(BlockPos target, int now) {
        defer(target, now);
        coolDown(now);
    }

    void defer(BlockPos target, int now) {
        expire(now);
        BlockPos center = new BlockPos(target.getX(), 0, target.getZ());
        int deadline = IndependentAutonomyPolicy.scoutRetryAfter(now);
        if (regions.containsKey(center) || regions.size() < MAX_REGIONS) regions.put(center, deadline);
        // Fail closed on overflow until this newest failure expires; never evict an active region.
        else saturatedUntil = deadline;
    }

    boolean available(BlockPos target, int now) {
        expire(now);
        if (saturatedUntil != null) return false;
        for (BlockPos center : regions.keySet()) {
            long dx = (long) target.getX() - center.getX(), dz = (long) target.getZ() - center.getZ();
            if (Math.abs(dx) <= REGION_RADIUS && Math.abs(dz) <= REGION_RADIUS
                    && dx * dx + dz * dz <= REGION_RADIUS * REGION_RADIUS) return false;
        }
        return true;
    }

    int regionCount(int now) { expire(now); return regions.size(); }

    /** A pass succeeds only after the real route adapter accepts prepareScout, not just its endpoint. */
    Selection choose(BlockPos start, int first, int now, Predicate<BlockPos> admissible, Predicate<BlockPos> prepare) {
        if (!permits(Skill.EXPLORE_WILDERNESS, now)) return Selection.COOLDOWN;
        for (int i = 0; i < 40; i++) {
            int angle = Math.floorMod(first + i, 8);
            int radius = i < 8 ? 16 : i < 16 ? 8 : i < 24 ? 4 : i < 32 ? 2 : 1;
            for (int dy : HEIGHTS) {
                BlockPos pos = start.add(DX[angle] * radius, dy, DZ[angle] * radius);
                if (!available(pos, now) || !admissible.test(pos)) continue;
                if (prepare.test(pos)) return Selection.FOUND;
                defer(pos, now);
            }
        }
        coolDown(now);
        return Selection.EXHAUSTED;
    }
}
