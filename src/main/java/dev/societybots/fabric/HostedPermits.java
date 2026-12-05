package dev.societybots.fabric;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.nbt.NbtCompound;

/** Land permit IDs are single-use, including after expiry/revocation. */
final class HostedPermits {
    private final Set<UUID> issued = new HashSet<>();

    String tick(boolean liveAndFrozen, Iterable<UUID> crew, Predicate<UUID> allows, Predicate<UUID> grant) {
        if (!liveAndFrozen) return "WAITING_ESCROW_OR_PERMIT";
        boolean ready=true;
        for (var worker:crew) ready &= ready(worker, () -> allows.test(worker), () -> grant.test(worker));
        return ready?"ACTIVE":"WAITING_ESCROW_OR_PERMIT";
    }

    boolean ready(UUID worker, BooleanSupplier allows, BooleanSupplier grant) {
        // Also recovers a Land success whose local checkpoint was interrupted, and legacy saves.
        if (allows.getAsBoolean()) { issued.add(worker); return true; }
        if (issued.contains(worker)) return false;
        if (!grant.getAsBoolean()) return false;
        issued.add(worker);
        return true;
    }

    void write(UUID worker, NbtCompound row) { row.putBoolean("permitGranted", issued.contains(worker)); }
    void read(UUID worker, NbtCompound row) { if (row.getBoolean("permitGranted")) issued.add(worker); }
}
