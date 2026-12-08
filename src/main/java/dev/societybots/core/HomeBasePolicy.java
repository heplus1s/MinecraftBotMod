package dev.societybots.core;

import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** Bounded siting, ordered camp milestones and an inventory-backed placement commit. */
public final class HomeBasePolicy {
    public enum Stage { A, B, C, SETTLED }
    public record Candidate(boolean loaded, boolean unclaimed, boolean village,
                            boolean foreignConstruction, boolean safe, boolean reserved) {
        public boolean legal() {
            return loaded && unclaimed && !village && !foreignConstruction && safe && !reserved;
        }
    }
    private HomeBasePolicy() {}

    public static <T> Optional<T> select(Iterable<T> candidates, int budget, Predicate<T> legal) {
        int checked = 0;
        for (T candidate : candidates) {
            if (checked++ >= budget) break;
            if (legal.test(candidate)) return Optional.of(candidate);
        }
        return Optional.empty();
    }

    public static Stage advance(Stage stage, boolean stations, boolean farmAndShelter, boolean paidHome) {
        return switch (stage) {
            case A -> stations ? Stage.B : Stage.A;
            case B -> stations && farmAndShelter ? Stage.C : Stage.B;
            case C -> stations && farmAndShelter && paidHome ? Stage.SETTLED : Stage.C;
            case SETTLED -> Stage.SETTLED;
        };
    }

    /** World commit must succeed before removing the one real item. No credit on failed placement. */
    public static boolean place(int count, boolean tagged, BooleanSupplier worldCommit, IntConsumer consume) {
        if (count < 1 || tagged || !worldCommit.getAsBoolean()) return false;
        consume.accept(1);
        return true;
    }
}
