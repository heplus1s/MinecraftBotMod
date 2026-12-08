package dev.societybots.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MovementWatchdogTest {
    @Test void repeatedlyJumpingAgainstAWallDoesNotHideAStall() {
        var watch = new MovementWatchdog<String>();
        for (int tick = 0; tick < 200; tick++)
            assertFalse(watch.stalled(tick, 0.1, 64 + tick % 2 * 1.2, 0.1));
        assertTrue(watch.stalled(200, 0.1, 64, 0.1));
    }
    @Test void stationaryForTenSecondsTriggersDespiteSmallJitter() {
        var watch = new MovementWatchdog<String>();
        assertFalse(watch.stalled(100, 0, 64, 0));
        assertFalse(watch.stalled(299, 0.1, 64.1, -0.1));
        assertTrue(watch.stalled(300, 0.1, 64, 0));
    }
    @Test void meaningfulDisplacementAndExplicitRecoveryResetTheTimer() {
        var watch = new MovementWatchdog<String>();
        watch.stalled(0, 0, 0, 0);
        assertFalse(watch.stalled(199, 0.6, 0, 0));
        assertFalse(watch.stalled(398, 0.6, 0, 0));
        assertTrue(watch.stalled(399, 0.6, 0, 0));
        watch.progress(399, 0.6, 0, 0);
        assertFalse(watch.stalled(400, 0.6, 0, 0));
    }
    @Test void twoFailuresOfSameTargetTriggerAndNewTargetStartsItsOwnCount() {
        var watch = new MovementWatchdog<String>();
        assertFalse(watch.failed("ore"));
        assertTrue(watch.failed("ore"));
        assertFalse(watch.failed("wood"));
        assertTrue(watch.failed("wood"));
        watch.clear();
        assertFalse(watch.failed("wood"));
    }
    @Test void targetChangesDoNotResetStationaryTimeAndClockRollbackRestartsIt() {
        var watch = new MovementWatchdog<String>();
        watch.stalled(100, 0, 0, 0);
        watch.failed("a"); watch.failed("b");
        assertTrue(watch.stalled(300, 0, 0, 0));
        assertFalse(watch.stalled(50, 0, 0, 0));
        assertTrue(watch.stalled(250, 0, 0, 0));
    }
}
