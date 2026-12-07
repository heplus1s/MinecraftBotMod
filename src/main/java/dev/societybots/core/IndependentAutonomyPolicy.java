package dev.societybots.core;

import java.math.BigDecimal;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Deterministic decisions shared by independent residents; no world or model access. */
public final class IndependentAutonomyPolicy {
    private static final int RETRY_TICKS = 100;
    private static final BigDecimal LIGHT_PURCHASE_PRICE = BigDecimal.TEN;
    private IndependentAutonomyPolicy() {}

    /** Vanilla tool durability is ordinary inventory; all other NBT remains excluded from counts. */
    public static boolean countableStack(boolean damageable, Set<String> nbtKeys) {
        return nbtKeys.isEmpty() || (damageable && nbtKeys.size() == 1 && nbtKeys.contains("Damage"));
    }

    /** Additional credit for tracked harvest output, bounded by both the drop count and net inventory gain. */
    public static int harvestCredit(int expected, int baseline, int inventory, int alreadyCredited) {
        return Math.max(0, Math.min(expected - alreadyCredited, inventory - baseline - alreadyCredited));
    }

    public static boolean mayTraverse(boolean loaded, BooleanSupplier permitted, BooleanSupplier ordinaryGround) {
        return loaded && permitted.getAsBoolean() && ordinaryGround.getAsBoolean();
    }

    public static boolean choose(boolean woodNeeded, BooleanSupplier wood,
                                 boolean oreAllowed, BooleanSupplier ore, BooleanSupplier scout) {
        return (woodNeeded && wood.getAsBoolean()) || (oreAllowed && ore.getAsBoolean()) || scout.getAsBoolean();
    }

    public static int retryAfter(int now) {
        return now + RETRY_TICKS;
    }

    public static boolean ready(int now, int deadline) {
        return now - deadline >= 0;
    }

    /** BankBooks charges ten notes and one note per payroll period; protect the configured reserve for the new worker too. */
    public static boolean canRecruit(BigDecimal balance, BigDecimal existingReserve, int reserveMonths) {
        return balance != null && existingReserve != null && existingReserve.signum() >= 0 && reserveMonths > 0
                && balance.compareTo(existingReserve.add(LIGHT_PURCHASE_PRICE).add(BigDecimal.valueOf(reserveMonths))) > 0;
    }
}
