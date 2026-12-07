package dev.societybots.core;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HarvestPickupLedgerTest {
    private static final UUID BOT = new UUID(0, 1);
    private static final UUID OTHER = new UUID(0, 2);
    private static final UUID FIRST = new UUID(0, 3);
    private static final UUID SECOND = new UUID(0, 4);

    private HarvestPickupLedger<String> ledger() {
        return new HarvestPickupLedger<>(BOT, 1024, 6000);
    }

    @Test void lateVanillaPickupSurvivesRestWindowAndSeveralNewHarvests() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 5, 100);
        ledger.track(SECOND, "raw_iron", 2, 150);
        ledger.expire(1000);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 5), ledger.pickup(BOT, FIRST, 5, 0, 1000));
        assertEquals(new HarvestPickupLedger.Credit<>("raw_iron", 2), ledger.pickup(BOT, SECOND, 2, 0, 1100));
    }

    @Test void collectPickupAndSubsequentVanillaCollisionCreditOnce() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, FIRST, 3, 0, 10));
        assertNull(ledger.pickup(BOT, FIRST, 3, 0, 11));
        assertEquals(0, ledger.size());
    }

    @Test void preexistingInventoryAndUntrackedDropsCannotEarnCredit() {
        var ledger = ledger();
        assertNull(ledger.pickup(BOT, FIRST, 64, 0, 10));
        ledger.track(SECOND, "coal", 2, 20);
        assertNull(ledger.pickup(BOT, FIRST, 64, 0, 30));
        assertEquals(1, ledger.size());
        // There is no inventory baseline: existing coal never participates in this event ledger.
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 2), ledger.pickup(BOT, SECOND, 2, 0, 40));
    }

    @Test void otherPlayersPickupConsumesTrackingWithoutCreditingTheBot() {
        var ledger = ledger();
        ledger.track(FIRST, "raw_copper", 5, 0);
        assertNull(ledger.pickup(OTHER, FIRST, 5, 2, 100));
        assertEquals(new HarvestPickupLedger.Credit<>("raw_copper", 2), ledger.pickup(BOT, FIRST, 2, 0, 200));
    }

    @Test void anotherPlayersFullPickupCannotBeCreditedLater() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 5, 0);
        assertNull(ledger.pickup(OTHER, FIRST, 5, 0, 100));
        assertNull(ledger.pickup(BOT, FIRST, 5, 0, 200));
    }

    @Test void partialPickupCreditsTheActualInsertedCountAndRetainsTheRest() {
        var ledger = ledger();
        ledger.track(FIRST, "raw_copper", 12, 0);
        assertEquals(new HarvestPickupLedger.Credit<>("raw_copper", 2), ledger.pickup(BOT, FIRST, 12, 10, 10));
        assertEquals(new HarvestPickupLedger.Credit<>("raw_copper", 4), ledger.pickup(BOT, FIRST, 10, 6, 100));
        assertEquals(new HarvestPickupLedger.Credit<>("raw_copper", 6), ledger.pickup(BOT, FIRST, 6, 0, 500));
        assertNull(ledger.pickup(BOT, FIRST, 6, 0, 501));
    }

    @Test void creditIsCappedAtTrackedCountEvenIfUntrackedItemsJoinTheStack() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 2), ledger.pickup(BOT, FIRST, 12, 10, 10));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 1), ledger.pickup(BOT, FIRST, 10, 0, 100));
        assertNull(ledger.pickup(BOT, FIRST, 10, 0, 101));
    }

    @Test void rejectedPickupAndInvalidCountsDoNotConsumeProvenance() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        assertNull(ledger.pickup(BOT, FIRST, 3, 3, 10));
        assertNull(ledger.pickup(BOT, FIRST, 3, 4, 10));
        assertNull(ledger.pickup(BOT, FIRST, 3, -1, 10));
        assertNull(ledger.pickup(BOT, FIRST, 0, 0, 10));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, FIRST, 3, 0, 11));
    }

    @Test void trackingIsBoundedAndEvictsTheOldestDrop() {
        var ledger = new HarvestPickupLedger<String>(BOT, 2, 6000);
        UUID third = new UUID(0, 5);
        ledger.track(FIRST, "coal", 1, 0);
        ledger.track(SECOND, "coal", 2, 1);
        ledger.track(third, "coal", 3, 2);
        assertEquals(2, ledger.size());
        assertNull(ledger.pickup(BOT, FIRST, 1, 0, 10));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 2), ledger.pickup(BOT, SECOND, 2, 0, 10));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, third, 3, 0, 10));
    }

    @Test void expiresAtTheLifetimeBoundaryAndPrunesWhileIdle() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 100);
        ledger.expire(6099);
        assertEquals(1, ledger.size());
        ledger.expire(6100);
        assertEquals(0, ledger.size());
        assertNull(ledger.pickup(BOT, FIRST, 3, 0, 6100));
    }

    @Test void pickupItselfRejectsExpiredTrackingWithoutAnIdlePrune() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        assertNull(ledger.pickup(BOT, FIRST, 3, 0, 6000));
    }

    @Test void duplicateTrackingDoesNotIncreaseCountOrRenewLifetime() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        ledger.track(FIRST, "coal", 64, 5900);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 1), ledger.pickup(BOT, FIRST, 3, 2, 5999));
        assertNull(ledger.pickup(BOT, FIRST, 2, 0, 6000));
    }

    @Test void lifetimeWorksAcrossServerTickCounterWrap() {
        var ledger = ledger();
        int start = Integer.MAX_VALUE - 20;
        ledger.track(FIRST, "coal", 3, start);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 1), ledger.pickup(BOT, FIRST, 3, 2, start + 5999));
        assertNull(ledger.pickup(BOT, FIRST, 2, 0, start + 6000));
    }

    @Test void mergedHarvestBatchesCreditOnTheSurvivingUuidOnly() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        ledger.track(SECOND, "coal", 2, 50);
        ledger.merge(FIRST, SECOND, 2, 0, 100);
        assertEquals(1, ledger.size());
        assertNull(ledger.pickup(BOT, SECOND, 2, 0, 200));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 5), ledger.pickup(BOT, FIRST, 5, 0, 200));
    }

    @Test void mergingIntoAnUntrackedStackDoesNotCreditItsOriginalContents() {
        var ledger = ledger();
        ledger.track(SECOND, "coal", 3, 0);
        ledger.merge(FIRST, SECOND, 3, 0, 100);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, FIRST, 20, 0, 200));
    }

    @Test void untrackedSourceDoesNotIncreaseTheHarvestAllowance() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        ledger.merge(FIRST, SECOND, 12, 0, 100);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, FIRST, 15, 0, 200));
    }

    @Test void partialMergeConservesTheTotalTrackedCount() {
        var ledger = ledger();
        ledger.track(SECOND, "coal", 5, 0);
        ledger.merge(FIRST, SECOND, 2, 3, 100);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 2), ledger.pickup(BOT, FIRST, 12, 0, 200));
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 3), ledger.pickup(BOT, SECOND, 3, 0, 200));
    }

    @Test void mergingPreservesEachBatchesOwnLifetime() {
        var ledger = ledger();
        ledger.track(FIRST, "coal", 3, 0);
        ledger.track(SECOND, "coal", 2, 5900);
        ledger.merge(FIRST, SECOND, 2, 0, 5990);
        assertEquals(new HarvestPickupLedger.Credit<>("coal", 2), ledger.pickup(BOT, FIRST, 5, 0, 6000));
        assertNull(ledger.pickup(BOT, FIRST, 5, 0, 6001));
    }

    @Test void mergingIntoANewUuidRespectsCapacityAndSourceExpiry() {
        var ledger = new HarvestPickupLedger<String>(BOT, 1, 6000);
        ledger.track(SECOND, "coal", 3, 0);
        ledger.merge(FIRST, SECOND, 3, 0, 5900);
        assertEquals(1, ledger.size());
        assertNull(ledger.pickup(BOT, FIRST, 3, 0, 6000));
    }
}
