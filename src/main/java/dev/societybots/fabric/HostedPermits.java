package dev.societybots.fabric;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.nbt.NbtCompound;

/** Land permit IDs are single-use, including after expiry/revocation. */
final class HostedPermits {
    private final Set<UUID> issued = new HashSet<>();
    private final Map<UUID, Long> generations = new HashMap<>();

    String id(String escrow, UUID worker) {
        long generation = generations.getOrDefault(worker, 0L);
        String base = escrow + ":permit:" + worker;
        return generation == 0 ? base : base + ":g" + generation;
    }

    String tick(boolean liveAndFrozen, Iterable<UUID> crew, Predicate<UUID> allows, Predicate<UUID> grant) {
        if (!liveAndFrozen) return "WAITING_ESCROW_OR_PERMIT";
        boolean ready=true;
        for (var worker:crew) ready &= ready(worker, () -> allows.test(worker), () -> grant.test(worker));
        return ready?"ACTIVE":"WAITING_ESCROW_OR_PERMIT";
    }

    private boolean ready(UUID worker, BooleanSupplier allows, BooleanSupplier grant) {
        // Also recovers a Land success whose local checkpoint was interrupted, and legacy saves.
        if (allows.getAsBoolean()) { issued.add(worker); return true; }
        issued.remove(worker);
        // Zero retains the legacy ID. Consume a new serial before every grant attempt,
        // including retries after an uncertain failure: Land never reuses ended IDs.
        long generation = generations.getOrDefault(worker, 0L);
        if (generation == Long.MAX_VALUE) return false;
        generations.put(worker, generation + 1);
        if (!grant.getAsBoolean()) return false;
        issued.add(worker);
        return true;
    }

    void write(UUID worker, NbtCompound row) {
        row.putBoolean("permitGranted", issued.contains(worker));
        row.putLong("permitGeneration", generations.getOrDefault(worker, 0L));
    }
    void read(UUID worker, NbtCompound row) {
        generations.put(worker, Math.max(0L, row.getLong("permitGeneration")));
        if (row.getBoolean("permitGranted")) issued.add(worker);
        else issued.remove(worker);
    }
}
