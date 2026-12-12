package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.util.math.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

class RegionalDigFootingTest {
    private final BlockPos dig = new BlockPos(1036, 88, 1038);
    private final Vec3d stranded = new Vec3d(1036.5, 90, 1038.5);

    @Test void strandedWorkerSelectsVisibleNeighborRatherThanItsOwnSupportColumn() {
        BlockPos edge = new BlockPos(1035, 90, 1038);
        Set<BlockPos> stands = Set.of(edge, dig.up(2));
        BlockPos result = RegionalWorks.digFooting(dig, stranded, stands::contains);
        assertEquals(edge, result);
        assertFalse(body(Vec3d.ofBottomCenter(result)).intersects(new Box(dig).stretch(0, 2, 0)));
        assertTrue(dig.isWithinDistance(Vec3d.ofBottomCenter(result).add(0, 1.62, 0), 4.5));
    }

    @Test void faceNeighborWinsOverDiagonalAndNearestUsableFaceWinsTies() {
        BlockPos west = dig.west().up(), east = dig.east().up(), diagonal = dig.east().south().up();
        Set<BlockPos> stands = Set.of(west, east, diagonal);
        assertEquals(east, RegionalWorks.digFooting(dig, Vec3d.ofBottomCenter(diagonal), stands::contains));
        assertEquals(west, RegionalWorks.digFooting(dig, Vec3d.ofBottomCenter(west), stands::contains));
    }

    @Test void blockedUnsupportedDeniedUnloadedAndOutOfReachStandsAreSkipped() {
        BlockPos bad = dig.west().up(), good = dig.east().up();
        Set<BlockPos> stands = Set.of(bad, good);
        for (BlockPos denied : List.of(bad, bad.up(), bad.down())) {
            Predicate<BlockPos> usable = feet -> stands.contains(feet)
                && WalkTerrain.standingFailure(feet, p -> !p.equals(denied), p -> true, p -> true) == null;
            assertEquals(good, RegionalWorks.digFooting(dig, stranded, usable));
        }
        for (boolean headBlocked : List.of(false, true)) {
            Predicate<BlockPos> usable = feet -> stands.contains(feet)
                && WalkTerrain.standingFailure(feet, p -> true,
                    p -> !headBlocked || !p.equals(bad.up()), p -> headBlocked || !p.equals(bad.down())) == null;
            assertEquals(good, RegionalWorks.digFooting(dig, stranded, usable));
        }
        assertNull(RegionalWorks.digFooting(dig, stranded, p -> false));
        assertNull(RegionalWorks.digFooting(dig, stranded, p -> p.getX() == dig.getX() && p.getZ() == dig.getZ()));
        BlockPos high = dig.east().up(3);
        assertNull(RegionalWorks.digFooting(dig, stranded,
            p -> p.equals(high) && dig.isWithinDistance(Vec3d.ofBottomCenter(p).add(0, 2, 0), 4.5)));
    }

    @Test void exactBotArrivalClearsDigColumnWhereOrdinaryPointToleranceOverlaps() {
        Vec3d center = Vec3d.ofBottomCenter(dig.east().up());
        Vec3d edge = center.add(-.45, 0, 0);
        assertTrue(body(edge).intersects(new Box(dig).stretch(0, 2, 0)));
        assertTrue(WorkWalk.pointNear(edge, center, .48));
        assertFalse(WorkWalk.pointNear(edge, center, .18));
        Vec3d arrived = center.add(-.17, 0, 0);
        assertTrue(WorkWalk.pointNear(arrived, center, .18));
        assertFalse(body(arrived).intersects(new Box(dig).stretch(0, 2, 0)));
    }

    @Test void deniedCandidateFollowsLoopBackEdgeRatherThanReturningNull() throws Exception {
        var next = InstructionRouteAssertions.code("fabric/RegionalWorks", "next");
        MethodInsnNode allowed = next.stream().filter(i -> i instanceof MethodInsnNode m && m.name.equals("allowed"))
            .map(i -> (MethodInsnNode) i).findFirst().orElseThrow();
        var instruction = allowed.getNext();
        assertInstanceOf(JumpInsnNode.class, instruction);
        var guard = (JumpInsnNode) instruction;
        // Execute allowed=false through javac's branch and follow the actual loop edge.
        instruction = guard.getOpcode() == Opcodes.IFEQ ? guard.label : guard.getNext();
        for (int steps = 0; steps < 30 && instruction != null; steps++, instruction = instruction.getNext()) {
            if (instruction instanceof JumpInsnNode jump && jump.getOpcode() == Opcodes.GOTO) instruction = jump.label;
            if (instruction instanceof MethodInsnNode call && call.name.equals("hasNext")) return;
            assertNotEquals(Opcodes.ARETURN, instruction.getOpcode(), "denied first cell must not hide later permitted candidates");
            if (instruction instanceof MethodInsnNode call) assertNotEquals("getBlockState", call.name, "denied cell is not read");
        }
        fail("denied candidate did not continue the candidate iterator");
    }

    @Test void liveDispatchUsesFootingAndRetainsDigSafetyAndMovementGates() throws Exception {
        Stage3WiringTest.requires("fabric/RegionalWorks", "lightTick", "digFooting", "engineeringApproachFooting", "safeDig");
        Stage3WiringTest.requires("fabric/RegionalWorks", "botTick", "walkDig", "safeDig");
        Stage3WiringTest.requires("fabric/RegionalWorks", "walkDig", "digFooting", "toExactPoint");
        Stage3WiringTest.requires("fabric/RegionalWorks", "digFooting", "standable", "allowed", "getOtherEntities", "visible");
        Stage3WiringTest.requires("fabric/RegionalWorks", "safeDig", "getOtherEntities", "stretch", "down", "getFluidState", "visible", "allowed");
        Stage3WiringTest.requires("militia/LightUnitEntity", "engineeringApproachFooting", "movementPermitted", "blueprintCorridor", "pathBudget", "walkPath", "safeNavigationPath");
    }

    private Box body(Vec3d feet) { return new Box(feet.x-.3, feet.y, feet.z-.3, feet.x+.3, feet.y+1.8, feet.z+.3); }
}
