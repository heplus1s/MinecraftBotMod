package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import dev.societybots.core.MovementWatchdog;
import dev.societybots.core.WalkPlanning;
import dev.societybots.core.WorkProgress;
import dev.societybots.militia.WorkerWork;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import static org.junit.jupiter.api.Assertions.*;

/** Executes live bytecode with entity motion and loaded terrain supplied by offline fixtures. */
public class BlueprintSegmentApproachTest {
    private static final String LIGHT = "dev/societybots/militia/LightUnitEntity";
    private static final String LIVE = "dev/societybots/fabric/BlueprintSegmentApproachTest$LiveWorker";
    private static final String FIXTURE = Type.getInternalName(WorkerFixture.class);
    private static final ThreadLocal<Terrain> TERRAIN = ThreadLocal.withInitial(Terrain::new);
    private WorkerFixture worker;
    private Method approachTick, path;

    @BeforeEach void loadLiveMethods() throws Exception {
        TERRAIN.set(new Terrain());
        Class<?> live = liveClass();
        worker = (WorkerFixture) live.getConstructor().newInstance();
        approachTick = live.getMethod("approachTick", ServerWorld.class, BlueprintProjects.Task.class, BlockPos.class);
        path = live.getMethod("walkPath", ServerWorld.class, Set.class);
    }

    private boolean tick(BlockPos goal) throws Exception {
        var task = new BlueprintProjects.Task(new UUID(0, 1), goal, null, 16, false);
        return (boolean) approachTick.invoke(worker, null, task, goal);
    }

    @Test void slowSixtyFourBlockApproachCrossesWaypointsWithoutAccumulatingBlockedChecks() throws Exception {
        BlockPos goal = new BlockPos(64, 90, 0), previousWaypoint = null;
        int ticks = 0, legs = 0;
        worker.position = new Vec3d(0.5, 90, 0.5);
        while (tick(goal)) {
            assertFalse(worker.blocked, "in-progress approach blocked at " + worker.position);
            assertEquals(0, TERRAIN.get().routeBlocked);
            if (!Objects.equals(previousWaypoint, worker.projectWaypoint)) {
                legs++;
                previousWaypoint = worker.projectWaypoint;
            }
            // Two stationary checks between one-block movements, including at segment endpoints.
            if (++ticks % 3 == 0) worker.position = worker.position.add(1, 0, 0);
            assertTrue(ticks < 220);
        }
        assertTrue(ticks > 9, "exercise far more than the original cumulative failure threshold");
        assertTrue(legs >= 7, "cross multiple intermediate waypoints for the same final cell");
        assertTrue(goal.isWithinDistance(worker.position, 3));
        assertTrue(worker.stops > 0);
    }

    @Test void activeLegStaysStableThenAdvancesInsideWaypointTolerance() throws Exception {
        BlockPos goal = new BlockPos(32, 90, 0);
        worker.position = new Vec3d(0.5, 90, 0.5);
        for (int x = 0; x <= 16; x++) TERRAIN.get().stands.add(worker.getBlockPos().east(x));
        assertTrue(tick(goal));
        assertEquals(new BlockPos(8, 90, 0), worker.projectWaypoint);
        Path first = worker.navigation.path;
        assertEquals(new BlockPos(7, 90, 0), first.getTarget(), "keep the normal +/-1 approach");
        worker.position = worker.position.add(3, 0, 0);
        assertTrue(tick(goal));
        assertEquals(new BlockPos(8, 90, 0), worker.projectWaypoint, "moving must not replace an active leg");
        assertSame(first, worker.navigation.path);
        worker.position = new Vec3d(7.5, 90, 0.5);
        assertTrue(tick(goal));
        assertEquals(new BlockPos(15, 90, 0), worker.projectWaypoint, "arrival within one advances immediately");
        assertFalse(worker.blocked);
    }

