package dev.societybots.core;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlannerModelLanesTest {
    private static void assertOffServerThread(Thread serverThread) {
        assertNotSame(serverThread, Thread.currentThread(), "planner invoked on server thread");
        assertEquals("societybots-planner", Thread.currentThread().getName());
    }
    @Test void plannerSubmissionReturnsWhileSupplierIsBlockedOnWorker() throws Exception {
        var lanes = new ModelLanes(1, 2, 2000);
        var serverThread = Thread.currentThread();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var transport = new CompletableFuture<String>();
        var output = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.PLANNER, () -> {
            assertOffServerThread(serverThread);
            entered.countDown();
            try { assertTrue(release.await(2, TimeUnit.SECONDS)); }
            catch (InterruptedException error) { throw new AssertionError(error); }
            return transport;
        }).orElseThrow();
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            assertFalse(output.isDone());
            var fast = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL,
                    () -> CompletableFuture.completedFuture("fast")).orElseThrow();
            assertFalse(fast.isDone(), "worker supplier still occupies the shared slot");
            release.countDown();
            transport.complete("planner");
            assertEquals("planner", output.get(1, TimeUnit.SECONDS));
            assertEquals("fast", fast.get(1, TimeUnit.SECONDS));
        } finally { release.countDown(); transport.complete("cleanup"); }
    }
    @Test void fastAndPlannerShareConcurrencyQueueCapacityAndPerActorAdmission() throws Exception {
        var lanes = new ModelLanes(2, 2, 2000);
        var first = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var actor = UUID.randomUUID();
        java.util.function.Function<CompletableFuture<String>, CompletableFuture<String>> counted = future -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            return future.whenComplete((result, error) -> active.decrementAndGet());
        };
        var fast = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL, () -> counted.apply(first)).orElseThrow();
        var planner = lanes.submit(actor, ModelLanes.Lane.PLANNER, () -> {
            var future = counted.apply(second); entered.countDown(); return future;
        }).orElseThrow();
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            assertTrue(lanes.submit(actor, ModelLanes.Lane.PLANNER, () -> second).isEmpty());
            var queuedFast = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.LANGUAGE,
                    () -> counted.apply(CompletableFuture.completedFuture("queued-fast"))).orElseThrow();
            var queuedPlanner = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.PLANNER,
                    () -> counted.apply(CompletableFuture.completedFuture("queued-planner"))).orElseThrow();
            assertTrue(lanes.submit(UUID.randomUUID(), ModelLanes.Lane.PLANNER, () -> second).isEmpty());
            assertFalse(queuedFast.isDone());
            assertFalse(queuedPlanner.isDone());
            first.complete("fast");
            for (var pending : List.of(fast, queuedFast, queuedPlanner)) pending.get(1, TimeUnit.SECONDS);
            assertEquals(2, peak.get());
            second.complete("planner");
            assertEquals("planner", planner.get(1, TimeUnit.SECONDS));
            assertEquals(0, active.get());
        } finally { first.complete("cleanup"); second.complete("cleanup"); }
    }
    @Test void queuedPlannerExpiresWithoutInvokingSupplier() throws Exception {
        var lanes = new ModelLanes(1, 1, 30);
        var running = new CompletableFuture<String>();
        lanes.submit(UUID.randomUUID(), ModelLanes.Lane.ACTION, () -> running).orElseThrow();
        var invoked = new AtomicBoolean();
        var queued = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.PLANNER, () -> {
            invoked.set(true); return CompletableFuture.completedFuture("bad");
        }).orElseThrow();
        try {
            var error = assertThrows(ExecutionException.class, () -> queued.get(1, TimeUnit.SECONDS));
            assertInstanceOf(TimeoutException.class, error.getCause());
            assertFalse(invoked.get());
        } finally { running.complete("done"); }
        assertFalse(invoked.get());
    }
    @Test void plannerCancellationCancelsActiveTransportAndAllowsNextFastRequest() throws Exception {
        var lanes = new ModelLanes(1, 1, 2000);
        var actor = UUID.randomUUID();
        var transport = new CompletableFuture<String>();
        var entered = new CountDownLatch(1);
        var planner = lanes.submit(actor, ModelLanes.Lane.PLANNER, () -> {
            entered.countDown(); return transport;
        }).orElseThrow();
        assertTrue(entered.await(1, TimeUnit.SECONDS));
        lanes.cancel(actor, ModelLanes.Lane.PLANNER);
        assertThrows(CancellationException.class, () -> planner.get(1, TimeUnit.SECONDS));
        assertTrue(transport.isCancelled());
        assertEquals("fast", lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL,
                () -> CompletableFuture.completedFuture("fast")).orElseThrow().get(1, TimeUnit.SECONDS));
    }
    @Test void supplierFailureReleasesPlannerCapacity() throws Exception {
        var lanes = new ModelLanes(1, 1, 2000);
        var failed = lanes.submit(UUID.randomUUID(), ModelLanes.Lane.PLANNER, () -> {
            throw new IllegalStateException("unreachable");
        }).orElseThrow();
        var error = assertThrows(ExecutionException.class, () -> failed.get(1, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, error.getCause());
        assertEquals("rules", lanes.submit(UUID.randomUUID(), ModelLanes.Lane.SURVIVAL,
                () -> CompletableFuture.completedFuture("rules")).orElseThrow().get(1, TimeUnit.SECONDS));
    }
}
