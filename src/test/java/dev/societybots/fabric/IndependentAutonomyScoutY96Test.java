package dev.societybots.fabric;

import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.Routes;
import dev.societybots.core.SurvivalBrain;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline y=96 topology and the production scout admission/selection state machine. */
class IndependentAutonomyScoutY96Test {
    private final BlockPos start = new BlockPos(199, 96, 176);
    private final List<BlockPos> siblings = List.of(new BlockPos(191, 94, 176),
            new BlockPos(191, 98, 184), new BlockPos(192, 99, 183));
    private final Set<BlockPos> surfaces = new HashSet<>();
    private Predicate<BlockPos> loaded = p -> true, permitted = p -> true;

    private void ridge(int length) {
        surfaces.add(start.west()); // 198,96,176 is supported; 197,95,176 below its west neighbor is air.
        surfaces.add(start);
        for (int n = 1; n <= length; n++) {
            surfaces.add(start.east(n));
            surfaces.add(start.south(n));
        }
        surfaces.addAll(siblings); // Solid endpoints disconnected across the west air cliff.
    }

    private WalkTerrain.Failure standing(BlockPos p) {
        return WalkTerrain.standingFailure(p, loaded, cell -> {
            assertTrue(loaded.test(cell), "unloaded world read"); return true;
        }, floor -> surfaces.contains(floor.up()));
    }
    private boolean admissible(BlockPos p) {
        return loaded.test(p) && permitted.test(p) && standing(p) == null;
    }
    private Routes.Pos pos(BlockPos p) { return new Routes.Pos(p.getX(), p.getY(), p.getZ()); }
    private Routes route(BlockPos from, Set<Routes.Pos> goals) {
        return WalkRoutes.search(from, goals, 24, loaded, this::admissible,
                (a, b) -> WalkTerrain.stepFailure(a, b, this::standing, BlockPos::getY, p -> true) == null);
    }
    private boolean prepare(BlockPos from, BlockPos to) {
        return WalkRoutes.finish(route(from, Set.of(pos(to))));
    }

    @Test void scoutDeadlineIsLongAndWrapSafeWhileOrdinaryRetryStaysOneHundredTicks() {
        assertTrue(IndependentAutonomyPolicy.SCOUT_RETRY_TICKS >= 1200);
        for (int now : new int[]{2000, Integer.MAX_VALUE - 50}) {
            int deadline = IndependentAutonomyPolicy.scoutRetryAfter(now);
            assertFalse(IndependentAutonomyPolicy.ready(now + 100, deadline));
            assertFalse(IndependentAutonomyPolicy.ready(now + 1199, deadline));
            assertTrue(IndependentAutonomyPolicy.ready(now + IndependentAutonomyPolicy.SCOUT_RETRY_TICKS, deadline));
            assertEquals(now + 100, IndependentAutonomyPolicy.retryAfter(now));
        }
    }

    @Test void everyReportedFailedGoalDefersAllSiblingHeightsUntilLongDeadline() {
        for (BlockPos failed : siblings) {
            var scout = new IndependentAutonomyScout();
            int now = 200;
            scout.defer(failed, now);
            for (BlockPos sibling : siblings) for (int elapsed : new int[]{0, 100, 1199}) {
                assertFalse(scout.available(sibling, now + elapsed), failed + " -> " + sibling);
                assertFalse(scout.available(new BlockPos(sibling.getX(), -64, sibling.getZ()), now + elapsed));
                assertFalse(scout.available(new BlockPos(sibling.getX(), 319, sibling.getZ()), now + elapsed));
            }
            for (BlockPos sibling : siblings) assertTrue(scout.available(sibling, now + 1200));
        }
    }

