package dev.societybots.fabric;

import dev.societybots.core.MovementWatchdog;
import dev.societybots.core.Routes;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** The reported y=90 ridge, using the same route adapter and terrain gates as WorkWalk. */
class CliffRidgeRoutingTest {
    private final BlockPos start = new BlockPos(197, 90, 172);
    private final Set<BlockPos> surfaces = new HashSet<>();
    private Predicate<BlockPos> allowed = pos -> true;
    private Predicate<BlockPos> loaded = pos -> true;
    private Predicate<BlockPos> clear = pos -> true;

    private void ridge() {
        surfaces.add(start);
        for (int n = 1; n <= 16; n++) {
            surfaces.add(start.east(n));
            surfaces.add(start.south(n));
        }
        // A standable west goal across an air gap is not a reachable scout destination.
        surfaces.add(new BlockPos(181, 87, 172));
        surfaces.add(start.west(4));
    }

    private WalkTerrain.Failure standing(BlockPos feet) {
        return WalkTerrain.standingFailure(feet, loaded, clear, block -> surfaces.contains(block.up()));
    }
    private boolean supported(BlockPos pos) {
        return loaded.test(pos) && allowed.test(pos) && standing(pos) == null;
    }
    private WalkTerrain.Failure step(BlockPos from, BlockPos to) {
        return WalkTerrain.stepFailure(from, to, this::standing, BlockPos::getY, clear);
    }
    private Routes route(BlockPos from, Set<Routes.Pos> goals) {
        return WalkRoutes.search(from, goals, 24, loaded, this::supported, (a, b) -> step(a, b) == null);
    }
    private Routes routeTo(BlockPos to) { return route(start, Set.of(pos(to))); }
    private Routes backup() { return WalkRoutes.ridge(start, 1, this::supported, this::route); }
    private Routes.Pos pos(BlockPos p) { return new Routes.Pos(p.getX(), p.getY(), p.getZ()); }
    private BlockPos block(Routes.Node n) { return new BlockPos(n.pos().x(), n.pos().y(), n.pos().z()); }

    @Test void reportedNorthApproachFailsAtExactSupportBlockWhileCurrentFeetRemainSupported() {
        ridge();
        assertNull(standing(start));
        assertEquals(new WalkTerrain.Failure(new BlockPos(197, 89, 171), "no_support"), step(start, start.north()));
        assertEquals("no_support", step(start, start.west()).gate());
        assertEquals(" failing_cell=197,89,171 failed_gate=no_support", WorkObservation.failureInfo(step(start, start.north())));
        assertNull(step(start, start.east()));
        assertNull(step(start, start.south()));
    }

    @Test void scoutRejectsBothStandableWestGoalsAndFindsWholeEastOrSouthRidge() {
        ridge();
        for (BlockPos west : List.of(new BlockPos(181, 87, 172), start.west(4))) {
            assertTrue(supported(west));
            Routes route = routeTo(west);
            assertFalse(WalkRoutes.finish(route));
            assertTrue(route.path().isEmpty());
        }
        for (BlockPos to : List.of(start.east(16), start.south(16))) {
            Routes route = routeTo(to);
            assertTrue(WalkRoutes.finish(route));
            assertEquals(pos(to), route.path().get(route.path().size() - 1).pos());
            assertEquals(17, route.path().size());
            for (Routes.Node node : route.path()) assertTrue(supported(block(node)));
        }
    }

