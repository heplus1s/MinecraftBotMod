package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import dev.jdguo.bank.api.ContractEscrow;
import dev.jdguo.land.api.LandApi;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostedSettlementTest {
    private static final class Fixture {
        final UUID worker = UUID.randomUUID(), missingWorker = UUID.randomUUID();
        final BlockPos min = new BlockPos(0, 64, 0), middle = new BlockPos(16, 66, 16), max = new BlockPos(32, 70, 32);
        final BlueprintProjects.Project project = new BlueprintProjects.Project(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "contractor",
            new BlockPos(-32, 64, -32), new BlockPos(-16, 64, -16),
            List.of(new BlueprintCatalog.Cell(min, null), new BlueprintCatalog.Cell(middle, null), new BlueprintCatalog.Cell(max, null)));

        Fixture() {
            LandApi.reset();
            project.hosted = true;
            project.escrow = "botmod:project:" + project.id;
            project.amount = "32";
            project.crew.put(worker, false);
            project.crew.put(missingWorker, true);
        }
        String permit(UUID worker) { return project.permits.id(project.escrow, worker); }
        void freeze() {
            ContractCompanions.freeze(project.employer, project.foreman, project.currency, BigInteger.valueOf(32), project.escrow);
        }
        void complete() { for (int i = 0; i < project.cells.size(); i++) project.complete(i); }
        void release() { freeze(); ContractCompanions.finish(project.escrow, true, java.math.BigDecimal.ONE); }
        void grant(UUID worker, BlockPos from, BlockPos to) {
            assertTrue(ContractCompanions.grant(null, "minecraft:overworld", 168000, permit(worker), project.employer, worker, from, to));
        }
        void settle() { BlueprintProjects.settleHosted(null, null, project); }
    }

    @Test void releasedEscrowWithRefusedRevokeAndAbsentOrEndedPermitsReachesReleased() {
        var f = new Fixture();
        f.complete();
        f.release();
        LandApi.ended.add(f.permit(f.worker));
        LandApi.refusedRevocations.addAll(List.of(f.permit(f.worker), f.permit(f.missingWorker)));
        assertFalse(ContractCompanions.revoke(null, f.permit(f.worker), "complete"));
        assertFalse(ContractCompanions.allows(null, f.worker, f.min));

        f.settle();
        assertEquals("RELEASED", f.project.hostState);
        assertEquals(BigInteger.valueOf(32), ContractEscrow.status(f.project.escrow).released());
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
    }

    @Test void releasedEscrowWithActivePermitStaysPendingAndRetriesUntilReclaimed() {
        var f = new Fixture();
        f.complete();
        f.release();
        f.grant(f.worker, f.min, f.max);
        LandApi.refusedRevocations.add(f.permit(f.worker));

        for (int i = 0; i < 3; i++) {
            f.settle();
            assertEquals("SETTLEMENT_PENDING", f.project.hostState);
            assertTrue(ContractCompanions.allows(null, f.worker, f.min));
            assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
        }
        LandApi.refusedRevocations.clear();
        f.settle();
        assertEquals("RELEASED", f.project.hostState);
        assertFalse(LandApi.permits.containsKey(f.permit(f.worker)));
        assertEquals(BigInteger.valueOf(32), ContractEscrow.status(f.project.escrow).released());
    }

    @Test void allowanceAtEitherBoundaryOrInteriorParcelPreventsTerminalization() {
        for (int probe = 0; probe < 3; probe++) {
            var f = new Fixture();
            f.complete();
            f.release();
            BlockPos position = List.of(f.min, f.max, f.middle).get(probe);
            f.grant(f.worker, position, position);
            LandApi.refusedRevocations.add(f.permit(f.worker));
            f.settle();
            assertEquals("SETTLEMENT_PENDING", f.project.hostState, position.toString());
        }
    }

    @Test void pendingWorkerDoesNotPreventRevokingRemainingCrewPermits() {
        var f = new Fixture();
        f.complete();
        f.release();
        f.grant(f.worker, f.min, f.max);
        f.grant(f.missingWorker, f.min, f.max);
        LandApi.refusedRevocations.add(f.permit(f.worker));
        f.settle();
        assertEquals("SETTLEMENT_PENDING", f.project.hostState);
        assertFalse(LandApi.permits.containsKey(f.permit(f.missingWorker)));
        assertTrue(LandApi.ended.contains(f.permit(f.missingWorker)));
    }

    @Test void frozenCompletionReclaimsPermitsAndReleasesFullAmount() {
        var f = new Fixture();
        f.complete();
        f.freeze();
        f.grant(f.worker, f.min, f.max);
        f.settle();
        assertEquals("RELEASED", f.project.hostState);
        assertEquals("RELEASED", ContractCompanions.escrow(f.project.escrow));
        assertFalse(LandApi.permits.containsKey(f.permit(f.worker)));
        assertEquals(BigInteger.valueOf(32), ContractEscrow.status(f.project.escrow).released());
    }

    @Test void cancellationSettlesCompletedFractionWhenPermitsAreReclaimed() {
        var f = new Fixture();
        f.freeze();
        f.project.complete(0);
        f.project.cancelled = true;
        f.grant(f.worker, f.min, f.max);
        LandApi.refusedRevocations.add(f.permit(f.missingWorker));
        f.settle();
        assertEquals("SETTLED", f.project.hostState);
        assertEquals("SETTLED", ContractCompanions.escrow(f.project.escrow));
        assertEquals(BigInteger.TEN, ContractEscrow.status(f.project.escrow).released());
        assertEquals(BigInteger.valueOf(22), ContractEscrow.status(f.project.escrow).refunded());
        assertFalse(LandApi.permits.containsKey(f.permit(f.worker)));

        LandApi.refusedRevocations.add(f.permit(f.worker));
        f.project.hostState = "PREPARING"; // Restart reconstructs state from the bank receipt.
        f.settle();
        assertEquals("SETTLED", f.project.hostState);
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
    }

    @Test void restoredGenerationWithEndedPermitReachesReleased() {
        var f = new Fixture();
        f.complete();
        f.release();
        var row = new NbtCompound();
        row.putLong("permitGeneration", 7);
        row.putBoolean("permitGranted", true);
        f.project.permits.read(f.worker, row);
        assertTrue(f.permit(f.worker).endsWith(":g7"));
        LandApi.ended.add(f.permit(f.worker));
        LandApi.refusedRevocations.add(f.permit(f.worker));
        f.settle();
        assertEquals("RELEASED", f.project.hostState);
    }

    @Test void reclaimedPermitsStillRequireMatchingEscrowOutcome() {
        var f = new Fixture();
        f.complete();
        f.settle();
        assertEquals("SETTLEMENT_PENDING", f.project.hostState);
        f.freeze();
        ContractCompanions.finish(f.project.escrow, false, java.math.BigDecimal.ONE);
        f.settle();
        assertEquals("SETTLEMENT_PENDING", f.project.hostState);
    }

    @Test void explicitBusyExcludesFinishedCancelledAutonomousAndOwnProjects() {
        var f = new Fixture();
        assertTrue(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, f.project.id));
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, UUID.randomUUID(), null));
        f.project.autonomous = true;
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
        f.project.autonomous = false;
        f.project.cancelled = true;
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
        f.project.cancelled = false;
        f.complete();
        assertFalse(BlueprintProjects.explicitProjectBusy(f.project, f.project.foreman, null));
    }
}
