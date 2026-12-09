package dev.societybots.fabric;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.util.math.*;
import net.minecraft.util.shape.VoxelShapes;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

class CliffEdgeStandingTest {
    final BlockPos airFeet = new BlockPos(197, 84, 134), stoneFeet = airFeet.east();
    final Box body = new Box(197.41, 84, 134.20, 198.01, 85.8, 134.80);
    final Predicate<BlockPos> supported = stoneFeet::equals;

    BlockPos choose(Box box, boolean grounded, Predicate<BlockPos> allowed) {
        return WalkTerrain.standingCell(airFeet, box, grounded, allowed, supported,
            pos -> WalkTerrain.touchesFeet(box, box.minY, pos.down(), VoxelShapes.fullCube()));
    }

    @Test void realQaAirBelowFlooredCellChoosesActualNeighborSupportWhileOnGround() {
        assertFalse(supported.test(airFeet));
        assertEquals(stoneFeet, choose(body, true, pos -> true));
        // Following the ordinary walking heading onto that surface makes the next floored cell supported.
        Box moved = body.offset(0.5, 0, 0);
        assertEquals(stoneFeet, WalkTerrain.standingCell(stoneFeet, moved, true, pos -> true, supported, pos -> true));
    }
    @Test void diagonalPartialOverhangCanUseOnlySurfaceActuallyUnderItsFeet() {
        var corner = new Box(197.55, 84, 134.55, 198.15, 85.8, 135.15);
        var support = airFeet.east().south();
        assertEquals(support, WalkTerrain.standingCell(airFeet, corner, true, pos -> true, support::equals,
            pos -> WalkTerrain.touchesFeet(corner, 84, pos.down(), VoxelShapes.fullCube())));
        assertEquals(airFeet, WalkTerrain.standingCell(airFeet, corner, true, pos -> !pos.equals(airFeet.south()), support::equals,
            pos -> WalkTerrain.touchesFeet(corner, 84, pos.down(), VoxelShapes.fullCube())));
        assertEquals(airFeet, choose(body.offset(-0.5, 0, 0), true, pos -> true));
        assertEquals(airFeet, choose(body.offset(0, 0.5, 0), true, pos -> true));
        assertEquals(airFeet, choose(body, false, pos -> true));
    }
    @Test void landDeniedSupportAndDeniedCurrentCellCannotBeSelectedOrEscaped() {
        assertEquals(airFeet, choose(body, true, pos -> !pos.equals(stoneFeet)));
        assertEquals(airFeet, choose(body, true, pos -> !pos.equals(airFeet)));
    }
    @Test void supportedIntegerCellStaysStableAndUnloadedSupportIsNeverRead() {
        assertEquals(airFeet, WalkTerrain.standingCell(airFeet, body, true, pos -> true, pos -> true,
            pos -> { fail("already supported"); return false; }));
        var failure = WalkTerrain.standingFailure(airFeet, pos -> !pos.equals(airFeet.down()),
            pos -> { fail("unloaded world read"); return false; }, pos -> { fail("unloaded support read"); return false; });
        assertEquals(new WalkTerrain.Failure(airFeet.down(), "unloaded"), failure);
    }
    @Test void diagnosticsDistinguishSupportCollisionHeadroomAndStepHeightWithExactCells() {
        assertEquals(new WalkTerrain.Failure(airFeet.down(), "no_support"),
            WalkTerrain.standingFailure(airFeet, pos -> true, pos -> true, pos -> false));
        assertEquals(new WalkTerrain.Failure(airFeet, "collision_not_clear"),
            WalkTerrain.standingFailure(airFeet, pos -> true, pos -> false, pos -> true));
        assertEquals(new WalkTerrain.Failure(airFeet.up(), "headroom"),
            WalkTerrain.standingFailure(airFeet, pos -> true, pos -> !pos.equals(airFeet.up()), pos -> true));
        assertEquals(" failing_cell=197,83,134 failed_gate=no_support",
            WorkObservation.failureInfo(new WalkTerrain.Failure(airFeet.down(), "no_support")));
    }
    @Test void oneBlockStepsStillWorkBothWaysAndExcessHeightOrSweptHeadroomFails() {
        var low = new BlockPos(198, 84, 134); var high = low.east().up();
        assertNull(WalkTerrain.stepFailure(low, high, pos -> null, BlockPos::getY, pos -> true));
        assertNull(WalkTerrain.stepFailure(high, low, pos -> null, BlockPos::getY, pos -> true));
        assertEquals(new WalkTerrain.Failure(high, "step_height"),
            WalkTerrain.stepFailure(low, high, pos -> null, pos -> pos.equals(low) ? 83.5 : 85, pos -> true));
        assertEquals(new WalkTerrain.Failure(low.up(2), "headroom"),
            WalkTerrain.stepFailure(low, high, pos -> null, BlockPos::getY, pos -> !pos.equals(low.up(2))));
    }
    @Test void productionUsesSelectorAlignmentRecoveryAndRetainsPermissionGateWithoutTeleport() throws Exception {
        var cls = new ClassNode();
        try (var in = getClass().getResourceAsStream("/dev/societybots/fabric/WorkWalk.class")) { new ClassReader(in).accept(cls, 0); }
        var calls = new ArrayList<String>();
        for (var method : cls.methods) for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                calls.add(call.owner + "." + call.name);
                assertFalse(Set.of("teleport", "requestTeleport", "refreshPositionAndAngles", "setPosition", "getChunk", "setChunkForced", "addTicket").contains(call.name));
            }
            if (instruction instanceof LdcInsnNode value) assertNotEquals("terrain_or_land_denied", value.cst);
        }
        for (String call : List.of("fabric/WalkTerrain.standingCell", "fabric/WalkTerrain.touchesFeet", "fabric/LandAuthority.mayTraverse", "fabric/WorkWalk.recover", "fabric/CarpetMotion.move"))
            assertTrue(calls.contains("dev/societybots/" + call), call);
        var tick = cls.methods.stream().filter(m -> m.name.equals("tickObserved")).findFirst().orElseThrow();
        assertTrue(Arrays.stream(tick.instructions.toArray()).anyMatch(i -> i instanceof LdcInsnNode c && c.cst.equals("aligning_supported_cell")));
    }
}
