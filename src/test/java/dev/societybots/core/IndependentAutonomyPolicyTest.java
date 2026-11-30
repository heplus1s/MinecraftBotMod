package dev.societybots.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IndependentAutonomyPolicyTest {
    @Test void switchesFromFailedTimberToWorkableOreInSamePass() {
        var attempts = new ArrayList<String>();
        assertTrue(IndependentAutonomyPolicy.choose(true, () -> { attempts.add("wood"); return false; },
                true, () -> { attempts.add("ore"); return true; },
                () -> { fail("Do not fall back after an actionable job is found"); return false; }));
        assertEquals(List.of("wood", "ore"), attempts);
    }

    @Test void fallsBackToScoutWhenWoodIsBlockedAndThereIsNoPickaxe() {
        assertTrue(IndependentAutonomyPolicy.choose(true, () -> false, false,
                () -> { fail("Must not start mining without the tool"); return true; }, () -> true));
    }

    @Test void cannotQueryPermissionOrGroundInAnUnloadedChunk() {
        assertFalse(IndependentAutonomyPolicy.mayTraverse(false,
                () -> { fail("Unloaded claim queries are not allowed"); return true; },
                () -> { fail("Unloaded terrain reads are not allowed"); return true; }));
        assertFalse(IndependentAutonomyPolicy.mayTraverse(true, () -> false,
                () -> { fail("Do not inspect a denied plot"); return true; }));
        assertFalse(IndependentAutonomyPolicy.mayTraverse(true, () -> true, () -> false));
    }

    @Test void cooldownExpiresEvenAcrossTickCounterWrap() {
        int start = Integer.MAX_VALUE - 50;
        int deadline = IndependentAutonomyPolicy.retryAfter(start);
        assertFalse(IndependentAutonomyPolicy.ready(start + 99, deadline));
        assertTrue(IndependentAutonomyPolicy.ready(start + 100, deadline));
    }

    @Test void purchaseKeepsBothCurrentAndNewPayrollReserve() {
        var reserve = BigDecimal.valueOf(10);
        assertFalse(IndependentAutonomyPolicy.canRecruit(BigDecimal.valueOf(22), reserve, 2));
        assertTrue(IndependentAutonomyPolicy.canRecruit(new BigDecimal("22.01"), reserve, 2));
        assertFalse(IndependentAutonomyPolicy.canRecruit(null, reserve, 2));
        assertFalse(IndependentAutonomyPolicy.canRecruit(BigDecimal.valueOf(100), reserve, 0));
    }
}