    @Test void firstRecoveryWalksEastWithHorizontalProgressBeforeStationaryWatchdog() {
        ridge();
        WalkTerrain.Failure failure = step(start, start.north());
        assertEquals("no_support", failure.gate());
        Routes route = backup();
        assertNotNull(route);
        assertEquals(List.of(pos(start), pos(start.east())), route.path().stream().map(Routes.Node::pos).toList());
        var watch = new MovementWatchdog<String>();
        assertFalse(watch.stalled(0, 197.5, 90, 172.5));
        BlockPos at = start;
        int tick = 0;
        for (Routes.Node node : route.path().subList(1, route.path().size())) {
            BlockPos next = block(node);
            assertTrue(supported(next));
            assertNull(step(at, next));
            at = next;
            tick += 10; // Offline movement simulation, not Carpet/world physics.
            assertFalse(watch.stalled(tick, at.getX() + .5, at.getY(), at.getZ() + .5));
        }
        assertEquals(start.east(), at);
        assertTrue(tick < MovementWatchdog.STUCK_TICKS);
        assertTrue(WalkRoutes.finish(routeTo(start.south(4))));
    }

    @Test void oneCellRidgeWorksEvenWhenNoOffsetTwoBackupExists() {
        surfaces.addAll(List.of(start, start.east(), start.south()));
        assertNotNull(backup());
        assertEquals(pos(start.east()), backup().path().get(1).pos());
    }

    @Test void shortScoutFallbackUsesRidgeWhenLongCandidatesHaveNoRoute() {
        surfaces.addAll(List.of(start, start.east(), start.south(), start.west(4)));
        BlockPos chosen = null;
        for (BlockPos candidate : List.of(start.west(4), start.east(4), start.south(4), start.east(2), start.east())) {
            if (supported(candidate) && WalkRoutes.finish(routeTo(candidate))) { chosen = candidate; break; }
        }
        assertEquals(start.east(), chosen);
    }

    @Test void deniedEastFallsBackSouthAndEveryPathNodeRetainsMovementAndLandGate() {
        ridge();
        allowed = p -> p.getX() <= start.getX();
        Routes route = backup();
        assertNotNull(route);
        assertEquals(pos(start.south()), route.path().get(1).pos());
        for (Routes.Node node : route.path()) assertTrue(allowed.test(block(node)));
        assertFalse(WalkRoutes.finish(routeTo(start.east(4))));
    }

    @Test void unloadedEastIsNeverReadAsTerrainAndSouthRemainsReachable() {
        ridge();
        loaded = p -> p.getX() <= start.getX();
        clear = p -> { assertTrue(loaded.test(p), "unloaded terrain read " + p); return true; };
        Routes route = backup();
        assertNotNull(route);
        assertEquals(pos(start.south()), route.path().get(1).pos());
    }

    @Test void standableOffsetTwoAcrossAirIsRejectedEvenWhenExaminedBeforeSouth() {
        surfaces.addAll(List.of(start, start.east(2), start.south(2), start.south().east(), start.south(2).east()));
        // No adjacent backup at all. Both offset-two endpoints are solid but disconnected.
        assertTrue(supported(start.east(2)));
        assertTrue(supported(start.south(2)));
        assertNull(backup());
    }

    @Test void solidButBlockedEastStepUsesSouthInstead() {
        surfaces.addAll(List.of(start, start.east().up(), start.south()));
        clear = p -> !p.equals(start.up(2));
        assertTrue(supported(start.east().up()));
        assertEquals("headroom", step(start, start.east().up()).gate());
        assertEquals(pos(start.south()), backup().path().get(1).pos());
    }

    @Test void noPermittedBackupOrUnsupportedOriginReturnsTerminalFailureWithoutAPlanningLoop() {
        ridge();
        allowed = start::equals;
        assertNull(backup());
        surfaces.remove(start);
        assertNull(WalkRoutes.ridge(start, 1, this::supported, (from, goals) -> {
            fail("unsupported origin cannot start a backup route"); return null;
        }));
    }

    @Test void scoutCanReachWestByWalkingAroundCliffAlongSouthRidge() {
        // Rejecting a direction alone would discard this legal U-shaped route.
        surfaces.addAll(List.of(start, start.south(), start.south(2), start.south(2).west(),
            start.south(2).west(2), start.south().west(2), start.west(2)));
        Routes route = routeTo(start.west(2));
        assertTrue(WalkRoutes.finish(route));
        assertEquals(pos(start.south()), route.path().get(1).pos());
        assertEquals(pos(start.west(2)), route.path().get(route.path().size() - 1).pos());
        assertEquals(7, route.path().size());
    }

