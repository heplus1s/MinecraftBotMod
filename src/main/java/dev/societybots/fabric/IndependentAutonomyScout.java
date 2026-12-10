package dev.societybots.fabric;

import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;

/** Per-resident scout admission and selection; no world reads or movement side effects. */
final class IndependentAutonomyScout {
    static final int REGION_RADIUS = 8;
    static final int MAX_REGIONS = 64;
    static final int LOCALE_RADIUS = 16;
    static final int LOCALE_FAILURE_TICKS = 10 * IndependentAutonomyPolicy.SCOUT_RETRY_TICKS;
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DZ = {0, 1, 1, 1, 0, -1, -1, -1};
    private static final int[] HEIGHTS = {0, 1, -1, 2, -2, 3, -3, 4, -4, 8, -8};
    private static final int[] ESCAPE_SECTORS = {4, 3, 5, 2, 6, 1, 7, 0};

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
    private final EnumSet<Skill> failedSubstitutes = EnumSet.noneOf(Skill.class);
    private Integer localeUntil;
    private BlockPos position, localeOrigin, failedTarget;
    private boolean substitutesExhausted;

    void expire(int now) {
        regions.values().removeIf(deadline -> IndependentAutonomyPolicy.ready(now, deadline));
        if (saturatedUntil != null && IndependentAutonomyPolicy.ready(now, saturatedUntil)) saturatedUntil = null;
        if (skillUntil != null && IndependentAutonomyPolicy.ready(now, skillUntil)) skillUntil = null;
        if (localeUntil != null && IndependentAutonomyPolicy.ready(now, localeUntil)) clearLocale();
    }

    /** Height changes and short ridge recovery steps do not establish a new resource locale. */
    void observePosition(BlockPos at, int now) {
        expire(now);
        position = at.toImmutable();
        if (localeOrigin != null) {
            long dx = (long) at.getX() - localeOrigin.getX(), dz = (long) at.getZ() - localeOrigin.getZ();
            if (dx * dx + dz * dz >= LOCALE_RADIUS * LOCALE_RADIUS) clearLocale();
        }
        if (localeUntil != null && localeOrigin == null) localeOrigin = position;
    }

    private void clearLocale() {
        localeUntil = null;
        localeOrigin = null;
        failedSubstitutes.clear();
        substitutesExhausted = false;
        failedTarget = null;
    }

    boolean permits(Skill skill, int now) {
        expire(now);
        return skill != Skill.EXPLORE_WILDERNESS || skillUntil == null;
    }

    Skill automaticSkill(Skill requested, int now, int timber, boolean starterToolsMissing) {
        expire(now);
        if (requested != Skill.EXPLORE_WILDERNESS && !failedSubstitutes.contains(requested))
            return requested;
        // Cooldown expiry permits another escape attempt, not the same failed local work.
        if (skillUntil == null) return Skill.EXPLORE_WILDERNESS;
        // Apply the same admission to direct brain proposals and explore's local substitutes.
        if (timber < 16 && !failedSubstitutes.contains(Skill.CHOP_TREE)) return Skill.CHOP_TREE;
        if (starterToolsMissing && !failedSubstitutes.contains(Skill.CRAFT_AND_SMELT)) return Skill.CRAFT_AND_SMELT;
        if (!failedSubstitutes.contains(Skill.MINE_RESOURCE)) return Skill.MINE_RESOURCE;
        substitutesExhausted = true;
        // Keep the failed disks closed beyond the wait; the skill deadline itself never slides.
        regions.replaceAll((center, deadline) -> later(now, deadline, localeUntil));
        if (saturatedUntil != null) saturatedUntil = later(now, saturatedUntil, localeUntil);
        return null;
    }

    void substituteFinished(Skill skill, Status status, int now) {
        expire(now);
        if ((skillUntil != null || localeUntil != null) && skill != Skill.EXPLORE_WILDERNESS
                && (status == Status.MISSING || status == Status.BLOCKED)) {
            if (localeUntil == null) {
                localeUntil = now + LOCALE_FAILURE_TICKS;
                localeOrigin = position;
            }
            failedSubstitutes.add(skill);
        }
    }

    int retryAt(int now) {
        expire(now);
        return skillUntil == null ? now : skillUntil;
    }

    void coolDown(int now) {
        expire(now);
        if (skillUntil == null) skillUntil = IndependentAutonomyPolicy.scoutRetryAfter(now);
    }

    void routeFailed(BlockPos target, int now) {
        defer(target, now);
        failedTarget = target.toImmutable();
        coolDown(now);
    }

    void defer(BlockPos target, int now) {
        expire(now);
        BlockPos center = new BlockPos(target.getX(), 0, target.getZ());
        int deadline = IndependentAutonomyPolicy.scoutRetryAfter(now);
        if (substitutesExhausted) deadline = later(now, deadline, localeUntil);
        if (regions.containsKey(center)) regions.put(center, later(now, regions.get(center), deadline));
        else if (regions.size() < MAX_REGIONS) regions.put(center, deadline);
        // Fail closed on overflow until this newest failure expires; never evict an active region.
        else saturatedUntil = saturatedUntil == null ? deadline : later(now, saturatedUntil, deadline);
    }

    /** Compare remaining lifetimes, including deadlines on opposite sides of signed tick wrap. */
    private static int later(int now, int deadline, int other) {
        return deadline - now >= other - now ? deadline : other;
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
        observePosition(start, now);
        if (!permits(Skill.EXPLORE_WILDERNESS, now)) return Selection.COOLDOWN;
        int avoid = -1;
        if (substitutesExhausted && failedTarget != null && !available(failedTarget, now)) {
            int dx = Integer.compare(failedTarget.getX(), start.getX());
            int dz = Integer.compare(failedTarget.getZ(), start.getZ());
            for (int angle = 0; angle < 8; angle++)
                if (DX[angle] == dx && DZ[angle] == dz) { avoid = angle; break; }
        }
        for (int i = 0; i < 40; i++) {
            int angle = avoid < 0 ? Math.floorMod(first + i, 8) : (avoid + ESCAPE_SECTORS[i % 8]) % 8;
            if (angle == avoid) continue;
            int radius = i < 8 ? 16 : i < 16 ? 8 : i < 24 ? 4 : i < 32 ? 2 : 1;
            for (int dy : HEIGHTS) {
                BlockPos pos = start.add(DX[angle] * radius, dy, DZ[angle] * radius);
                if (!available(pos, now) || !admissible.test(pos)) continue;
                if (prepare.test(pos)) return Selection.FOUND;
                defer(pos, now);
                if (failedTarget == null) failedTarget = pos.toImmutable();
            }
        }
        coolDown(now);
        return Selection.EXHAUSTED;
    }
}
