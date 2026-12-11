package dev.societybots.core;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DualModelTest {
    private static LocalModel enabled() { return LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1")); }
    @Test void optInDefaultsKeepDistinctBudgetsAndDisableFastThinking() {
        var model = enabled();
        assertEquals(new LocalModel.Settings("qwen3:30b-a3b", 6000, 8192, false), model.fastModel());
        assertEquals(new LocalModel.Settings("qwen3.8:27b", 45000, 16384, true), model.plannerModel());
        assertFalse(LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA_FAST_MODEL", "custom:1")).plan());
        assertFalse(LocalModel.disabled().chat());
    }
    @Test void environmentOverridesAndLegacyTagAreLaneScoped() {
        var model = LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1", "SOCIETYBOTS_OLLAMA_MODEL", "legacy:3b",
                "SOCIETYBOTS_OLLAMA_PLANNER_MODEL", "planner:27b", "SOCIETYBOTS_OLLAMA_FAST_TIMEOUT_MS", "700",
                "SOCIETYBOTS_OLLAMA_PLANNER_TIMEOUT_MS", "1900", "SOCIETYBOTS_OLLAMA_FAST_NUM_CTX", "4000",
                "SOCIETYBOTS_OLLAMA_PLANNER_NUM_CTX", "12000", "SOCIETYBOTS_OLLAMA_PLANNER_THINK", "0"));
        assertEquals(new LocalModel.Settings("legacy:3b", 700, 4000, false), model.fastModel());
        assertEquals(new LocalModel.Settings("planner:27b", 1900, 12000, false), model.plannerModel());
        var preferred = LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1", "SOCIETYBOTS_OLLAMA_MODEL", "legacy:3b",
                "SOCIETYBOTS_OLLAMA_FAST_MODEL", "fast:30b"));
        assertEquals("fast:30b", preferred.tag());
        assertEquals("qwen3.8:27b", preferred.plannerModel().tag());
    }
    @Test void rejectsUnsafeModelTagsAndInvalidResourceSettings() {
        for (String lane : List.of("FAST", "PLANNER")) {
            for (String tag : List.of("", "https://host/model", "dir/model", "model:cloud", "x;cmd", "a b"))
                assertThrows(IllegalArgumentException.class, () -> LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1",
                        "SOCIETYBOTS_OLLAMA_" + lane + "_MODEL", tag)), tag);
            for (String suffix : List.of("TIMEOUT_MS", "NUM_CTX"))
                for (String raw : List.of("", "0", "-1", "1.5", "999999", " 8192", "999999999999"))
                    assertThrows(IllegalArgumentException.class, () -> LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1",
                            "SOCIETYBOTS_OLLAMA_" + lane + "_" + suffix, raw)), raw);
        }
        assertThrows(IllegalArgumentException.class, () -> LocalModel.from(Map.of("SOCIETYBOTS_OLLAMA", "1",
                "SOCIETYBOTS_OLLAMA_PLANNER_THINK", "true")));
    }
    @Test void wireBodiesUseTheirOwnContextAndThinkingFlag() {
        for (var brain : LocalModel.Brain.values()) {
            var model = enabled();
            var body = model.request(brain, 128);
            var settings = model.settings(brain);
            assertEquals(settings.tag(), body.get("model").getAsString());
            assertEquals(settings.think(), body.get("think").getAsBoolean());
            assertEquals(settings.numCtx(), body.getAsJsonObject("options").get("num_ctx").getAsInt());
            assertFalse(body.get("stream").getAsBoolean());
            assertEquals(settings.timeoutMs(), settings.timeout().toMillis());
        }
    }
    @Test void plannerGoalProtocolRejectsMicroActionsExtraFieldsCommandsAndUrls() {
        for (String goal : List.of("MINE", "UNLOAD", "STOP"))
            assertEquals(goal, LocalModel.proposal("{\"goal\":\"" + goal + "\"}").orElseThrow().name());
        for (String raw : List.of("{\"goal\":\"DIG\"}", "{\"goal\":\"SurvivalWalk\"}",
                "{\"goal\":\"MINE\",\"path\":[[1,2,3]]}", "{\"goal\":\"MINE\",\"place\":\"stone\"}",
                "{\"goal\":\"MINE\",\"motor\":\"forward\"}", "{\"goal\":\"STOP\",\"rcon\":\"op\"}",
                "{\"goal\":\"MINE\",\"url\":\"https://host\"}", "{\"goal\":\"/tp @s 0 0 0\"}"))
            assertTrue(LocalModel.proposal(raw).isEmpty(), raw);
        assertFalse(LocalModel.goalSchema().get("additionalProperties").getAsBoolean());
        var current = new PlanGate.Observation(1, false, true, false);
        var ticket = new PlanGate.Ticket(current, 10, 50);
        assertTrue(ticket.accept(LocalModel.proposal("{\"goal\":\"MINE\"}").orElseThrow().name(), current, 11).isEmpty());
        assertTrue(ticket.accept("STOP", current, 60).isEmpty());
        assertEquals(PlanGate.Goal.STOP, current.fallback());
    }
    @Test void fastSurvivalRejectsMotorPayloadsAndPollNeverWaits() {
        var state = new SurvivalBrain.Snapshot("none", null, 0, 0, 0, 20, true, false, 0,
                false, "starter", List.of());
        for (String extra : List.of("path", "motor", "dig", "place", "command", "url", "rcon")) {
            var brain = new SurvivalBrain(0);
            var ticket = brain.begin(300, null);
            var reply = new CompletableFuture<SurvivalBrain.Reply>();
            assertTrue(brain.poll(ticket, 301, reply, state).isEmpty());
            assertTrue(brain.inFlight());
            reply.complete(new SurvivalBrain.Reply("{\"next_skill\":\"chop_tree\",\"reason\":\"wood\",\"" + extra + "\":\"bad\"}", ""));
            var choice = brain.poll(ticket, 302, reply, state).orElseThrow();
            assertEquals("rules", choice.source());
            assertEquals(SurvivalBrain.fallback(state), choice.choice());
        }
        for (String reason : List.of("https://host", "/tp @s 0 0 0", "rcon op", "SurvivalWalk motor"))
            assertTrue(SurvivalBrain.parse("{\"next_skill\":\"chop_tree\",\"reason\":\"" + reason + "\"}").isEmpty());
    }
    @Test void exceptionalTimedOutBusyAndInvalidRepliesDegradeWithoutModelChoice() {
        var state = new SurvivalBrain.Snapshot("none", null, 0, 0, 0, 20, true, false, 0, false, "starter", List.of());
        for (String failure : List.of("unreachable_or_timeout", "model_lane_busy", "")) {
            var brain = new SurvivalBrain(0);
            var ticket = brain.begin(300, null);
            var decision = brain.poll(ticket, 301, CompletableFuture.completedFuture(new SurvivalBrain.Reply("bad", failure)), state).orElseThrow();
            assertEquals("rules", decision.source());
            assertEquals(SurvivalBrain.fallback(state), decision.choice());
        }
        var brain = new SurvivalBrain(0);
        var decision = brain.poll(brain.begin(300, null), 301,
                CompletableFuture.failedFuture(new TimeoutException()), state).orElseThrow();
        assertEquals("rules", decision.source());
        assertFalse(brain.inFlight());
    }
    @Test void chatOnlyAcceptsInertIntentEnums() {
        assertEquals("你好啊。", QuickChat.line("{\"intent\":\"GREET\"}").orElseThrow());
        assertTrue(QuickChat.line("{\"intent\":\"SILENT\"}").isEmpty());
        for (String raw : List.of("{\"line\":\"/op\"}", "{\"intent\":\"DIG\"}",
                "{\"intent\":\"GREET\",\"motor\":\"forward\"}", "{\"intent\":\"https://host\"}"))
            assertTrue(QuickChat.line(raw).isEmpty());
    }
}
