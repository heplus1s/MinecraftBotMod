package dev.societybots.survival;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PathGatewayQueueDepthTest {
    private final CellPos start=new CellPos(0,1,0);
    private final BlockSnapshot snapshot=new BlockSnapshot(Map.of());
    private final PathGateway.Request request=new PathGateway.Request(start,start,1,0);

    private static void awaitDepth(PathGateway gateway,int expected) throws InterruptedException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(gateway.queueDepth()!=expected && System.nanoTime()<deadline) TimeUnit.MILLISECONDS.sleep(1);
        assertEquals(expected,gateway.queueDepth());
    }

    @Test void runningSearchCountsWhenThereIsNoWaitingBacklog() throws Exception {
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            CompletableFuture<PathGateway.Plan> future;
            // Hold the real expansion-token monitor so the first worker stays inside A*.
            // ThreadPoolExecutor gives this first task directly to a core worker, without queuing.
            synchronized(budget) {
                future=gateway.submit(snapshot,request,budget);
                awaitDepth(gateway,1);
                assertFalse(future.isDone());
                assertEquals(1,gateway.drainPeakQueueDepth());
                assertEquals(1,gateway.drainPeakQueueDepth(),"ongoing work counts again after a drain");
            }
            assertEquals(1,future.get(5,TimeUnit.SECONDS).expansions());
            awaitDepth(gateway,0);
            assertEquals(1,gateway.drainPeakQueueDepth(),"work continuing after a drain belongs to the next interval");
            assertEquals(0,gateway.drainPeakQueueDepth());
        }
    }

    @Test void completedBurstsSurviveUntilSampleThenResetInsteadOfAccumulating() throws Exception {
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            assertEquals(0,gateway.drainPeakQueueDepth());
            for(int n=0;n<20;n++) {
                var plan=gateway.submit(snapshot,request,budget).get(5,TimeUnit.SECONDS);
                assertEquals(PathGateway.Status.FOUND,plan.status());
                awaitDepth(gateway,0);
            }
            assertEquals(20,budget.nodes(),"bursts must perform real A* expansions");
            assertEquals(1,gateway.drainPeakQueueDepth(),"report peak concurrency, not a submission total");
            assertEquals(0,gateway.drainPeakQueueDepth(),"idle samples must not retain an old peak");
        }
    }

    @Test void queuedAndRunningWorkContributeToPeakEvenAfterBothFinish() throws Exception {
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var futures=new ArrayList<CompletableFuture<PathGateway.Plan>>();
            synchronized(budget) {
                // The production pool has at most four workers, so eight held searches also queue.
                for(int n=0;n<8;n++) futures.add(gateway.submit(snapshot,request,budget));
                awaitDepth(gateway,8);
                assertTrue(futures.stream().noneMatch(CompletableFuture::isDone));
            }
            for(var future:futures) assertEquals(1,future.get(5,TimeUnit.SECONDS).expansions());
            awaitDepth(gateway,0);
            assertEquals(8,budget.nodes());
            assertEquals(8,gateway.drainPeakQueueDepth());
            assertEquals(0,gateway.drainPeakQueueDepth());
        }
    }
}