    @Test void fortReturnWalksAroundPitAndReachesSupplyBarrelWithoutBlocking() throws Exception {
        worker.position = new Vec3d(1484.573, 90, 1482.949);
        BlockPos from = worker.getBlockPos(), barrel = new BlockPos(1506, 90, 1514);
        BlockPos midpoint = new BlockPos(1489, 90, 1489);
        assertEquals(midpoint, worker.getClass().getMethod("segmentGoal", BlockPos.class).invoke(worker, barrel));
        for (int x = 1480; x <= 1508; x++) for (int z = 1480; z <= 1516; z++) {
            boolean pit = x >= 1488 && x <= 1492 && z >= 1488 && z <= 1492;
            TERRAIN.get().stands.add(new BlockPos(x, pit ? 87 : 90, z));
        }
        TERRAIN.get().stands.remove(barrel);
        for (BlockPos p : BlockPos.iterate(midpoint.add(-1, -1, -1), midpoint.add(1, 1, 1)))
            assertFalse(FixtureTerrain.standable(null, p));

        int checks = 0;
        while (tick(barrel)) {
            assertEquals(0, TERRAIN.get().routeBlocked, "blocked at " + worker.position);
            Path leg = worker.navigation.path;
            if (checks == 0) {
                assertNotNull(leg, "the empty midpoint neighborhood needs a reachable detour");
                assertEquals(1, TERRAIN.get().pathRequests, "no graph search was spent on the pit");
                assertEquals(leg.getTarget(), worker.projectWaypoint);
                assertEquals(worker.projectWaypoint, worker.pathGoal);
                assertFalse(worker.near(worker.projectWaypoint));
                assertTrue(from.getSquaredDistance(worker.projectWaypoint) <= WalkPlanning.SEGMENT_LENGTH * WalkPlanning.SEGMENT_LENGTH);
                assertTrue(barrel.getSquaredDistance(worker.projectWaypoint) < barrel.getSquaredDistance(from));
            }
            // Follow only the planner's actual steps, one per work check, including path cooldowns.
            if (leg != null) {
                if (leg.getCurrentNodeIndex() == 0) leg.next();
                BlockPos next = leg.getNodePos(leg.getCurrentNodeIndex());
                assertEquals(1, worker.getBlockPos().getManhattanDistance(next));
                assertTrue(FixtureTerrain.standable(null, next));
                worker.position = Vec3d.ofBottomCenter(next);
                leg.next();
                if (leg.isFinished()) worker.navigation.stop();
            }
            worker.age += 20;
            assertTrue(++checks < 100, "the route must advance past the pit");
        }
        assertTrue(checks > 9);
        assertTrue(barrel.isWithinDistance(worker.position, 3));
        assertFalse(worker.blocked);
    }

