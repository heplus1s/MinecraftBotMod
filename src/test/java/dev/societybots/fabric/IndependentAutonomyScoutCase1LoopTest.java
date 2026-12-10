package dev.societybots.fabric;

import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.SurvivalBrain;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Offline reproduction of the observed post-cooldown Case1 ridge loop. */
class IndependentAutonomyScoutCase1LoopTest {
    private static final BlockPos LOCALE = new BlockPos(198, 89, 163);
    private static final BlockPos TARGET = new BlockPos(198, 85, 147);
    private static final int[] START_TICKS = {2000, Integer.MAX_VALUE - 50};

    private IndependentAutonomyScout exhausted(int now) {
        var scout = new IndependentAutonomyScout();
        scout.observePosition(LOCALE, now);
        scout.routeFailed(TARGET, now);
        int elapsed = 40;
        for (Skill skill : List.of(Skill.CHOP_TREE, Skill.CRAFT_AND_SMELT, Skill.MINE_RESOURCE)) {
            assertEquals(skill, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + elapsed, 0, true));
            scout.substituteFinished(skill, Status.MISSING, now + elapsed + 1);
            elapsed += 40;
        }
        assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + elapsed, 0, true));
        assertEquals(now + 1200, scout.retryAt(now + elapsed));
        return scout;
    }

    @Test void actualScoutRetryRulesCannotRestartMissingChopAtTheSameLocale() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            int retry = scout.retryAt(now + 1199);
            var last = new SurvivalSkills.Result(Skill.MINE_RESOURCE, Status.MISSING,
                    "safe_wilderness_or_suitable_pickaxe", now + 41);
            var snapshot = new SurvivalBrain.Snapshot("none", last, 0, 0, 0, 20,
                    true, false, 0, false, "starter_tools", List.of("chop_tree:natural_tree"));
            var decision = new SurvivalBrain(now).rules(retry, snapshot, "scout_retry");
            assertEquals(Skill.EXPLORE_WILDERNESS,
                    scout.automaticSkill(decision.choice().skill(), retry, 0, true));
            assertEquals(Skill.EXPLORE_WILDERNESS,
                    scout.automaticSkill(Skill.CHOP_TREE, retry, 0, true), "direct model/rules wood proposal shares memory");
        }
    }

    @Test void exhaustedWaitKeepsFailedHorizontalDiskClosedAfterSkillExpiry() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            for (int elapsed : new int[]{1200, 1201, 2400, 3600}) {
                assertTrue(scout.permits(Skill.EXPLORE_WILDERNESS, now + elapsed));
                for (int y : new int[]{-64, 85, 96, 319})
                    assertFalse(scout.available(new BlockPos(198, y, 147), now + elapsed),
                            "skill expiry must not reopen the failed disk at another height");
            }
        }
    }

    @Test void retrySearchPrefersOppositeSectorAndNeverPreparesTheFailedDisk() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            var prepared = new ArrayList<BlockPos>();
            assertEquals(IndependentAutonomyScout.Selection.FOUND,
                    scout.choose(LOCALE, 6, now + 1200, p -> p.getY() == 85, p -> {
                        prepared.add(p); return true;
                    }));
            assertEquals(List.of(new BlockPos(198, 85, 179)), prepared,
                    "the failed north sector must yield to the opposite south sector");
            assertFalse(scout.available(TARGET, now + 1200));
        }
    }

    @Test void repeatedSixtySecondRetriesCannotReopenChopOrEarlierFailedDisks() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            var failures = new ArrayList<BlockPos>(List.of(TARGET));
            for (int cycle = 1; cycle <= 5; cycle++) {
                int retry = scout.retryAt(now + (cycle - 1) * 1200 + 1199);
                assertTrue(IndependentAutonomyPolicy.ready(retry, scout.retryAt(retry)));
                assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CHOP_TREE, retry, 0, true));
                var prepared = new ArrayList<BlockPos>();
                var selection = scout.choose(LOCALE, 6, retry, p -> p.getY() == LOCALE.getY(), p -> {
                    for (BlockPos failed : failures)
                        assertTrue(p.getSquaredDistance(new BlockPos(failed.getX(), p.getY(), failed.getZ())) > 64);
                    prepared.add(p); return true;
                });
                assertEquals(IndependentAutonomyScout.Selection.FOUND, selection);
                BlockPos next = prepared.get(0);
                scout.routeFailed(next, retry); // Bot never displaced, as in the live report.
                failures.add(next);
                assertNull(scout.automaticSkill(Skill.CHOP_TREE, retry + 40, 0, true));
                assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, retry + 41, 0, true));
                assertEquals(retry + 1200, scout.retryAt(retry + 41));
                for (BlockPos failed : failures) assertFalse(scout.available(failed.up(200), retry + 41));
            }
        }
    }

    @Test void coolingWithoutAnyRouteAlsoKeepsMissingLocalSubstitutesPastRetry() {
        for (int now : START_TICKS) {
            var scout = new IndependentAutonomyScout();
            scout.observePosition(LOCALE, now);
            scout.coolDown(now);
            scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, now + 40);
            scout.substituteFinished(Skill.MINE_RESOURCE, Status.BLOCKED, now + 41);
            assertNull(scout.automaticSkill(Skill.CHOP_TREE, now + 80, 0, false));
            assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CHOP_TREE, now + 1200, 0, false));
            scout.coolDown(now + 1200);
            assertNull(scout.automaticSkill(Skill.CHOP_TREE, now + 1240, 0, false));
            assertEquals(now + 2400, scout.retryAt(now + 1240));
        }
    }

    @Test void shortOrVerticalMovementAndNominalExploreSuccessDoNotEraseLocalFailures() {
        var scout = exhausted(2000);
        for (BlockPos at : List.of(LOCALE.up(150), LOCALE.east(15), LOCALE.west(15), LOCALE)) {
            scout.observePosition(at, 3200);
            scout.substituteFinished(Skill.EXPLORE_WILDERNESS, Status.SUCCESS, 3200);
            assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CHOP_TREE, 3200, 0, true));
            assertFalse(scout.available(TARGET.up(200), 3200));
        }
        scout.coolDown(3200);
        assertNull(scout.automaticSkill(Skill.CHOP_TREE, 3240, 0, true));
    }

    @Test void significantHorizontalDisplacementRestoresLocalWorkWithoutClearingRouteDeferrals() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            scout.observePosition(LOCALE.south(IndependentAutonomyScout.LOCALE_RADIUS), now + 1200);
            assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.CHOP_TREE, now + 1200, 0, true));
            assertFalse(scout.available(TARGET, now + 1200), "a real escape does not make the old route valid");
            scout.coolDown(now + 1200);
            assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + 1240, 0, true));
            assertEquals(now + 2400, scout.retryAt(now + 1240));
        }
    }

    @Test void dedicatedLocaleTtlIsLongFixedAndWrapSafe() {
        assertTrue(IndependentAutonomyScout.LOCALE_FAILURE_TICKS >= 10 * IndependentAutonomyPolicy.SCOUT_RETRY_TICKS);
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            int deadline = now + 41 + IndependentAutonomyScout.LOCALE_FAILURE_TICKS;
            for (int elapsed : new int[]{1200, 2400, IndependentAutonomyScout.LOCALE_FAILURE_TICKS + 40}) {
                scout.observePosition(LOCALE, now + elapsed);
                assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CHOP_TREE, now + elapsed, 0, true));
                assertFalse(scout.available(TARGET, now + elapsed));
            }
            assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.CHOP_TREE, deadline, 0, true));
            assertTrue(scout.available(TARGET, deadline));
        }
    }

    @Test void laterDeferralCannotShortenAnExhaustedLocaleRegion() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            scout.defer(TARGET.up(20), now + 1199);
            BlockPos other = LOCALE.east(16);
            scout.routeFailed(other, now + 1200);
            assertNull(scout.automaticSkill(Skill.CHOP_TREE, now + 1240, 0, true));
            assertFalse(scout.available(TARGET, now + 3600));
            assertFalse(scout.available(other, now + 3600), "new failed disks inherit the exhausted locale hold");
        }
    }

    @Test void exhaustionExtendsOverflowDeferralWithoutEvictingAnyRegions() {
        for (int now : START_TICKS) {
            var scout = exhausted(now);
            for (int n = 0; n <= IndependentAutonomyScout.MAX_REGIONS; n++)
                scout.defer(LOCALE.east((n + 1) * 100), now + 100);
            assertEquals(IndependentAutonomyScout.MAX_REGIONS, scout.regionCount(now + 1200));
            assertFalse(scout.available(LOCALE.south(10000), now + 3600));
            assertTrue(scout.available(LOCALE.south(10000), now + 41 + IndependentAutonomyScout.LOCALE_FAILURE_TICKS));
        }
    }

    @Test void failedSectorStaysExcludedEvenWhereItsFartherEndpointIsOutsideTheDisk() {
        var scout = exhausted(2000);
        // This nearer target's disk does not contain the radius-16 south endpoint.
        scout.routeFailed(LOCALE.south(4), 3200);
        assertNull(scout.automaticSkill(Skill.CHOP_TREE, 3240, 0, true));
        var attempts = new ArrayList<BlockPos>();
        assertEquals(IndependentAutonomyScout.Selection.EXHAUSTED,
                scout.choose(LOCALE, 2, 4400, p -> {
                    attempts.add(p); return p.equals(LOCALE.south(16));
                }, p -> { fail("the still-failed south sector must not prepare"); return true; }));
        assertFalse(attempts.isEmpty());
        assertTrue(attempts.stream().noneMatch(p -> p.getX() == LOCALE.getX() && p.getZ() > LOCALE.getZ()));
    }

    @Test void rejectedOppositeRouteStillAllowsAnotherSectorAndAShortRidgeExit() {
        var scout = exhausted(2000);
        BlockPos opposite = LOCALE.south(16), shortExit = LOCALE.east(2);
        var attempts = new ArrayList<BlockPos>();
        assertEquals(IndependentAutonomyScout.Selection.FOUND,
                scout.choose(LOCALE, 6, 3200, p -> p.equals(opposite) || p.equals(shortExit), p -> {
                    attempts.add(p); return p.equals(shortExit);
                }));
        assertEquals(List.of(opposite, shortExit), attempts);
        assertFalse(scout.available(opposite, 5600), "rejected escape candidates also inherit the locale hold");
        assertFalse(scout.available(TARGET, 5600));
    }

    @Test void furtherLocalFailuresAfterSkillExpiryJoinTheSameLocaleMemory() {
        for (int now : START_TICKS) {
            var scout = new IndependentAutonomyScout();
            scout.observePosition(LOCALE, now);
            scout.coolDown(now);
            scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, now + 40);
            // An explicit skill can run after the original window; its terminal failure is still local.
            assertTrue(scout.permits(Skill.CRAFT_AND_SMELT, now + 1200));
            scout.substituteFinished(Skill.CRAFT_AND_SMELT, Status.BLOCKED, now + 1201);
            assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CRAFT_AND_SMELT, now + 1240, 0, true));
            scout.coolDown(now + 1240);
            assertEquals(Skill.MINE_RESOURCE, scout.automaticSkill(Skill.CHOP_TREE, now + 1280, 0, true));
            assertTrue(scout.permits(Skill.CHOP_TREE, now + 1280), "explicit player authority bypasses automatic suppression");
        }
    }
}
