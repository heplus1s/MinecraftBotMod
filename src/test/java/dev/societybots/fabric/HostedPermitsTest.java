package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import dev.jdguo.land.api.LandApi;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostedPermitsTest {
    private static final class Fixture {
        HostedPermits permits = new HostedPermits();
        final UUID worker = UUID.randomUUID(), owner = UUID.randomUUID(), foreman = UUID.randomUUID();
        final String escrow = "botmod:project:" + UUID.randomUUID();
        final BlockPos min = new BlockPos(0, 64, 0), max = new BlockPos(15, 70, 15);

        Fixture() { LandApi.reset(); }
        String id() { return permits.id(escrow, worker); }
        boolean grant() { return ContractCompanions.grant(null, "minecraft:overworld", 168000, id(), owner, worker, min, max); }
        boolean allows() { return ContractCompanions.allows(null, worker, min) && ContractCompanions.allows(null, worker, max); }
        String tick(boolean liveAndFrozen) {
            return permits.tick(liveAndFrozen, List.of(worker), worker -> allows(), worker -> grant());
        }
        NbtCompound save() {
            var row = new NbtCompound();
            permits.write(worker, row);
            return row;
        }
        void restart(NbtCompound row) {
            permits = new HostedPermits();
            permits.read(worker, row.copy());
        }
    }

    @Test void nonIdempotentLandGrantStaysActiveWithoutDuplicateApplication() {
        var f = new Fixture();
        for (int tick = 0; tick < 8; tick++) assertEquals("ACTIVE", f.tick(true));
        assertEquals(1, LandApi.grants);
        assertEquals(168000, LandApi.permits.get(f.id()).expiresAtTick());
    }

    @Test void firstGrantThenActiveTicksAndRestartNeverGrantAgain() {
        var f = new Fixture();
        assertEquals("ACTIVE", f.tick(true));
        String id = f.id();
        var row = f.save();
        assertTrue(row.getBoolean("permitGranted"));
        assertEquals(1, row.getLong("permitGeneration"));
        f.restart(row);
        assertEquals(id, f.id());
        for (int tick = 0; tick < 10; tick++)
            assertEquals("ACTIVE", f.permits.tick(true, List.of(f.worker), worker -> f.allows(), worker -> {
                fail("duplicate grant after restart"); return false;
            }));
        assertEquals(1, LandApi.grants);
        assertEquals(1, f.save().getLong("permitGeneration"));
    }

    @Test void lostLandAllowanceWithLiveFrozenContractRecoversOnceWithDistinctId() {
        var f = new Fixture();
        ContractCompanions.freeze(f.owner, f.foreman, "note", BigInteger.valueOf(32), f.escrow);
        assertTrue(ContractCompanions.frozen(f.escrow, f.owner, f.foreman, "note", BigInteger.valueOf(32)));
        assertEquals("ACTIVE", f.tick(true));
        String endedId = f.id();
        ContractCompanions.revoke(null, endedId, "contract_inactive");
        assertFalse(f.allows());

        assertEquals("ACTIVE", f.tick(true));
        assertNotEquals(endedId, f.id());
        assertTrue(LandApi.ended.contains(endedId));
        assertTrue(LandApi.permits.containsKey(f.id()));
        assertEquals(2, LandApi.grants);
        assertEquals(2, f.save().getLong("permitGeneration"));
        String recoveredId = f.id();
        f.restart(f.save());
        for (int tick = 0; tick < 8; tick++) assertEquals("ACTIVE", f.tick(true));
        assertEquals(recoveredId, f.id());
        assertEquals(2, LandApi.grants);
        assertTrue(ContractCompanions.frozen(f.escrow, f.owner, f.foreman, "note", BigInteger.valueOf(32)));
    }

    @Test void legacyIssuedCheckpointWithEndedIdRecoversAfterRestart() {
        var f = new Fixture();
        String legacyId = f.escrow + ":permit:" + f.worker;
        assertEquals(legacyId, f.id());
        assertTrue(f.grant());
        var legacyRow = new NbtCompound();
        legacyRow.putBoolean("permitGranted", true);
        f.restart(legacyRow);
        assertEquals("ACTIVE", f.tick(true));
        assertEquals(legacyId, f.id());
        assertEquals(1, LandApi.grants);
        ContractCompanions.revoke(null, legacyId, "contract_inactive");
        f.restart(legacyRow);
        assertEquals("ACTIVE", f.tick(true));
        assertNotEquals(legacyId, f.id());
        assertEquals(1, f.save().getLong("permitGeneration"));
        assertEquals(2, LandApi.grants);

        String recoveredId = f.id();
        f.restart(f.save());
        ContractCompanions.revoke(null, recoveredId, "contract_inactive");
        assertEquals("ACTIVE", f.tick(true));
        assertNotEquals(recoveredId, f.id());
        assertEquals(2, f.save().getLong("permitGeneration"));
        assertEquals(3, LandApi.grants);
    }

    @Test void revokedOrExpiredPermitWaitsWithoutGrantWhileContractOrEscrowStopped() {
        for (String reason : List.of("contract_inactive", "expired")) {
            var f = new Fixture();
            assertEquals("ACTIVE", f.tick(true));
            String id = f.id();
            ContractCompanions.revoke(null, id, reason);
            for (int tick = 0; tick < 3; tick++)
                assertEquals("WAITING_ESCROW_OR_PERMIT", f.permits.tick(false, List.of(f.worker), worker -> {
                    fail("contract or escrow stopped"); return true;
                }, worker -> { fail("grant without frozen live contract"); return true; }));
            assertEquals(id, f.id());
            assertEquals(1, f.save().getLong("permitGeneration"));
            assertEquals(1, LandApi.grants);
        }
    }

    @Test void partialCrewAndLegacyLandPermitResumeIndependently() {
        var permits = new HostedPermits();
        var first = UUID.randomUUID(); var second = UUID.randomUUID();
        var crew = List.of(first, second);
        var grants = new AtomicInteger();
        assertEquals("WAITING_ESCROW_OR_PERMIT", permits.tick(true, crew, first::equals, worker -> {
            assertEquals(second, worker); grants.incrementAndGet(); return false;
        }));
        assertEquals(1, grants.get());
        var firstRow = new NbtCompound(); permits.write(first, firstRow);
        assertTrue(firstRow.getBoolean("permitGranted"));
        assertEquals(0, firstRow.getLong("permitGeneration"));
        assertEquals("ACTIVE", permits.tick(true, crew, first::equals, worker -> {
            assertEquals(second, worker); grants.incrementAndGet(); return true;
        }));
        assertEquals(2, grants.get());
        assertEquals("ACTIVE", permits.tick(true, crew, worker -> true, worker -> {
            fail("duplicate grant for either crew member"); return false;
        }));
    }

    @Test void uncertainGrantFailureConsumesSerialAndClearsIssuedCheckpointAcrossRestart() {
        var f = new Fixture();
        assertEquals("ACTIVE", f.tick(true));
        ContractCompanions.revoke(null, f.id(), "contract_inactive");
        assertEquals("WAITING_ESCROW_OR_PERMIT", f.permits.tick(true, List.of(f.worker), worker -> f.allows(), worker -> {
            assertTrue(f.grant());
            ContractCompanions.revoke(null, f.id(), "contract_inactive");
            return false; // Land consumed the ID before an uncertain/refused response.
        }));
        String failedId = f.id();
        var row = f.save();
        assertFalse(row.getBoolean("permitGranted"));
        assertEquals(2, row.getLong("permitGeneration"));
        f.restart(row);
        assertEquals("ACTIVE", f.tick(true));
        assertNotEquals(failedId, f.id());
        assertEquals(3, f.save().getLong("permitGeneration"));
        assertEquals(3, LandApi.grants);
        assertEquals("ACTIVE", f.tick(true));
        assertEquals(3, LandApi.grants);
    }
}