    @Test void isolatedStandAtMidpointStillUsesReachableSideLane() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos from = worker.getBlockPos();
        TERRAIN.get().stands.add(from.east(8)); // Standable island with no incoming step.
        for (int z = 0; z <= 3; z++) TERRAIN.get().stands.add(from.north(z));
        for (int x = 1; x <= 8; x++) TERRAIN.get().stands.add(from.north(3).east(x));
        assertTrue(tick(from.east(32)));
        assertNotNull(worker.navigation.path);
        assertEquals(2, TERRAIN.get().pathRequests, "the failed primary search also consumes quota");
        assertEquals(-3, worker.navigation.path.getTarget().getZ());
        assertEquals(worker.navigation.path.getTarget(), worker.projectWaypoint);
    }

    @Test void detourRejectsDeniedHeadroomAndUnloadedSupport() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos from = worker.getBlockPos();
        for (int x = 0; x <= 4; x++) TERRAIN.get().stands.add(from.east(x));
        for (int z : new int[]{-1, 1}) {
            TERRAIN.get().stands.add(from.east(4).south(z));
            TERRAIN.get().stands.add(from.east(5).south(z));
        }
        TERRAIN.get().denied.add(from.east(5).north().up());
        TERRAIN.get().unloaded.add(from.east(5).south().down());
        assertTrue(tick(from.east(32)));
        assertNull(worker.navigation.path);
        assertEquals(from.east(8), worker.projectWaypoint);
    }

    @Test void detourDoesNotWidenTheFinalApproach() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos from = worker.getBlockPos(), target = from.east(8);
        for (int x = 0; x <= 6; x++) TERRAIN.get().stands.add(from.east(x));
        assertTrue(tick(target));
        assertEquals(target, worker.projectWaypoint);
        assertNull(worker.navigation.path, "a shortened intermediate leg cannot substitute for a final approach");
    }

    @Test void trueImmobilityStillRoutesBlockedOnNinthCheckEvenAfterProgress() throws Exception {
        BlockPos goal = new BlockPos(32, 90, 0);
        worker.position = new Vec3d(0.5, 90, 0.5);
        for (int i = 0; i < 8; i++) {
            assertTrue(tick(goal));
            assertFalse(worker.blocked);
        }
        worker.position = new Vec3d(7.5, 90, 0.5);
        for (int i = 0; i < 8; i++) {
            assertTrue(tick(goal));
            assertFalse(worker.blocked, "progress must start a new consecutive failure window");
        }
        assertTrue(tick(goal));
        assertTrue(worker.blocked);
        assertEquals(1, TERRAIN.get().routeBlocked);
    }

    @Test void changingFinalCellReplacesTheOldWaypoint() throws Exception {
        worker.position = new Vec3d(0.5, 90, 0.5);
        assertTrue(tick(new BlockPos(32, 90, 0)));
        assertTrue(tick(new BlockPos(-32, 90, 0)));
        assertEquals(new BlockPos(-8, 90, 0), worker.projectWaypoint);
        assertFalse(worker.blocked);
    }

    @Test void pathSearchFindsSixteenAndTwentyBlockDestinationsAfterOneSegmentHop() throws Exception {
        worker.position = new Vec3d(8.5, 90, 0.5);
        for (int x = 8; x <= 29; x++) TERRAIN.get().stands.add(new BlockPos(x, 90, 0));
        for (int distance : new int[]{16, 20}) {
            BlockPos destination = worker.getBlockPos().east(distance);
            Path result = (Path) path.invoke(worker, null, Set.of(destination));
            assertNotNull(result, "search window must allow " + distance + " blocks from the new segment start");
            assertTrue(result.reachesTarget());
            assertEquals(destination, result.getTarget());
            assertEquals(worker.getBlockPos(), result.getNodePos(0));
        }
        assertNull(path.invoke(worker, null, Set.of(worker.getBlockPos().east(21))), "search stays bounded");
    }

    @Test void containerOriginSnapsToStandableCellAndCanLeaveStaging() throws Exception {
        worker.position = new Vec3d(1503.5, 90, 1500.5);
        BlockPos barrel = worker.getBlockPos(), top = barrel.up();
        TERRAIN.get().stands.add(top);
        for (int x = 1; x <= 8; x++) TERRAIN.get().stands.add(barrel.east(x));
        assertFalse(FixtureTerrain.standable(null, barrel), "floored origin is the solid container cell");
        Path result = (Path) path.invoke(worker, null, Set.of(barrel.east(8)));
        assertNotNull(result);
        assertNotEquals(barrel, result.getNodePos(0));
        assertTrue(FixtureTerrain.standable(null, result.getNodePos(0)));
        assertEquals(1.0, result.getNodePos(0).getSquaredDistance(barrel));
        assertEquals(barrel.east(8), result.getTarget());
        assertEquals(new Vec3d(1503.5, 90, 1500.5), worker.position, "start selection never moves the entity");
    }

    @Test void unsafeStartAndDeniedOrUnloadedRouteCellsStillRejectPaths() throws Exception {
        worker.position = new Vec3d(0.5, 90, 0.5);
        BlockPos from = worker.getBlockPos(), destination = from.east(8);
        for (int x = 0; x <= 8; x++) TERRAIN.get().stands.add(from.east(x));
        TERRAIN.get().denied.add(from);
        assertNull(path.invoke(worker, null, Set.of(destination)), "a denied origin cannot be snapped away");
        TERRAIN.get().denied.clear();
        TERRAIN.get().denied.add(from.east(4));
        assertNull(path.invoke(worker, null, Set.of(destination)));
        TERRAIN.get().denied.clear();
        TERRAIN.get().unloaded.add(from.east(4));
        assertNull(path.invoke(worker, null, Set.of(destination)));
        TERRAIN.get().unloaded.clear();
        TERRAIN.get().stands.clear();
        assertNull(path.invoke(worker, null, Set.of(destination)), "no safe nearby origin must fail closed");
        TERRAIN.get().stands.add(from.east().up());
        assertNull(path.invoke(worker, null, Set.of(destination)), "snap stays within one face-adjacent cell");
    }

    @Test void containerTopIsUsableButDeniedHeadroomAndUnloadedOriginsCannotBeSnapped() throws Exception {
        worker.position = new Vec3d(0.5, 90, 0.5);
        BlockPos container = worker.getBlockPos(), top = container.up();
        for (int x = 0; x <= 8; x++) TERRAIN.get().stands.add(top.east(x));
        Path result = (Path) path.invoke(worker, null, Set.of(top.east(8)));
        assertNotNull(result);
        assertEquals(top, result.getNodePos(0));
        TERRAIN.get().denied.add(top.up());
        assertNull(path.invoke(worker, null, Set.of(top.east(8))), "snapped start must retain headroom permission");
        TERRAIN.get().denied.clear();
        TERRAIN.get().unloaded.add(container);
        assertNull(path.invoke(worker, null, Set.of(top.east(8))), "unloaded origin must fail before snap");
    }

    @Test void smallJitterDoesNotKeepAnImmobileApproachAlive() throws Exception {
        BlockPos goal = new BlockPos(32, 90, 0);
        for (int i = 0; i < 9; i++) {
            worker.position = new Vec3d(0.5 + (i % 2) * 0.05, 90, 0.5);
            assertTrue(tick(goal));
        }
        assertTrue(worker.blocked);
        assertEquals(1, TERRAIN.get().routeBlocked);
    }

    private boolean footing(BlockPos goal) throws Exception {
        return (boolean) worker.getClass().getMethod("engineeringApproachFooting", ServerWorld.class, BlockPos.class)
            .invoke(worker, null, goal);
    }

    @Test void excavationMovesOffItsOwnDigColumnInsideThreeBlockInteractionRadius() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos from = worker.getBlockPos(), goal = from.east();
        TERRAIN.get().stands.addAll(Set.of(from, goal));
        assertFalse(footing(goal), "standing on the dig block must request physical movement");
        assertNotNull(worker.navigation.path);
        assertEquals(goal, worker.navigation.path.getTarget());
        assertEquals(goal, worker.pathGoal);
        worker.position = new Vec3d(1.5, 90, .5);
        assertTrue(footing(goal));
        assertTrue(worker.stops > 0);
    }

    @Test void excavationAlignsWithinFootingInsteadOfStoppingWithBodyOverDigCell() throws Exception {
        BlockPos goal = new BlockPos(1, 90, 0);
        TERRAIN.get().stands.add(goal);
        worker.position = new Vec3d(1.05, 90, .5);
        assertFalse(footing(goal));
        assertEquals(new Vec3d(1.5, 90, .5), worker.alignment.heading);
        worker.position = new Vec3d(1.35, 90, .5);
        assertTrue(footing(goal));
    }

    @Test void excavationFootingRejectsMissingSupportDeniedHeadAndUnloadedCells() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos goal = worker.getBlockPos().east();
        assertFalse(footing(goal));
        assertEquals(WorkerWork.State.UNAVAILABLE, worker.lastPause);
        TERRAIN.get().stands.add(goal);
        TERRAIN.get().denied.add(goal.up());
        assertFalse(footing(goal));
        TERRAIN.get().denied.clear();
        TERRAIN.get().unloaded.add(goal.down());
        assertFalse(footing(goal));
        assertNull(worker.navigation.path);
        assertNull(worker.alignment.heading);
    }

    @Test void distantExcavationFootingKeepsExistingSegmentedApproach() throws Exception {
        worker.position = new Vec3d(.5, 90, .5);
        BlockPos goal = new BlockPos(32, 90, 0);
        TERRAIN.get().stands.add(goal);
        assertFalse(footing(goal));
        assertEquals(new BlockPos(8, 90, 0), worker.projectWaypoint);
        assertNull(worker.navigation.path);
    }

    public static class WorkerFixture {
        public int blueprintBlocked;
        public BlockPos projectApproachGoal, projectWaypoint;
        public double projectApproachDistance;
        public Vec3d position = Vec3d.ZERO;
        public boolean blocked;
        public int stops;
        public int age, nextPath, avoidGoalUntil;
        public BlockPos pathGoal, backupGoal, failedPathGoal, idleGoal;
        public final MovementWatchdog<BlockPos> movementWatchdog = new MovementWatchdog<>();
        public WorkerWork.State state, lastPause;
        public final FixtureNavigation navigation = new FixtureNavigation();
        public final FixtureMoveControl alignment = new FixtureMoveControl();
        public Vec3d getPos() { return position; }
        public BlockPos getBlockPos() { return BlockPos.ofFloored(position); }
        public double getX() { return position.x; }
        public double getY() { return position.y; }
        public double getZ() { return position.z; }
        public boolean near(BlockPos p) {
            BlockPos from = getBlockPos();
            return WorkProgress.arrived(from.getX(), from.getY(), from.getZ(), p.getX(), p.getY(), p.getZ());
        }
        public void stopWalking() { stops++; navigation.stop(); pathGoal = null; }
        public void pause(WorkerWork.State state) { lastPause = state; blocked = state == WorkerWork.State.BLOCKED; }
        public boolean movementPermitted(ServerWorld world, BlockPos p) { return !TERRAIN.get().denied.contains(p); }
        public boolean engineeringReady() { return true; }
        public boolean loadedCorridor(ServerWorld world, BlockPos p, double range) {
            return FixtureTerrain.loaded(world, p) && p.isWithinDistance(position, range);
        }
        public FixtureNavigation getNavigation() { return navigation; }
        public FixtureMoveControl getMoveControl() { return alignment; }
        public void startWalking(Path path, double speed) { navigation.path = path; }
    }

    public static class FixtureNavigation {
        public Path path;
        public boolean isIdle() { return path == null; }
        public void stop() { path = null; }
    }
    public static class FixtureMoveControl {
        public Vec3d heading;
        public void moveTo(double x, double y, double z, double speed) { heading = new Vec3d(x, y, z); }
    }

    private static class Terrain {
        final Set<BlockPos> stands = new HashSet<>(), denied = new HashSet<>(), unloaded = new HashSet<>();
        int routeBlocked, pathRequests;
    }

    public static class FixtureTerrain {
        public static boolean loaded(ServerWorld world, BlockPos p) { return !TERRAIN.get().unloaded.contains(p); }
        public static boolean standable(ServerWorld world, BlockPos p) {
            return loaded(world, p) && loaded(world, p.up()) && loaded(world, p.down()) && TERRAIN.get().stands.contains(p);
        }
        public static boolean safeGround(ServerWorld world, BlockPos p) { return standable(world, p); }
        public static boolean stepClear(ServerWorld world, BlockPos from, BlockPos to) {
            return standable(world, from) && standable(world, to) && Math.abs(from.getY() - to.getY()) <= 1;
        }
        public static void routeBlocked(ServerWorld world, BlueprintProjects.Task task) { TERRAIN.get().routeBlocked++; }
        public static double floorY(ServerWorld world, BlockPos p) { return p.getY(); }
        public static boolean pathBudget(ServerWorld world) { TERRAIN.get().pathRequests++; return true; }
    }

    // Transplant compiled methods, not copied algorithms: only entity/server queries are replaced.
    private static Class<?> liveClass() throws Exception {
        ClassNode source = InstructionRouteAssertions.type("militia/LightUnitEntity");
        var live = new ClassNode();
        live.version = Opcodes.V17;
        live.access = Opcodes.ACC_PUBLIC;
        live.name = LIVE;
        live.superName = FIXTURE;
        var constructor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, FIXTURE, "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        live.methods.add(constructor);
        for (MethodNode method : source.methods)
            if (Set.of("projectApproach", "segmentGoal", "blueprintCorridor", "nearOrWalk", "farmApproachPath",
                    "approachStands", "segmentDetourPath",
                    "walkStart", "walkPath", "engineeringApproachFooting", "safeNavigationPath").contains(method.name)
                    || method.name.startsWith("lambda$walkPath$")) live.methods.add(method);
        live.methods.add(approachBranch(source));
        String view = live.methods.stream().filter(m -> m.name.equals("walkPath"))
            .flatMap(m -> Arrays.stream(m.instructions.toArray()))
            .filter(i -> i instanceof TypeInsnNode t && t.desc.startsWith(LIGHT + "$"))
            .map(i -> ((TypeInsnNode) i).desc).findFirst().orElseThrow();
        ClassNode graph = InstructionRouteAssertions.type(view.substring("dev/societybots/".length()));
        var names = Map.of(LIGHT, LIVE, view, LIVE + "$View",
            "dev/societybots/fabric/WalkTerrain", Type.getInternalName(FixtureTerrain.class),
            "dev/societybots/fabric/BlueprintProjects", Type.getInternalName(FixtureTerrain.class),
            "dev/societybots/militia/WorkerLand", Type.getInternalName(FixtureTerrain.class),
            "dev/societybots/militia/LightUnitPopulation", Type.getInternalName(FixtureTerrain.class),
            "net/minecraft/entity/ai/pathing/EntityNavigation", Type.getInternalName(FixtureNavigation.class),
            "net/minecraft/entity/ai/control/MoveControl", Type.getInternalName(FixtureMoveControl.class));
        var loader = new ClassLoader(BlueprintSegmentApproachTest.class.getClassLoader()) {
            Class<?> define(ClassNode node) {
                remap(node, names);
                var writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
                node.accept(writer);
                byte[] bytes = writer.toByteArray();
                return defineClass(node.name.replace('/', '.'), bytes, 0, bytes.length);
            }
        };
        loader.define(graph);
        return loader.define(live);
    }

    /** Retain the actual approach-false branch, including ++, threshold, pause, and routeBlocked. */
    private static MethodNode approachBranch(ClassNode source) {
        MethodNode step = source.methods.stream().filter(m -> m.name.equals("blueprintStep")).findFirst().orElseThrow();
        MethodInsnNode call = Arrays.stream(step.instructions.toArray())
            .filter(i -> i instanceof MethodInsnNode m && m.name.equals("projectApproach"))
            .map(i -> (MethodInsnNode) i).findFirst().orElseThrow();
        var tick = new MethodNode(Opcodes.ACC_PUBLIC, "approachTick",
            "(Lnet/minecraft/server/world/ServerWorld;Ldev/societybots/fabric/BlueprintProjects$Task;Lnet/minecraft/util/math/BlockPos;)Z", null, null);
        tick.visitVarInsn(Opcodes.ALOAD, 2); tick.visitVarInsn(Opcodes.ASTORE, 6);
        tick.visitVarInsn(Opcodes.ALOAD, 3); tick.visitVarInsn(Opcodes.ASTORE, 7);
        var labels = new HashMap<LabelNode, LabelNode>();
        for (var i : step.instructions) if (i instanceof LabelNode label) labels.put(label, new LabelNode());
        JumpInsnNode resultBranch = (JumpInsnNode) call.getNext();
        assertEquals(Opcodes.IFNE, resultBranch.getOpcode());
        for (var i = call.getPrevious().getPrevious().getPrevious(); i != null; i = i.getNext()) {
            if (!(i instanceof FrameNode) && !(i instanceof LineNumberNode)) tick.instructions.add(i.clone(labels));
            if (i.getOpcode() == Opcodes.IRETURN) break;
        }
        tick.instructions.add(labels.get(resultBranch.label));
        tick.visitInsn(Opcodes.ICONST_0); tick.visitInsn(Opcodes.IRETURN);
        return tick;
    }

    private static String mapped(String value, Map<String, String> names) {
        for (var name : names.entrySet()) value = value.replace("L" + name.getKey() + ";", "L" + name.getValue() + ";");
        return names.getOrDefault(value, value);
    }

    private static void remap(ClassNode node, Map<String, String> names) {
        node.name = mapped(node.name, names);
        node.outerClass = null; node.nestHostClass = null; node.nestMembers = null; node.innerClasses.clear();
        for (var field : node.fields) field.desc = mapped(field.desc, names);
        for (var method : node.methods) {
            method.access = (method.access & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PUBLIC;
            method.desc = mapped(method.desc, names);
            method.localVariables = null;
            for (var i : method.instructions.toArray()) {
                if (i instanceof FrameNode) method.instructions.remove(i);
                else if (i instanceof FieldInsnNode f) { f.owner = mapped(f.owner, names); f.desc = mapped(f.desc, names); }
                else if (i instanceof MethodInsnNode m) { m.owner = mapped(m.owner, names); m.desc = mapped(m.desc, names); }
                else if (i instanceof TypeInsnNode t) t.desc = mapped(t.desc, names);
                else if (i instanceof InvokeDynamicInsnNode d) {
                    d.desc = mapped(d.desc, names);
                    for (int a = 0; a < d.bsmArgs.length; a++) if (d.bsmArgs[a] instanceof Handle h)
                        d.bsmArgs[a] = new Handle(h.getTag(), mapped(h.getOwner(), names), h.getName(), mapped(h.getDesc(), names), h.isInterface());
                }
            }
        }
    }
}