    @Test void sharedPassRejectsDisconnectedWestAndPreparesShortEastRidgeWithoutTryingItsSiblings() {
        ridge(4);
        assertEquals(new WalkTerrain.Failure(new BlockPos(197, 95, 176), "no_support"), standing(start.west(2)));
        assertFalse(prepare(start, siblings.get(0)));
        assertFalse(prepare(start, siblings.get(1)));
        var scout = new IndependentAutonomyScout();
        var attempts = new ArrayList<BlockPos>();
        var selected = new ArrayList<BlockPos>();
        assertEquals(IndependentAutonomyScout.Selection.FOUND, scout.choose(start, 3, 1000, this::admissible, p -> {
            attempts.add(p);
            if (!prepare(start, p)) return false;
            selected.add(p); return true;
        }));
        assertEquals(siblings.get(1), attempts.get(0));
        assertFalse(attempts.contains(siblings.get(0)), "failed region must suppress sibling preparation in this pass");
        assertEquals(List.of(start.east(4)), selected);
        assertFalse(scout.available(siblings.get(0), 1100));
        assertTrue(scout.permits(Skill.EXPLORE_WILDERNESS, 1100), "one rejected candidate need not cancel a usable pass");
    }

    @Test void regionCenteredOnGoalPreservesOppositeEastAndSouthRidgeExits() {
        ridge(16);
        for (BlockPos failed : siblings) {
            var scout = new IndependentAutonomyScout();
            scout.defer(failed, 0);
            assertTrue(scout.available(start.east(2), 100));
            assertTrue(scout.available(start.south(16), 100));
            assertTrue(prepare(start, start.east(2)));
            assertTrue(prepare(start, start.south(16)));
        }
    }

    @Test void routeChangedAfterActualRidgeBackupCannotImmediatelyReselectFromMovedOrigin() {
        ridge(4);
        var scout = new IndependentAutonomyScout();
        // Same ridge search as WorkWalk.recover; its terminal scout_route_changed reaches routeFailed.
        Routes backup = WalkRoutes.ridge(start, 1, this::admissible, this::route);
        assertNotNull(backup);
        assertEquals(pos(start.east()), backup.path().get(1).pos());
        scout.routeFailed(siblings.get(0), 2000);
        for (BlockPos moved : List.of(start.east(), start.east(2))) {
            assertTrue(prepare(start, moved));
            for (int elapsed : new int[]{100, 1199}) {
                assertEquals(IndependentAutonomyScout.Selection.COOLDOWN,
                        scout.choose(moved, 4, 2000 + elapsed, p -> {
                            fail("cooldown must precede terrain queries"); return true;
                        }, p -> { fail("must not prepare another scout"); return true; }));
                for (BlockPos sibling : siblings) assertFalse(scout.available(sibling, 2000 + elapsed));
            }
        }
        assertEquals(IndependentAutonomyScout.Selection.FOUND,
                scout.choose(start.east(2), 0, 3200, this::admissible, p -> prepare(start.east(2), p)));
    }

    @Test void allFailedPreparationsReturnExplicitExhaustionAndThenCooldown() {
        ridge(0);
        surfaces.remove(start.west());
        var scout = new IndependentAutonomyScout();
        var attempts = new ArrayList<BlockPos>();
        var selection = scout.choose(start, 3, 500, this::admissible, p -> {
            attempts.add(p); return prepare(start, p);
        });
        assertFalse(attempts.isEmpty());
        assertEquals(IndependentAutonomyScout.Selection.EXHAUSTED, selection);
        assertEquals("no_reachable_scout_route", selection.reason());
        assertEquals(IndependentAutonomyScout.Selection.COOLDOWN,
                scout.choose(start, 3, 600, p -> true, p -> { fail("no repeat pass"); return false; }));
    }

    @Test void nullOrRejectedRouteAndNoAdmissibleEndpointsBothExhaustInOnePass() {
        for (boolean endpointAvailable : List.of(false, true)) {
            var scout = new IndependentAutonomyScout();
            int[] preparations = {0};
            assertEquals(IndependentAutonomyScout.Selection.EXHAUSTED,
                    scout.choose(start, 0, 0, p -> endpointAvailable && p.equals(start.east()), p -> {
                        preparations[0]++; return false; // Production adapter returns false for null or prepareScout=false.
                    }));
            assertEquals(endpointAvailable ? 1 : 0, preparations[0]);
            if (endpointAvailable) assertFalse(scout.available(start.east().up(8), 1199));
        }
    }

