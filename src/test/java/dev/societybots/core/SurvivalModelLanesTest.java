package dev.societybots.core;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalModelLanesTest {
    @Test void explicitPreemptionCancelsTransportAndImmediatelyReleasesCapacity() {
        var lanes = new ModelLanes(1, 4, 2000);
        var bot = UUID.randomUUID();
        var transport = new CompletableFuture<String>();
        var survival = lanes.submit(bot, ModelLanes.Lane.SURVIVAL, () -> transport).orElseThrow();
        lanes.cancel(bot, ModelLanes.Lane.SURVIVAL);
        assertTrue(transport.isCancelled());
        assertTrue(survival.isCompletedExceptionally());
        assertEquals("explicit", lanes.submit(bot, ModelLanes.Lane.ACTION,
                () -> CompletableFuture.completedFuture("explicit")).orElseThrow().join());
    }
    @Test void queuedSurvivalCancellationNeverLaunchesHttpAndDoesNotCancelExplicitAction() {
        var lanes = new ModelLanes(1, 4, 2000);
        var bot = UUID.randomUUID();
        var action = new CompletableFuture<String>();
        var output = lanes.submit(bot, ModelLanes.Lane.ACTION, () -> action).orElseThrow();
        var launched = new AtomicBoolean();
        var survival = lanes.submit(bot, ModelLanes.Lane.SURVIVAL, () -> {
            launched.set(true); return CompletableFuture.completedFuture("survival");
        }).orElseThrow();
        lanes.cancel(bot, ModelLanes.Lane.SURVIVAL);
        assertFalse(launched.get());
        assertTrue(survival.isCancelled());
        assertFalse(action.isCancelled());
        action.complete("explicit");
        assertEquals("explicit", output.join());
        assertFalse(launched.get());
    }
    @Test void queuedExplicitActionGoesBeforeWaitingSurvivalRequests() {
        var lanes = new ModelLanes(1, 4, 2000);
        var first = new CompletableFuture<String>();
        lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL, () -> first);
        var order = new java.util.ArrayList<String>();
        var survival = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL, () -> {
            order.add("survival"); return CompletableFuture.completedFuture("s");
        }).orElseThrow();
        var explicit = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.LANGUAGE, () -> {
            order.add("explicit"); return CompletableFuture.completedFuture("e");
        }).orElseThrow();
        first.complete("first");
        assertEquals("e", explicit.join());
        assertEquals("s", survival.join());
        assertEquals(java.util.List.of("explicit", "survival"), order);
    }
    @Test void explicitActionDisplacesFullSurvivalQueueAndPreemptsRunningSurvival() {
        var lanes = new ModelLanes(1, 1, 2000);
        var transport = new CompletableFuture<String>();
        lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL, () -> transport);
        var queued = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL,
                () -> CompletableFuture.completedFuture("survival")).orElseThrow();
        var action = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.ACTION,
                () -> CompletableFuture.completedFuture("explicit")).orElseThrow();
        assertEquals("explicit", action.join());
        assertTrue(transport.isCancelled());
        assertTrue(queued.isCompletedExceptionally());
    }
    @Test void oneSurvivalLanePerBotStillSharesTheGlobalCapacityBound() {
        var lanes = new ModelLanes(1, 1, 2000);
        var bot = UUID.randomUUID();
        var running = new CompletableFuture<String>();
        lanes.submit(bot, ModelLanes.Lane.SURVIVAL, () -> running).orElseThrow();
        assertTrue(lanes.submit(bot, ModelLanes.Lane.SURVIVAL, () -> running).isEmpty());
        var queued = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL,
                () -> CompletableFuture.completedFuture("queued")).orElseThrow();
        assertTrue(lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL, () -> running).isEmpty());
        running.complete("first");
        assertEquals("queued", queued.join());
    }
}