    @Test void supportRemovedAfterPlanningProducesExactFailureAndNewSupportedBackup() {
        surfaces.addAll(List.of(start, start.north(), start.north(2), start.east(), start.south()));
        Routes original = routeTo(start.north(2));
        assertTrue(WalkRoutes.finish(original));
        surfaces.remove(start.north());
        BlockPos next = block(original.path().get(1));
        assertEquals(new WalkTerrain.Failure(new BlockPos(197, 89, 171), "no_support"), step(start, next));
        assertEquals(pos(start.east()), backup().path().get(1).pos());
        assertFalse(WalkRoutes.finish(routeTo(start.north(2))));
    }

    @Test void boundedSearchExhaustionIsNotAUsableScoutRoute() {
        int[] observations = {0};
        Routes route = WalkRoutes.search(start, Set.of(pos(start.east(60))), 64, p -> true,
            p -> p.getY() == 90, (a, b) -> { observations[0]++; return true; });
        assertFalse(WalkRoutes.finish(route));
        assertEquals(Routes.State.BUDGET_EXHAUSTED, route.step(1));
        assertTrue(observations[0] <= 4 * 1024);
        assertFalse(WalkRoutes.finish(null));
    }

    private ClassNode code(String name) throws Exception {
        var cls = new ClassNode();
        try (var input = getClass().getResourceAsStream("/dev/societybots/fabric/" + name + ".class")) {
            new ClassReader(Objects.requireNonNull(input)).accept(cls, 0);
        }
        return cls;
    }
    private MethodNode method(ClassNode cls, String name) {
        return cls.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }
    private boolean calls(MethodNode method, String owner, String name) {
        return Arrays.stream(method.instructions.toArray()).anyMatch(i -> i instanceof MethodInsnNode c
            && c.owner.endsWith("/" + owner) && c.name.equals(name));
    }

    @Test void productionScoutAdmissionRecoveryAndDynamicChecksUseTheTestedRoutePolicy() throws Exception {
        var walk = code("WorkWalk");
        var autonomy = code("IndependentAutonomy");
        assertTrue(calls(method(autonomy, "chooseScout"), "IndependentAutonomyScout", "choose"));
        assertTrue(calls(method(autonomy, "prepareScout"), "SurvivalWalk", "prepareScout"));
        assertTrue(calls(method(walk, "prepareScout"), "WalkRoutes", "finish"));
        assertTrue(calls(method(walk, "recover"), "WalkRoutes", "ridge"));
        assertTrue(calls(method(walk, "tickObserved"), "WalkTerrain", "stepFailure"));
        assertTrue(calls(method(walk, "tickObserved"), "WorkWalk", "rememberFailure"));
        var tick = method(walk, "tickObserved");
        assertTrue(Arrays.stream(tick.instructions.toArray()).anyMatch(i -> i instanceof LdcInsnNode c
            && c.cst.equals("scout_route_changed")));
        var recover = method(walk, "recover");
        int noSupport = -1, replan = -1;
        for (int n = 0; n < recover.instructions.size(); n++) {
            var i = recover.instructions.get(n);
            if (i instanceof LdcInsnNode c && c.cst.equals("no_support")) noSupport = n;
            if (i instanceof MethodInsnNode c && c.name.equals("planRoute")) replan = n;
        }
        assertTrue(noSupport >= 0 && replan > noSupport, "grounded no_support policy must precede normal replan");
        for (var cls : List.of(walk, code("WalkRoutes"))) for (var m : cls.methods) for (var i : m.instructions)
            if (i instanceof MethodInsnNode c) assertFalse(Set.of("teleport", "requestTeleport", "setPosition",
                "refreshPositionAndAngles", "getChunk", "setChunkForced", "addTicket").contains(c.name), c.name);
    }
}
