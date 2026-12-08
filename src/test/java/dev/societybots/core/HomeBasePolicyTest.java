package dev.societybots.core;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import dev.societybots.core.HomeBasePolicy.Candidate;
import dev.societybots.core.HomeBasePolicy.Stage;

class HomeBasePolicyTest {
    @Test void rejectsClaimVillageForeignBuildUnsafeUnloadedAndReservedSites() {
        var bad = List.of(new Candidate(false,true,false,false,true,false),
                new Candidate(true,false,false,false,true,false),
                new Candidate(true,true,true,false,true,false),
                new Candidate(true,true,false,true,true,false),
                new Candidate(true,true,false,false,false,false),
                new Candidate(true,true,false,false,true,true));
        assertTrue(HomeBasePolicy.select(bad,10,Candidate::legal).isEmpty());
        var good = new Candidate(true,true,false,false,true,false);
        assertEquals(good,HomeBasePolicy.select(List.of(bad.get(0),good),10,Candidate::legal).orElseThrow());
    }
    @Test void boundedSearchStopsAndAllowsLaterRetry() {
        var calls = new AtomicInteger();
        assertTrue(HomeBasePolicy.select(List.of(1,2,3),2,p -> { calls.incrementAndGet(); return p == 3; }).isEmpty());
        assertEquals(2,calls.get());
        assertEquals(3,HomeBasePolicy.select(List.of(3),2,p -> p == 3).orElseThrow());
    }
    @Test void milestonesCannotSkipStationsFarmOrPaidSettlement() {
        assertEquals(Stage.A,HomeBasePolicy.advance(Stage.A,false,true,true));
        assertEquals(Stage.B,HomeBasePolicy.advance(Stage.A,true,true,true));
        assertEquals(Stage.B,HomeBasePolicy.advance(Stage.B,true,false,true));
        assertEquals(Stage.B,HomeBasePolicy.advance(Stage.B,false,true,true));
        assertEquals(Stage.C,HomeBasePolicy.advance(Stage.B,true,true,true));
        assertEquals(Stage.C,HomeBasePolicy.advance(Stage.C,true,true,false));
        assertEquals(Stage.C,HomeBasePolicy.advance(Stage.C,false,true,true));
        assertEquals(Stage.SETTLED,HomeBasePolicy.advance(Stage.C,true,true,true));
    }
    @Test void placementConsumesExactlyOneRealItemOnlyOnSuccessfulWorldCommit() {
        var inventory = new AtomicInteger(3);
        var writes = new AtomicInteger();
        assertTrue(HomeBasePolicy.place(inventory.get(),false,() -> { writes.incrementAndGet(); return true; },n -> inventory.addAndGet(-n)));
        assertEquals(2,inventory.get());
        assertFalse(HomeBasePolicy.place(inventory.get(),false,() -> false,n -> inventory.addAndGet(-n)));
        assertEquals(2,inventory.get());
        assertEquals(1,writes.get());
    }
    @Test void emptyAndTaggedStacksCannotPlaceAndDoNotTouchTheWorld() {
        for (int count : new int[]{-1,0,1}) {
            boolean tagged = count == 1;
            assertFalse(HomeBasePolicy.place(count,tagged,() -> fail("must not write world"),n -> fail("must not consume")));
        }
    }
}
