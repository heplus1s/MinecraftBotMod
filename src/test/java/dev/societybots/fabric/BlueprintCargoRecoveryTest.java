package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintCargoRecoveryTest {
    private static final UUID BUILDER = UUID.randomUUID(), HAULER = UUID.randomUUID();
    private static final BlockPos STAGING = new BlockPos(1502, 90, 1500);

    private static class Fixture {
        final BlueprintProjects.Project project;
        final BlueprintProjects.Task task;
        final List<String> calls = new ArrayList<>();
        int held = 16, warehouse = 0, ground = 0, capacity = 0;
        boolean carrying = true, ready = true, dropSucceeds = true;
        UUID cargo;

        Fixture() {
            UUID owner = UUID.randomUUID();
            project = new BlueprintProjects.Project(UUID.randomUUID(), owner, UUID.randomUUID(),
                UUID.randomUUID(), "cargo", STAGING.east(8), STAGING,
                List.of(new BlueprintCatalog.Cell(STAGING.north(20), null)));
            project.crewOwner = owner;
            project.crew.put(BUILDER, false);
            project.crew.put(HAULER, true);
            task = new BlueprintProjects.Task(project.id, STAGING, null, held, true);
            cargo = project.id;
        }

        boolean recover(UUID worker, UUID owner, BlueprintProjects.Task order) {
            boolean result = BlueprintProjects.recoverDelivery(project, worker, owner, order, () -> ready,
                () -> {
                    calls.add("warehouse");
                    int put = Math.min(capacity, held);
                    warehouse += put;
                    held -= put;
                    return put;
                }, () -> {
                    calls.add("drop");
                    if (!dropSucceeds) return false;
                    ground += held;
                    held = 0;
                    return true;
                });
            if (result && held == 0) {
                carrying = false;
                cargo = null;
            }
            assertEquals(16, held + warehouse + ground, "cargo must be conserved");
            return result;
        }

        boolean recover() { return recover(BUILDER, project.crewOwner, task); }
    }

    @Test void blockedStagingTriesWarehouseAndEmptiesCargoOnSuccess() {
        var f = new Fixture();
        f.capacity = 16;
        assertTrue(f.recover());
        assertEquals(List.of("warehouse"), f.calls);
        assertEquals(16, f.warehouse);
        assertFalse(f.carrying);
        assertNull(f.cargo);
    }

    @Test void bothDepositsFailDropsWholeStackAndReleasesWrongMaterial() {
        var f = new Fixture();
        assertTrue(f.recover());
        assertEquals(List.of("warehouse", "drop"), f.calls);
        assertEquals(16, f.ground);
        assertEquals(0, f.held);
        assertFalse(f.carrying);
        assertNull(f.cargo, "next order can take the planned dirt instead of retaining packed mud");
    }

    @Test void partialWarehousePutKeepsRemainderThenDropsOnlyTheRemainder() {
        var f = new Fixture();
        f.capacity = 5;
        assertTrue(f.recover());
        assertEquals(11, f.held);
        assertTrue(f.carrying);
        assertEquals(f.project.id, f.cargo);
        f.capacity = 0;
        assertTrue(f.recover());
        assertEquals(5, f.warehouse);
        assertEquals(11, f.ground);
        assertFalse(f.carrying);
        assertNull(f.cargo);
    }

    @Test void failedWorldSpawnKeepsTheHeldStackAndCargoMarker() {
        var f = new Fixture();
        f.dropSucceeds = false;
        assertFalse(f.recover());
        assertEquals(16, f.held);
        assertEquals(0, f.ground);
        assertTrue(f.carrying);
        assertEquals(f.project.id, f.cargo);
    }

    @Test void recoveryRequiresBuilderOwnerStagingDeliveryAndLiveReadiness() {
        var f = new Fixture();
        assertFalse(f.recover(HAULER, f.project.crewOwner, f.task));
        assertFalse(f.recover(UUID.randomUUID(), f.project.crewOwner, f.task));
        assertFalse(f.recover(BUILDER, UUID.randomUUID(), f.task));
        assertFalse(f.recover(BUILDER, f.project.crewOwner,
            new BlueprintProjects.Task(f.project.id, STAGING, null, 16, false)));
        assertFalse(f.recover(BUILDER, f.project.crewOwner,
            new BlueprintProjects.Task(f.project.id, f.project.warehouse, null, 16, true)));
        assertFalse(f.recover(BUILDER, f.project.crewOwner,
            new BlueprintProjects.Task(UUID.randomUUID(), STAGING, null, 16, true)));
        f.ready = false;
        assertFalse(f.recover());
        assertTrue(f.calls.isEmpty(), "unauthorized or distant recovery cannot deposit or drop");
        assertEquals(16, f.held);
    }

    @Test void failedDeliveryReachesRecoveryBeforeBlockedPause() throws Exception {
        var calls = Stage3WiringTest.calls("militia/LightUnitEntity", "blueprintStep").stream()
            .map(call -> call.name).toList();
        assertTrue(calls.contains("recoverDelivery"), "failed staging delivery must have a cargo escape");
        assertTrue(calls.indexOf("act") < calls.indexOf("recoverDelivery"));
        Stage3WiringTest.requires("fabric/BlueprintProjects", "recoverDelivery",
            "scope", "isAlive", "isWithinDistance", "permit", "put", "copy", "dropStack", "setCount");
        InstructionRouteAssertions.field("militia/LightUnitEntity", "blueprintStep", "militia/LightUnitEntity", "carrying");
        InstructionRouteAssertions.field("militia/LightUnitEntity", "blueprintStep", "militia/LightUnitEntity", "blueprintCargo");
    }
}
