package dev.societybots.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class IndependentAutonomyPolicyTest {
    @Test void countsStacksWithoutNbt() {
        assertTrue(IndependentAutonomyPolicy.countableStack(false, Set.of()));
        assertTrue(IndependentAutonomyPolicy.countableStack(true, Set.of()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 37})
    void countsDamageableStacksWithOnlyVanillaDamage(int damage) {
        assertTrue(IndependentAutonomyPolicy.countableStack(true, Map.of("Damage", damage).keySet()));
    }

    @Test void rejectsDamageableStacksWithDamageAndOtherMetadata() {
        for (String key : List.of("Enchantments", "display", "CustomName", "BlockEntityTag",
                "ledger", "managed", "redemption", "RepairCost", "Unbreakable")) {
            assertFalse(IndependentAutonomyPolicy.countableStack(true, Set.of("Damage", key)), key);
        }
    }

    @Test void rejectsDamageableStacksWithOnlyDisplayOrName() {
        assertFalse(IndependentAutonomyPolicy.countableStack(true, Set.of("display")));
        assertFalse(IndependentAutonomyPolicy.countableStack(true, Set.of("CustomName")));
    }

    @Test void rejectsAnyNbtOnNonDamageableStacks() {
        for (String key : List.of("Damage", "Enchantments", "display", "CustomName", "BlockEntityTag",
                "ledger", "managed", "redemption")) {
            assertFalse(IndependentAutonomyPolicy.countableStack(false, Set.of(key)), key);
        }
        assertFalse(IndependentAutonomyPolicy.countableStack(false, Set.of("Damage", "Enchantments")));
    }

    @Test void creditsVanillaPickupAfterTrackedDropDisappears() {
        assertEquals(5, IndependentAutonomyPolicy.harvestCredit(5, 0, 5, 0));
    }

    @Test void explicitCollectionAndLaterReconciliationCreditTheSamePickupOnce() {
        int credited = IndependentAutonomyPolicy.harvestCredit(3, 2, 5, 0);
        assertEquals(3, credited);
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(3, 2, 5, credited));
    }

    @Test void preexistingInventoryIsNotHarvestCredit() {
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(4, 12, 12, 0));
        assertEquals(2, IndependentAutonomyPolicy.harvestCredit(4, 12, 14, 0));
    }

    @Test void creditCannotExceedTrackedDropsEvenWithMoreInventory() {
        int credited = IndependentAutonomyPolicy.harvestCredit(4, 2, 20, 0);
        assertEquals(4, credited);
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(4, 2, 21, credited));
    }

    @Test void inventoryDecreaseNeverCreatesNegativeOrReplacementCredit() {
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(5, 10, 7, 0));
        int credited = IndependentAutonomyPolicy.harvestCredit(5, 10, 12, 0);
        assertEquals(2, credited);
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(5, 10, 8, credited));
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(5, 10, 12, credited));
        assertEquals(1, IndependentAutonomyPolicy.harvestCredit(5, 10, 13, credited));
    }

    @Test void partialPickupsCreditOnlyTheNewlyReceivedPortion() {
        int credited = IndependentAutonomyPolicy.harvestCredit(2, 7, 9, 0);
        assertEquals(2, credited);
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(2, 7, 9, credited));
        int next = IndependentAutonomyPolicy.harvestCredit(5, 7, 12, credited);
        assertEquals(3, next);
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(5, 7, 12, credited + next));
    }

    @Test void unreceivedDropsAndUnchangedTrackedDropsDoNotEarnCredit() {
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(5, 3, 3, 0));
        assertEquals(0, IndependentAutonomyPolicy.harvestCredit(0, 3, 8, 0));
    }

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
