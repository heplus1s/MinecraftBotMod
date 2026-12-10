package dev.societybots.fabric;

import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.SurvivalBrain;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline Case1 y=89: fixed scout windows and persistent local substitute admission. */
class IndependentAutonomyScoutChopSpinTest {
    private static final BlockPos FAILED = new BlockPos(198, 89, 163);
    private static final int[] START_TICKS = {2000, Integer.MAX_VALUE - 50};

    @Test void coolingExploreCannotImmediatelyRepeatMissingOrBlockedChop() {
        for (int now : START_TICKS) for (Status status : List.of(Status.MISSING, Status.BLOCKED)) {
            var scout = new IndependentAutonomyScout();
            scout.routeFailed(FAILED, now);
            assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + 40, 0, true));
            scout.substituteFinished(Skill.CHOP_TREE, status, now + 41);
            assertEquals(Skill.CRAFT_AND_SMELT,
                    scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + 81, 0, true));
            assertEquals(Skill.CRAFT_AND_SMELT,
                    scout.automaticSkill(Skill.CHOP_TREE, now + 81, 0, true), "direct brain proposal must share admission");
            assertEquals(now + 1200, scout.retryAt(now + 81));
        }
    }

    @Test void exhaustedScoutPassAlsoRecordsItsLocalSubstituteFailure() {
        var scout = new IndependentAutonomyScout();
        assertEquals(IndependentAutonomyScout.Selection.EXHAUSTED,
                scout.choose(FAILED, 0, 500, p -> false, p -> { fail("no admissible endpoint"); return false; }));
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 540, 0, false));
        scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, 541);
        assertEquals(Skill.MINE_RESOURCE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 581, 0, false));
        assertEquals(Skill.MINE_RESOURCE, scout.automaticSkill(Skill.CHOP_TREE, 581, 0, false));
        assertEquals(1700, scout.retryAt(581));
    }

    @Test void actualBrainDependencyFallbackDoesNotReopenTheFailedWoodSubstitute() {
        var scout = new IndependentAutonomyScout();
        scout.routeFailed(FAILED, 1000);
        var brain = new SurvivalBrain(1000);
        var last = new SurvivalSkills.Result(Skill.CHOP_TREE, Status.MISSING, "natural_tree", 1041);
        scout.substituteFinished(last.skill(), last.status(), last.tick());
        var snapshot = new SurvivalBrain.Snapshot("none", last, 0, 0, 0, 20,
                true, false, 0, false, "starter_tools", List.of("chop_tree:natural_tree"));
        var proposed = brain.rules(1081, snapshot, "disabled").choice();
        assertEquals(Skill.EXPLORE_WILDERNESS, proposed.skill());
        assertEquals("recent_dependency_or_block", proposed.reason());
        assertEquals(Skill.CRAFT_AND_SMELT, scout.automaticSkill(proposed.skill(), 1081, 0, true));
    }

    @Test void directAutomaticLocalProposalsCannotBypassAnyRecordedFailure() {
        var scout = new IndependentAutonomyScout();
        scout.coolDown(1000);
        for (Skill skill : List.of(Skill.CHOP_TREE, Skill.CRAFT_AND_SMELT, Skill.MINE_RESOURCE, Skill.FORAGE_AND_EAT)) {
            assertEquals(skill, scout.automaticSkill(skill, 1040, 0, true));
            scout.substituteFinished(skill, Status.BLOCKED, 1041);
            assertNotEquals(skill, scout.automaticSkill(skill, 1081, 0, true), skill.id());
            assertTrue(scout.permits(skill, 1081), "explicit skill admission remains separate");
        }
        for (Skill skill : List.of(Skill.CHOP_TREE, Skill.CRAFT_AND_SMELT, Skill.MINE_RESOURCE, Skill.FORAGE_AND_EAT))
            assertNull(scout.automaticSkill(skill, 1121, 0, true));
        assertEquals(Skill.SELL_AT_SHOP, scout.automaticSkill(Skill.SELL_AT_SHOP, 1121, 0, true));
        assertEquals(Skill.ADVANCE_CAREER, scout.automaticSkill(Skill.ADVANCE_CAREER, 1121, 0, true));
    }

    @Test void eachUsableSubstituteFailsOnceThenEveryIdlePassKeepsTheSameDeadline() {
        for (int now : START_TICKS) for (Status failure : List.of(Status.MISSING, Status.BLOCKED)) {
            var scout = new IndependentAutonomyScout();
            scout.routeFailed(FAILED, now);
            int elapsed = 40;
            for (Skill expected : List.of(Skill.CHOP_TREE, Skill.CRAFT_AND_SMELT, Skill.MINE_RESOURCE)) {
                assertEquals(expected, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + elapsed, 0, true));
                scout.substituteFinished(expected, failure, now + elapsed + 1);
                elapsed += 40;
            }
            for (; elapsed < 1200; elapsed++) {
                assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + elapsed, 0, true));
                assertNull(scout.automaticSkill(Skill.CHOP_TREE, now + elapsed, 0, true));
                int deadline = scout.retryAt(now + elapsed);
                assertEquals(now + 1200, deadline, "idle must not extend the scout window");
                assertFalse(IndependentAutonomyPolicy.ready(now + elapsed, deadline));
                assertFalse(scout.available(FAILED.up(200), now + elapsed), "horizontal deferral survives substitutes");
            }
            assertEquals(Skill.EXPLORE_WILDERNESS,
                    scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + 1200, 0, true));
            assertEquals(Skill.EXPLORE_WILDERNESS, scout.automaticSkill(Skill.CHOP_TREE, now + 1200, 0, true));
            assertTrue(IndependentAutonomyPolicy.ready(now + 1200, scout.retryAt(now + 1200)));
            assertFalse(scout.available(FAILED.up(200), now + 1200), "exhaustion retains the failed disk beyond the wait");
        }
    }

    @Test void fallbackDoesNotInventCraftingWoodOrForagingWorkWhenNotNeeded() {
        var scout = new IndependentAutonomyScout();
        scout.coolDown(1000);
        assertEquals(Skill.MINE_RESOURCE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1040, 16, false));
        scout.substituteFinished(Skill.MINE_RESOURCE, Status.MISSING, 1041);
        assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1081, 16, false));
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1081, 15, false));
        scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, 1082);
        assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1122, 15, false));
        assertEquals(Skill.CRAFT_AND_SMELT, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1122, 15, true));
        scout.substituteFinished(Skill.CRAFT_AND_SMELT, Status.MISSING, 1123);
        assertNull(scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1163, 15, true));
    }

    @Test void runningSuccessAndFailuresOutsideScoutWindowDoNotSuppressNormalGameplay() {
        var scout = new IndependentAutonomyScout();
        scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, 900);
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.CHOP_TREE, 940, 0, true));
        scout.coolDown(1000);
        for (Status status : List.of(Status.RUNNING, Status.SUCCESS)) {
            scout.substituteFinished(Skill.CHOP_TREE, status, 1040);
            assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, 1080, 0, true));
        }
        scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, 2200);
        assertEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.CHOP_TREE, 2240, 0, true));
    }

    @Test void repeatedCooldownNotificationsCannotSlideTheActiveWindowOrEraseFailures() {
        for (int now : START_TICKS) {
            var scout = new IndependentAutonomyScout();
            scout.routeFailed(FAILED, now);
            scout.substituteFinished(Skill.CHOP_TREE, Status.MISSING, now + 40);
            BlockPos another = FAILED.east(100);
            scout.routeFailed(another, now + 400);
            scout.coolDown(now + 1199);
            assertEquals(now + 1200, scout.retryAt(now + 1199));
            assertNotEquals(Skill.CHOP_TREE, scout.automaticSkill(Skill.CHOP_TREE, now + 1199, 0, true));
            assertTrue(scout.permits(Skill.EXPLORE_WILDERNESS, now + 1200));
            assertTrue(scout.available(FAILED.down(100), now + 1200));
            assertFalse(scout.available(another.up(100), now + 1599), "each region still gets its entire 1200 ticks");
            assertTrue(scout.available(another.up(100), now + 1600));
            scout.coolDown(now + 1600);
            assertEquals(Skill.CRAFT_AND_SMELT, scout.automaticSkill(Skill.EXPLORE_WILDERNESS, now + 1640, 0, true));
            assertEquals(now + 2800, scout.retryAt(now + 1640));
        }
    }

    private ClassNode code() throws Exception {
        var cls = new ClassNode();
        try (var input = getClass().getResourceAsStream("/dev/societybots/fabric/IndependentAutonomy.class")) {
            new ClassReader(Objects.requireNonNull(input)).accept(cls, 0);
        }
        return cls;
    }

    private MethodNode method(String name) throws Exception {
        return code().methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }

    private int callIndex(AbstractInsnNode[] instructions, String owner, String name) {
        for (int i = 0; i < instructions.length; i++)
            if (instructions[i] instanceof MethodInsnNode c && c.owner.endsWith("/" + owner) && c.name.equals(name)) return i;
        fail("missing call " + owner + "." + name);
        return -1;
    }

    private int fieldIndex(AbstractInsnNode[] instructions, String name, int opcode) {
        for (int i = 0; i < instructions.length; i++)
            if (instructions[i] instanceof FieldInsnNode f && f.name.equals(name) && f.getOpcode() == opcode) return i;
        fail("missing field " + name);
        return -1;
    }

    @Test void productionFinishRecordsTheTerminalSkillBeforeItIsCleared() throws Exception {
        var ins = method("finishSkill").instructions.toArray();
        int record = callIndex(ins, "IndependentAutonomyScout", "substituteFinished");
        assertTrue(callIndex(ins, "IndependentAutonomyScout", "observePosition")
                < callIndex(ins, "IndependentAutonomyScout", "coolDown"));
        assertTrue(callIndex(ins, "IndependentAutonomyScout", "coolDown") < record);
        assertTrue(fieldIndex(ins, "skill", Opcodes.GETFIELD) < record);
        assertTrue(record < fieldIndex(ins, "skill", Opcodes.PUTFIELD));
        assertTrue(Arrays.stream(ins).limit(record).anyMatch(i -> i instanceof VarInsnNode v
                && v.getOpcode() == Opcodes.ALOAD && v.var == 1), "pass the actual terminal status");
    }

    @Test void productionIdleBranchReturnsBeforeRequestSkillAndPublishesTheScoutDeadline() throws Exception {
        var ins = method("applyDecision").instructions.toArray();
        int admission = callIndex(ins, "IndependentAutonomyScout", "automaticSkill");
        int request = callIndex(ins, "IndependentAutonomy", "requestSkill");
        int deadline = callIndex(ins, "IndependentAutonomyScout", "retryAt");
        assertTrue(callIndex(ins, "IndependentAutonomyScout", "observePosition") < admission);
        var guard = (JumpInsnNode) Arrays.stream(ins, admission + 1, request)
                .filter(i -> i.getOpcode() == Opcodes.IFNONNULL).findFirst().orElseThrow();
        int accepted = Arrays.asList(ins).indexOf(guard.label);
        assertTrue(admission < fieldIndex(ins, "waitingForScout", Opcodes.PUTFIELD));
        assertTrue(deadline < fieldIndex(ins, "next", Opcodes.PUTFIELD));
        assertTrue(deadline < accepted && accepted < request);
        assertTrue(Arrays.stream(ins, deadline, accepted).anyMatch(i -> i.getOpcode() == Opcodes.RETURN),
                "exhaustion must return without starting another action");
        assertTrue(Arrays.stream(ins, deadline, accepted).anyMatch(i -> i instanceof LdcInsnNode c
                && "scout_substitutes_exhausted".equals(c.cst)));
        assertFalse(Arrays.stream(ins).anyMatch(i -> i instanceof MethodInsnNode c && c.name.equals("coolDown")));
    }

    @Test void productionThinkGatesIdleBeforeBrainAndResumesRulesAtTheWrapSafeDeadline() throws Exception {
        var ins = method("think").instructions.toArray();
        int waiting = fieldIndex(ins, "waitingForScout", Opcodes.GETFIELD);
        int deadline = callIndex(ins, "IndependentAutonomyScout", "retryAt");
        int ready = callIndex(ins, "IndependentAutonomyPolicy", "ready");
        int rules = callIndex(ins, "SurvivalBrain", "rules");
        int resume = callIndex(ins, "IndependentAutonomy", "applyDecision");
        int brain = callIndex(ins, "SurvivalBrain", "ready");
        assertTrue(callIndex(ins, "IndependentAutonomyScout", "observePosition") < waiting);
        assertTrue(waiting < deadline && deadline < fieldIndex(ins, "next", Opcodes.PUTFIELD));
        assertTrue(deadline < ready && ready < rules && rules < resume && resume < brain);
        assertTrue(callIndex(ins, "IndependentAutonomy", "preempted") < rules);
        assertTrue(Arrays.stream(ins, ready, rules).anyMatch(i -> i.getOpcode() == Opcodes.RETURN),
                "no brain/model work while deadline is pending");
        assertTrue(Arrays.stream(ins, resume, brain).anyMatch(i -> i.getOpcode() == Opcodes.RETURN));
        assertFalse(Arrays.stream(ins).anyMatch(i -> i instanceof MethodInsnNode c && c.name.equals("coolDown")));
        var begin = method("beginSkill").instructions.toArray();
        int clear = fieldIndex(begin, "waitingForScout", Opcodes.PUTFIELD);
        assertEquals(Opcodes.ICONST_0, begin[clear - 1].getOpcode(), "explicit accepted skill cancels waiting");
        var tick = method("tick").instructions.toArray();
        assertTrue(callIndex(tick, "IndependentAutonomy", "preempted") < callIndex(tick, "IndependentAutonomy", "think"));
        assertTrue(callIndex(tick, "IndependentAutonomy", "campStep") < callIndex(tick, "IndependentAutonomy", "think"));
    }

    @Test void productionRouteFailureObservesItsActualLocaleBeforeDeferringTheTarget() throws Exception {
        var ins = method("fail").instructions.toArray();
        assertTrue(callIndex(ins, "IndependentAutonomyScout", "observePosition")
                < callIndex(ins, "IndependentAutonomyScout", "routeFailed"));
    }
}
