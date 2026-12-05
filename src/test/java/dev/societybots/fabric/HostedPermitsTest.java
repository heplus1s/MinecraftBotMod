package dev.societybots.fabric;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import dev.jdguo.land.api.LandApi;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostedPermitsTest {
    @Test void nonIdempotentLandGrantStaysActiveWithoutDuplicateApplication() {
        LandApi.reset();
        var permits=new HostedPermits(); var worker=UUID.randomUUID(); var owner=UUID.randomUUID();
        var id="botmod:project:"+UUID.randomUUID()+":permit:"+worker;
        var min=new BlockPos(0,64,0); var max=new BlockPos(15,70,15);
        java.util.function.BooleanSupplier grant=()->ContractCompanions.grant(null,"minecraft:overworld",168000,id,owner,worker,min,max);
        java.util.function.BooleanSupplier allows=()->ContractCompanions.allows(null,worker,min) && ContractCompanions.allows(null,worker,max);
        for(int tick=0;tick<8;tick++) assertEquals("ACTIVE",permits.tick(true,java.util.List.of(worker),idWorker->allows.getAsBoolean(),idWorker->grant.getAsBoolean()));
        assertEquals(1,LandApi.grants); assertEquals(168000,LandApi.permits.get(id).expiresAtTick());
        assertEquals("WAITING_ESCROW_OR_PERMIT",permits.tick(false,java.util.List.of(worker),idWorker->{ fail("contract or escrow stopped");return true; },idWorker->{ fail("grant without frozen live contract");return true; }));
        ContractCompanions.revoke(null,id,"expired");
        assertEquals("WAITING_ESCROW_OR_PERMIT",permits.tick(true,java.util.List.of(worker),idWorker->allows.getAsBoolean(),idWorker->grant.getAsBoolean())); assertEquals(1,LandApi.grants);
    }
    @Test void firstGrantThenActiveTicksAndRestartNeverGrantAgain() {
        var permits = new HostedPermits(); var worker = UUID.randomUUID();
        var grants = new AtomicInteger();
        assertTrue(permits.ready(worker, () -> false, () -> grants.incrementAndGet() == 1));
        for (int tick = 0; tick < 10; tick++)
            assertEquals("ACTIVE", permits.tick(true,java.util.List.of(worker),id->true,id->{ fail("duplicate grant"); return false; }));
        var row = new NbtCompound(); permits.write(worker, row);
        var restored = new HostedPermits(); restored.read(worker, row);
        assertTrue(restored.ready(worker, () -> true, () -> { fail("grant after restart"); return false; }));
        assertFalse(restored.ready(worker, () -> false, () -> { fail("revoked IDs cannot be reused"); return true; }));
        assertEquals(1, grants.get());
    }

    @Test void partialCrewAndLegacyLandPermitResumeIndependently() {
        var permits = new HostedPermits(); var first = UUID.randomUUID(); var second = UUID.randomUUID();
        assertTrue(permits.ready(first, () -> true, () -> { fail("legacy permit already allows work"); return false; }));
        assertFalse(permits.ready(second, () -> false, () -> false));
        assertTrue(permits.ready(first, () -> true, () -> false));
        assertTrue(permits.ready(second, () -> false, () -> true));
    }
}