    @Test void loadedAndPermissionGatesStillExcludeEastAndChooseConnectedSouth() {
        ridge(16);
        loaded = p -> p.getX() <= start.getX();
        permitted = p -> p.getX() <= start.getX();
        var scout = new IndependentAutonomyScout();
        var selected = new ArrayList<BlockPos>();
        assertEquals(IndependentAutonomyScout.Selection.FOUND, scout.choose(start, 0, 0, this::admissible, p -> {
            assertTrue(loaded.test(p)); assertTrue(permitted.test(p));
            if (!prepare(start, p)) return false;
            selected.add(p); return true;
        }));
        assertEquals(List.of(start.south(16)), selected);
    }

    @Test void missingCraftingCannotEraseCooldownAndAutomaticRulesAndModelTryLocalWood() {
        var scout = new IndependentAutonomyScout();
        scout.routeFailed(siblings.get(0), 1000);
        var missingCraft = new SurvivalSkills.Result(Skill.CRAFT_AND_SMELT, Status.MISSING, "crafting_table_or_wood", 1040);
        var snapshot = new SurvivalBrain.Snapshot("none", missingCraft, 0, 3, 2, 20,
                true, false, 0, false, "starter_tools", List.of());
        var brain = new SurvivalBrain(1000);
        Skill proposed = brain.rules(1080, snapshot, "disabled").choice().skill();
        assertEquals(Skill.EXPLORE_WILDERNESS, proposed);
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(proposed, 1080, 0, true));
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1199, 0, true));
        assertFalse(scout.permits(Skill.EXPLORE_WILDERNESS, 1100)); // Explicit requestSkill gate too.
        assertTrue(scout.permits(Skill.CHOP_TREE, 1100));
        assertEquals(Skill.CRAFT_AND_SMELT, scout.automaticSkill(proposed, 1100, 16, true));
        assertEquals(Skill.MINE_RESOURCE, scout.automaticSkill(proposed, 1100, 16, false));
        assertEquals(Skill.FORAGE_AND_EAT, scout.automaticSkill(Skill.FORAGE_AND_EAT, 1100, 0, true));
        assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(proposed, 2200, 0, true));
    }

    @Test void craftingScoutFallbackUsesSameCooldownAndExplicitExhaustionReason() {
        var scout = new IndependentAutonomyScout();
        var exhausted = scout.choose(start, 0, 1000, p -> false, p -> false);
        assertEquals("no_reachable_scout_route", exhausted.reason());
        var cooling = scout.choose(start, 0, 1040, p -> {
            fail("crafting fallback must not query terrain during cooldown"); return true;
        }, p -> true);
        assertEquals("scout_cooldown", cooling.reason());
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1080, 0, true));
    }

    @Test void regionAndSkillDeadlinesExpireAcrossIntegerWrap() {
        int now = Integer.MAX_VALUE - 50;
        var scout = new IndependentAutonomyScout();
        scout.routeFailed(siblings.get(0), now);
        for (int elapsed : new int[]{0, 100, 1199}) {
            assertFalse(scout.permits(Skill.EXPLORE_WILDERNESS, now + elapsed));
            for (BlockPos sibling : siblings) assertFalse(scout.available(sibling, now + elapsed));
        }
        assertTrue(scout.permits(Skill.EXPLORE_WILDERNESS, now + 1200));
        assertTrue(scout.available(siblings.get(0), now + 1200));
        assertEquals(0, scout.regionCount(now + 1200));
    }

    @Test void boundedCacheRetainsMoreThanFortyEightFailuresAndSaturatesWithoutEviction() {
        var scout = new IndependentAutonomyScout();
        for (int n = 0; n < IndependentAutonomyScout.MAX_REGIONS; n++) scout.defer(start.east(n * 100), 20);
        assertEquals(IndependentAutonomyScout.MAX_REGIONS, scout.regionCount(20));
        for (int n = 0; n < IndependentAutonomyScout.MAX_REGIONS; n++)
            assertFalse(scout.available(start.east(n * 100).up(8), 20));
        BlockPos overflow = start.west(1000), unrelated = start.south(1000);
        scout.defer(overflow, 30);
        assertEquals(IndependentAutonomyScout.MAX_REGIONS, scout.regionCount(120));
        assertFalse(scout.available(unrelated, 1219));
        assertFalse(scout.available(overflow, 1229), "overflow failure survives expiry of the older entries");
        assertEquals(0, scout.regionCount(1229));
        assertTrue(scout.available(overflow, 1230));
        assertTrue(scout.available(unrelated, 1230));
        scout.defer(overflow, 1230);
        assertEquals(1, scout.regionCount(1230));
    }

    @Test void boundedCacheOverflowDeadlineAlsoSurvivesTickWrap() {
        int now = Integer.MAX_VALUE - 50;
        var scout = new IndependentAutonomyScout();
        for (int n = 0; n <= IndependentAutonomyScout.MAX_REGIONS; n++) scout.defer(start.east(n * 100), now);
        assertEquals(IndependentAutonomyScout.MAX_REGIONS, scout.regionCount(now + 100));
        assertFalse(scout.available(start.south(1000), now + 1199));
        assertTrue(scout.available(start.south(1000), now + 1200));
        assertEquals(0, scout.regionCount(now + 1200));
    }

    private ClassNode code(String name) throws Exception {
        var cls = new ClassNode();
        try (var input = getClass().getResourceAsStream("/dev/societybots/fabric/" + name + ".class")) {
            new ClassReader(Objects.requireNonNull(input)).accept(cls, 0);
        }
        return cls;
    }
    private MethodNode method(ClassNode cls, String name) {
        return cls.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }
    private boolean calls(MethodNode method, String owner, String name) {
        return Arrays.stream(method.instructions.toArray()).anyMatch(i -> i instanceof MethodInsnNode c
                && c.owner.endsWith("/" + owner) && c.name.equals(name));
    }
    private boolean callbackCalls(MethodNode method, ClassNode cls, String owner, String name) {
        return Arrays.stream(method.instructions.toArray()).anyMatch(i -> i instanceof InvokeDynamicInsnNode d
                && Arrays.stream(d.bsmArgs).anyMatch(a -> a instanceof Handle h
                        && cls.methods.stream().anyMatch(m -> m.name.equals(h.getName()) && calls(m, owner, name))));
    }

    @Test void productionWiresAllScoutFailuresAndBothSkillEntrypointsToSharedPolicy() throws Exception {
        var autonomy = code("IndependentAutonomy");
        assertTrue(calls(method(autonomy, "requestSkill"), "IndependentAutonomyScout", "permits"));
        assertTrue(calls(method(autonomy, "applyDecision"), "IndependentAutonomyScout", "automaticSkill"));
        assertTrue(calls(method(autonomy, "applyDecision"), "IndependentAutonomy", "requestSkill"));
        assertTrue(calls(method(autonomy, "fail"), "IndependentAutonomyScout", "routeFailed"));
        assertTrue(calls(method(autonomy, "fail"), "IndependentAutonomy", "defer"), "non-scout retry preserved");
        assertTrue(calls(method(autonomy, "finishSkill"), "IndependentAutonomyScout", "coolDown"));
        assertTrue(calls(method(autonomy, "chooseScout"), "IndependentAutonomyScout", "choose"));
        assertTrue(callbackCalls(method(autonomy, "chooseScout"), autonomy, "IndependentAutonomy", "prepareScout"));
        assertTrue(calls(method(autonomy, "prepareScout"), "SurvivalWalk", "toExactPoint"));
        assertTrue(callbackCalls(method(autonomy, "prepareScout"), autonomy, "SurvivalWalk", "restrict"));
        assertTrue(calls(method(autonomy, "prepareScout"), "SurvivalWalk", "prepareScout"));
        assertTrue(calls(method(autonomy, "prepareScout"), "SurvivalWalk", "stop"));
        assertTrue(calls(method(autonomy, "stage0"), "IndependentAutonomy", "chooseScout"));
        assertTrue(calls(method(autonomy, "plan"), "IndependentAutonomyScout$Selection", "reason"), "exhaustion reaches terminal skill result");
        assertTrue(calls(method(autonomy, "plan"), "IndependentAutonomy", "finishSkill"));
        var advance = method(autonomy, "advance");
        assertTrue(calls(advance, "SurvivalWalk", "tick"));
        assertTrue(calls(advance, "IndependentAutonomy", "fail"), "all BLOCKED route reasons take the scout failure gate");
    }
}
