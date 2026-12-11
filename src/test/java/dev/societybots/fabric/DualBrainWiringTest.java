package dev.societybots.fabric;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Inspect the actual Fabric adapter without creating a Minecraft server or loading model weights. */
class DualBrainWiringTest {
    private List<AbstractInsnNode> instructions(String type, String method) throws Exception {
        var node = new ClassNode();
        try (var input = getClass().getResourceAsStream("/dev/societybots/" + type + ".class")) {
            assertNotNull(input); new ClassReader(input).accept(node, 0);
        }
        return node.methods.stream().filter(m -> m.name.equals(method) || m.name.startsWith("lambda$" + method + "$"))
                .flatMap(m -> Arrays.stream(m.instructions.toArray())).toList();
    }
    private List<String> calls(String type, String method) throws Exception {
        return instructions(type, method).stream().filter(i -> i instanceof MethodInsnNode)
                .map(i -> ((MethodInsnNode)i).name).toList();
    }
    @Test void plannerUsesExplicitPlannerSettingsAndLaneWithTickOnlyValidation() throws Exception {
        var fields = instructions("fabric/SocietyBotsMod", "plan").stream().filter(i -> i instanceof FieldInsnNode)
                .map(i -> (FieldInsnNode)i).toList();
        assertTrue(fields.stream().anyMatch(f -> f.owner.endsWith("LocalModel$Brain") && f.name.equals("PLANNER")));
        assertTrue(fields.stream().anyMatch(f -> f.owner.endsWith("ModelLanes$Lane") && f.name.equals("PLANNER")));
        assertTrue(calls("fabric/SocietyBotsMod", "plan").containsAll(List.of("request", "goalSchema", "submit", "call")));
        var polls = calls("fabric/SocietyBotsMod", "pollPlans");
        assertTrue(polls.containsAll(List.of("isDone", "completed", "deliver", "fallback", "getPlayer", "canConfigure", "getBlockPos")));
        assertTrue(calls("fabric/PlanFeedback", "completed").containsAll(List.of("getNow", "proposal", "accept")));
        assertFalse(instructions("fabric/PlanFeedback", "completed").stream().filter(i -> i instanceof MethodInsnNode)
                .map(i -> (MethodInsnNode)i).anyMatch(c -> Set.of("join", "send", "sleep").contains(c.name)
                        || c.name.equals("get") && c.owner.startsWith("java/util/concurrent/")));
        for (String method : List.of("plan", "pollPlans"))
            assertFalse(instructions("fabric/SocietyBotsMod", method).stream().filter(i -> i instanceof MethodInsnNode)
                    .map(i -> (MethodInsnNode)i).anyMatch(c -> Set.of("join", "send", "sleep").contains(c.name)
                            || c.name.equals("get") && c.owner.startsWith("java/util/concurrent/")));
    }
    @Test void fastRequestsUseFastSettingsAndSurvivalCompletionIsPolledFromTick() throws Exception {
        assertTrue(instructions("fabric/SocietyBotsMod", "request").stream().filter(i -> i instanceof FieldInsnNode)
                .map(i -> (FieldInsnNode)i).anyMatch(f -> f.owner.endsWith("LocalModel$Brain") && f.name.equals("FAST")));
        assertTrue(calls("fabric/IndependentAutonomy", "tick").contains("pollDecision"));
        assertTrue(calls("fabric/IndependentAutonomy", "pollDecision").containsAll(List.of("isDone", "poll", "preempted", "ordinaryStamp")));
        assertFalse(calls("fabric/IndependentAutonomy", "think").contains("whenComplete"));
        var transport = calls("fabric/SocietyBotsMod", "call");
        assertTrue(transport.containsAll(List.of("settings", "timeout", "timeoutMs", "sendAsync", "orTimeout", "cancel")));
    }
    @Test void deterministicWorkRepliesKeepDeferredDeliveryAndCallerAuthorityChecks() throws Exception {
        var local = calls("fabric/SocietyBotsMod", "requestConfirmedWorkStep");
        assertTrue(local.containsAll(List.of("findFirst", "completedFuture", "thenAcceptAsync")));
        for (String type : List.of("ConstructionWork", "MilitaryWork", "ProfessionActions", "WorkAssignments")) {
            // Include all methods: the existing execution gates can be factored into helpers.
            var node = new ClassNode();
            try (var input = getClass().getResourceAsStream("/dev/societybots/fabric/" + type + ".class")) {
                assertNotNull(input); new ClassReader(input).accept(node, 0);
            }
            var invoked = node.methods.stream().flatMap(m -> Arrays.stream(m.instructions.toArray()))
                    .filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i).map(i -> i.name).toList();
            assertTrue(invoked.containsAll(List.of("requestConfirmedWorkStep", "execute")), type);
            assertTrue(invoked.contains("authorized") || invoked.contains("authority") || invoked.contains("refreshAuthority"), type);
        }
    }
    @Test void microAndSpatialHooksCannotSubmitEitherModelAndChatUsesIntentSchema() throws Exception {
        for (String method : List.of("requestWorkDecision", "requestConfirmedWorkStep", "requestBlueprint")) {
            assertFalse(calls("fabric/SocietyBotsMod", method).stream().anyMatch(Set.of("request", "submit", "call")::contains), method);
        }
        for (String method : List.of("reply", "requestDialogueLine", "offerPublicReply")) {
            assertTrue(calls("fabric/SocietyBotsMod", method).contains("schema"), method);
        }
        // World, inventory and financial execution is absent from both model transports and planner polling.
        for (String method : List.of("call", "requestSurvivalDecision", "pollPlans"))
            assertFalse(calls("fabric/SocietyBotsMod", method).stream()
                    .anyMatch(Set.of("tryBreakBlock", "setBlockState", "decrement", "transfer", "authenticated", "teleport")::contains));
    }
}
