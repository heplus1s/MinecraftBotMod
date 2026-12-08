package dev.societybots.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static dev.societybots.core.SurvivalSkills.Skill.*;
import static dev.societybots.core.SurvivalSkills.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalBrainTest {
    private SurvivalSkills.Result result(SurvivalSkills.Status status) {
        return new SurvivalSkills.Result(CHOP_TREE, status, status == SUCCESS ? "logs_collected" : "natural_tree", 100);
    }
    private SurvivalBrain.Snapshot state(SurvivalSkills.Result result, int timber, int resources, int hunger,
                                          boolean toolsMissing, boolean shop, int stock) {
        return new SurvivalBrain.Snapshot("none", result, timber, resources, 3, hunger, toolsMissing, shop,
                stock, false, "home_purchase_or_build", List.of("chop_tree:natural_tree"));
    }
    private SurvivalBrain.Snapshot starter() { return state(null, 0, 0, 20, true, false, 0); }

    @Test void acceptsEveryRegisteredIdAndEscapedReasonInEitherFieldOrder() {
        for (String id : SurvivalSkills.ids()) {
            var choice = SurvivalBrain.parse(" {\"reason\":\"准备\\\"工具\\\"\",\"next_skill\":\"" + id + "\"} \n").orElseThrow();
            assertEquals(id, choice.skill().id());
            assertEquals("准备\"工具\"", choice.reason());
        }
    }
    @Test void rejectsUnknownSkill() {
        assertTrue(SurvivalBrain.parse("{\"next_skill\":\"teleport\",\"reason\":\"fast\"}").isEmpty());
    }
    @Test void rejectsMalformedLooseOrAmbiguousJson() {
        for (String body : List.of("", "[]", "null", "{", "```json\n{}\n```",
                "{next_skill:'chop_tree',reason:'wood'}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\",}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"} trailing",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"} {}",
                "{\"next_skill\":\"chop_tree\"}",
                "{\"next_skill\":\"chop_tree\",\"reason\":null}",
                "{\"next_skill\":\"chop_tree\",\"reason\":123}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"\"}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"a\\nb\"}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\",\"command\":\"op\"}",
                "{\"next_skill\":\"chop_tree\",\"next_skill\":\"mine_resource\",\"reason\":\"wood\"}",
                "{\"next_skill\":\"chop_tree\",\"reason\":\"" + "x".repeat(161) + "\"}"))
            assertTrue(SurvivalBrain.parse(body).isEmpty(), body);
        assertTrue(SurvivalBrain.parse(null).isEmpty());
        assertTrue(SurvivalBrain.parse("x".repeat(1025)).isEmpty());
    }
    @Test void idleTriggerStartsAtExactlyFifteenSeconds() {
        var brain = new SurvivalBrain(25);
        assertFalse(brain.ready(324, false, false, null));
        assertTrue(brain.ready(325, false, false, null));
        assertFalse(brain.ready(325, true, false, null));
        assertFalse(brain.ready(624, false, false, null));
        assertTrue(brain.ready(625, false, false, null));
    }
    @Test void successBlockedAndMissingTriggerButRunningDoesNot() {
        for (var status : List.of(SUCCESS, BLOCKED, MISSING))
            assertTrue(new SurvivalBrain(0).ready(100, false, false, result(status)), status.name());
        assertFalse(new SurvivalBrain(0).ready(100, false, false, result(RUNNING)));
        assertFalse(new SurvivalBrain(0).ready(100, true, false, result(SUCCESS)));
    }
    @Test void terminalResultIsConsumedOnceAndFastSkillsCannotCauseTickRequestStorms() {
        var brain = new SurvivalBrain(0);
        var done = result(SUCCESS);
        assertTrue(brain.ready(100, false, false, done));
        brain.rules(100, state(done, 0, 0, 20, true, false, 0), "disabled");
        assertFalse(brain.ready(101, false, false, result(BLOCKED)));
        assertTrue(brain.ready(140, false, false, result(BLOCKED)));
        assertFalse(brain.ready(399, false, false, done));
        assertTrue(brain.ready(400, false, false, done));
    }
    @Test void oneRequestPerBotAndPreemptionDiscardsEvenAfterOrderFinished() {
        var brain = new SurvivalBrain(0);
        var ticket = brain.begin(300, null);
        assertTrue(brain.inFlight());
        assertFalse(brain.ready(1000, false, false, result(SUCCESS)));
        assertThrows(IllegalStateException.class, () -> brain.begin(1000, null));
        brain.interrupt(301); // Accepted explicit order, including orders completed between ticks.
        assertTrue(brain.complete(ticket, 320, new SurvivalBrain.Reply(
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"}", ""), starter()).isEmpty());
        assertFalse(brain.inFlight());
        assertFalse(brain.ready(600, false, false, null));
        assertTrue(brain.ready(601, false, false, null));
        var next = brain.begin(601, null);
        assertTrue(brain.complete(ticket, 602, new SurvivalBrain.Reply("", "timeout"), starter()).isEmpty());
        assertTrue(brain.inFlight());
        assertTrue(brain.complete(next, 603, new SurvivalBrain.Reply(
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"}", ""), starter()).isPresent());
    }
    @Test void orderAndSelfCareGateNewDecisionsAndDiscardFailureFallback() {
        var brain = new SurvivalBrain(0);
        var ticket = brain.begin(300, null);
        assertFalse(brain.ready(301, false, true, result(BLOCKED)));
        assertTrue(brain.complete(ticket, 302, new SurvivalBrain.Reply("", "timeout"), starter()).isEmpty());
        assertFalse(brain.ready(600, false, true, result(SUCCESS)));
        assertTrue(brain.ready(601, false, false, result(SUCCESS)));
    }
    @Test void validResponseUsesModelAndKeepsMinimumRequestInterval() {
        var brain = new SurvivalBrain(0);
        var ticket = brain.begin(300, null);
        var decision = brain.complete(ticket, 301, new SurvivalBrain.Reply(
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"}", ""), starter()).orElseThrow();
        assertEquals("model", decision.source());
        assertEquals(CHOP_TREE, decision.choice().skill());
        assertFalse(brain.modelReady(399));
        assertTrue(brain.modelReady(400));
        assertTrue(brain.diagnostic().contains("brain_source=model"));
    }
    @Test void allUnavailableOutcomesFallBackAndBackOffWhileSkillsContinue() {
        for (String failure : List.of("disabled", "unreachable_or_timeout", "http_503", "model_lane_busy", "")) {
            var brain = new SurvivalBrain(0);
            var ticket = brain.begin(300, null);
            var decision = brain.complete(ticket, 310, new SurvivalBrain.Reply("invalid", failure), starter()).orElseThrow();
            assertEquals("rules", decision.source());
            assertEquals(CRAFT_AND_SMELT, decision.choice().skill());
            assertFalse(brain.modelReady(909));
            assertTrue(brain.modelReady(910));
            assertTrue(brain.ready(350, false, false, result(MISSING)));
            assertEquals(EXPLORE_WILDERNESS, brain.rules(350,
                    state(result(MISSING), 0, 0, 20, true, false, 0), "model_cooldown").choice().skill());
            assertTrue(brain.diagnostic().contains("brain_source=rules"));
        }
    }
    @Test void repeatedFailuresIncreaseBoundedBackoffAndSuccessResetsIt() {
        var brain = new SurvivalBrain(0);
        int tick = 300;
        for (int failures = 1; failures <= 4; failures++) {
            var ticket = brain.begin(tick, null);
            brain.complete(ticket, tick, new SurvivalBrain.Reply("", "timeout"), starter());
            int delay = Math.min(3, failures) * SurvivalBrain.FAILURE_BACKOFF;
            assertFalse(brain.modelReady(tick + delay - 1));
            tick += delay;
            assertTrue(brain.modelReady(tick));
        }
        brain.complete(brain.begin(tick, null), tick, new SurvivalBrain.Reply(
                "{\"next_skill\":\"chop_tree\",\"reason\":\"wood\"}", ""), starter());
        tick += SurvivalBrain.MODEL_INTERVAL;
        brain.complete(brain.begin(tick, null), tick, new SurvivalBrain.Reply("", "timeout"), starter());
        assertTrue(brain.modelReady(tick + SurvivalBrain.FAILURE_BACKOFF));
    }
    @Test void fallbackPrioritiesUseInventoryDependenciesShopAndCareer() {
        assertEquals(FORAGE_AND_EAT, SurvivalBrain.fallback(state(null, 0, 0, 8, true, false, 0)).skill());
        assertEquals(EXPLORE_WILDERNESS, SurvivalBrain.fallback(state(result(MISSING), 0, 0, 20, true, false, 0)).skill());
        assertEquals(CRAFT_AND_SMELT, SurvivalBrain.fallback(starter()).skill());
        assertEquals(SELL_AT_SHOP, SurvivalBrain.fallback(state(null, 32, 16, 20, false, true, 4)).skill());
        assertEquals(CHOP_TREE, SurvivalBrain.fallback(state(null, 4, 16, 20, false, true, 0)).skill());
        assertEquals(MINE_RESOURCE, SurvivalBrain.fallback(state(null, 32, 0, 20, false, false, 4)).skill());
        var mined = new SurvivalSkills.Result(MINE_RESOURCE, SUCCESS, "resource_collected", 100);
        assertEquals(ADVANCE_CAREER, SurvivalBrain.fallback(state(mined, 32, 16, 20, false, false, 0)).skill());
        assertEquals(SurvivalBrain.fallback(starter()), SurvivalBrain.fallback(starter()));
    }
    @Test void snapshotContainsBoundedObservedDataAndCopiesRecentBlocks() {
        var blocks = new java.util.ArrayList<>(List.of("mine_resource:safe_wilderness"));
        var snapshot = new SurvivalBrain.Snapshot("none", result(MISSING), 2, 3, 4, 19, true, true,
                4, false, "starter_tools", blocks);
        blocks.clear();
        String json = snapshot.json();
        for (String key : List.of("currentSkill", "lastResult", "timber", "resources", "food", "hunger",
                "rememberedShop", "home", "careerStage", "recentBlocks", "natural_tree", "safe_wilderness"))
            assertTrue(json.contains(key), key);
        assertTrue(json.length() < 1024);
    }
}
