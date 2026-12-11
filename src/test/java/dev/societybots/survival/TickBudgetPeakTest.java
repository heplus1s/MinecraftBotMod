package dev.societybots.survival;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TickBudgetPeakTest {
    private final CellPos start=new CellPos(0,1,0);
    private final BlockSnapshot snapshot=new BlockSnapshot(Map.of());
    private final PathGateway.Request request=new PathGateway.Request(start,start,1,0);

    @Test void shortAStarBurstsBetweenProbesSurviveTickResetsWithoutSummingTicks() throws Exception {
        var budget=new TickBudget();
        assertEquals(0,budget.drainPeakNodes());
        try(var gateway=new PathGateway()) {
            for(int tick=1;tick<=20;tick++) {
                budget.begin(tick);
                int bursts=tick==3?7:tick==11?3:0;
                for(int n=0;n<bursts;n++) {
                    var plan=gateway.submit(snapshot,request,budget).get(5,TimeUnit.SECONDS);
                    assertEquals(PathGateway.Status.FOUND,plan.status());
                    assertEquals(1,plan.expansions());
                }
                assertEquals(bursts,budget.nodes());
            }
            assertEquals(0,budget.nodes(),"the probe tick itself has no expansions");
            assertEquals(7,budget.drainPeakNodes(),"retain the largest tick, not the window's sum of ten expansions");
            assertEquals(0,budget.drainPeakNodes(),"a second drain must not replay the same work");
            for(int tick=21;tick<=40;tick++) budget.begin(tick);
            assertEquals(0,budget.drainPeakNodes(),"a wholly idle probe window reports zero");
            budget.begin(41);
            assertEquals(1,gateway.submit(snapshot,request,budget).get(5,TimeUnit.SECONDS).expansions());
            budget.begin(60);
            assertEquals(1,budget.drainPeakNodes(),"the next working window must not retain the previous high peak");
        }
    }

    @Test void drainingDoesNotRefillBudgetAndRejectedNodesDoNotCreateAPeak() {
        var budget=new TickBudget();budget.begin(1);
        for(int n=0;n<TickBudget.NODES;n++) assertTrue(budget.node());
        assertFalse(budget.node());
        assertEquals(TickBudget.NODES,budget.drainPeakNodes());
        assertEquals(TickBudget.NODES,budget.nodes(),"sampling must preserve the tick's spent tokens");
        budget.begin(1);
        assertFalse(budget.node(),"re-entering the same tick must not refill the budget");
        assertEquals(0,budget.drainPeakNodes(),"rejected tokens must not revive a consumed peak");
        budget.begin(2);
        assertEquals(0,budget.nodes());
        assertTrue(budget.node());
        assertEquals(1,budget.drainPeakNodes());
    }

    @Test void additionalWorkInTheSameTickContributesToTheNextSample() {
        var budget=new TickBudget();budget.begin(1);
        assertTrue(budget.node());
        assertEquals(1,budget.drainPeakNodes());
        assertEquals(0,budget.drainPeakNodes());
        assertTrue(budget.node());
        assertEquals(2,budget.drainPeakNodes(),"new work observes the current tick's total usage");
        assertEquals(0,budget.drainPeakNodes());
    }

    @Test void parallelAStarWorkersContributeToTheSharedPeak() throws Exception {
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var futures=new ArrayList<CompletableFuture<PathGateway.Plan>>();
            for(int n=0;n<16;n++) futures.add(gateway.submit(snapshot,request,budget));
            int expansions=0;
            for(var future:futures) {
                var plan=future.get(5,TimeUnit.SECONDS);
                assertEquals(PathGateway.Status.FOUND,plan.status());
                expansions+=plan.expansions();
            }
            assertEquals(16,expansions);
            budget.begin(20);
            assertEquals(0,budget.nodes());
            assertEquals(expansions,budget.drainPeakNodes());
            assertEquals(0,budget.drainPeakNodes());
        }
    }

    @Test void scanAndActionPeaksRetainTickMaximaAndRespectActorDeduplication() {
        var budget=new TickBudget();budget.begin(1);
        assertEquals(0,budget.drainPeakScans());assertEquals(0,budget.drainPeakActions());
        for(int n=0;n<5;n++) assertTrue(budget.scan());
        var actor=new Object();
        assertTrue(budget.action(actor));assertFalse(budget.action(actor));
        assertTrue(budget.action());
        assertEquals(5,budget.drainPeakScans());assertEquals(2,budget.drainPeakActions());
        assertEquals(5,budget.scans());assertEquals(2,budget.actions());
        assertFalse(budget.action(actor));
        assertEquals(0,budget.drainPeakScans());assertEquals(0,budget.drainPeakActions());
        var otherActor=new Object();
        assertTrue(budget.scan());assertTrue(budget.action(otherActor));
        budget.begin(2);
        for(int n=0;n<3;n++) assertTrue(budget.scan());
        assertTrue(budget.action(otherActor));
        budget.begin(20);
        assertEquals(0,budget.scans());assertEquals(0,budget.actions());
        assertEquals(6,budget.drainPeakScans());assertEquals(3,budget.drainPeakActions());
        budget.begin(40);
        assertEquals(0,budget.drainPeakScans());assertEquals(0,budget.drainPeakActions());
    }
}
