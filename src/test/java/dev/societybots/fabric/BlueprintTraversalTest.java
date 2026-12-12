package dev.societybots.fabric;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Execute the project traversal policy with offline world/permission fixtures. */
class BlueprintTraversalTest {
    private static final BlockPos STAGING = new BlockPos(1502, 90, 1500);
    private static final BlockPos WAREHOUSE = new BlockPos(1510, 90, 1504);
    private static final BlockPos WALL = new BlockPos(1472, 90, 1471);
    private static final BlockPos BETWEEN = new BlockPos(1490, 90, 1485);
    private static final UUID BUILDER = UUID.randomUUID(), HAULER = UUID.randomUUID();
    private static final Predicate<BlockPos> DENIED = pos -> false, AIR = pos -> true;

    private BlueprintProjects.Project project() {
        var owner = UUID.randomUUID();
        var project = new BlueprintProjects.Project(UUID.randomUUID(), owner, UUID.randomUUID(),
            UUID.randomUUID(), "corridor", WAREHOUSE, STAGING, List.of(new BlueprintCatalog.Cell(WALL, null)));
        project.crewOwner = owner;
        project.crew.put(BUILDER, false);
        project.crew.put(HAULER, true);
        return project;
    }

    private boolean traverse(BlueprintProjects.Project project, UUID worker, BlockPos point) {
        return traverse(project, worker, point, true, null);
    }

    private boolean traverse(BlueprintProjects.Project project, UUID worker, BlockPos point, boolean known, UUID owner) {
        return BlueprintProjects.mayTraverse(project, worker, point, () -> true, DENIED,
            pos -> !LandAuthority.hasForeignTitle(known, owner, project.employer));
    }

    @Test void unknownTitleAirAllowsBothFeetAndHeadAlongTheLiveStagingCorridor() {
        var project = project();
        for (var worker : List.of(BUILDER, HAULER))
            for (var point : List.of(STAGING.east(), BETWEEN, BETWEEN.up(), WALL.up())) {
                assertTrue(traverse(project, worker, point, false, null));
                assertTrue(traverse(project, worker, point, false, UUID.randomUUID()),
                    "an unknown title is not evidence of foreign ownership");
            }
    }

    @Test void knownForeignAirIsDeniedWhileUnclaimedAndEmployerAirAllowTravel() {
        var project = project();
        UUID foreign = UUID.randomUUID();
        for (var point : List.of(BETWEEN, BETWEEN.up())) {
            assertFalse(traverse(project, BUILDER, point, true, foreign));
            assertTrue(traverse(project, BUILDER, point, true, null));
            assertTrue(traverse(project, BUILDER, point, true, project.employer));
        }
    }

    @Test void crewCanCrossUnclaimedAirBetweenStagingAndIncompleteWall() {
        var project = project();
        assertFalse(project.done.get(0));
        assertFalse(project.positions.containsKey(BETWEEN));
        for (var worker : List.of(BUILDER, HAULER)) {
            assertTrue(traverse(project, worker, BETWEEN));
            assertTrue(traverse(project, worker, BETWEEN.up()), "corridor checks both feet and head");
            for (int step = 0; step <= 30; step++) {
                var point = BlockPos.ofFloored(STAGING.getX() - step, 90, STAGING.getZ() - step * 29.0 / 30);
                assertTrue(traverse(project, worker, point));
                assertTrue(traverse(project, worker, point.up()));
            }
        }
    }

    @Test void warehouseStagingAndWorksiteApproachAreInTheTravelBox() {
        var project = project();
        for (var point : List.of(WAREHOUSE, WAREHOUSE.west(4), STAGING, WALL.north(2), WALL.up(2)))
            assertTrue(traverse(project, BUILDER, point), point.toString());
    }

    @Test void outsiderCannotBorrowCrewCorridorOrWorkPermit() {
        assertFalse(BlueprintProjects.mayTraverse(project(), UUID.randomUUID(), BETWEEN,
            () -> fail("outsider must not query scope"),
            pos -> fail("outsider must not query work permits"),
            pos -> fail("outsider must not query travel permissions")));
    }

    @Test void invalidScopeOrChangedCrewOwnershipStopsTravelBeforeWorldQueries() {
        assertFalse(BlueprintProjects.mayTraverse(project(), BUILDER, BETWEEN, () -> false,
            pos -> fail("inactive or no longer owned crew must not query work permits"),
            pos -> fail("inactive or no longer owned crew must not query travel permissions")));
    }

    @Test void corridorHasOnlyThreeBlocksOfPaddingOnEveryAxis() {
        var project = project();
        for (var point : List.of(WALL.west(3), WALL.north(3), WALL.down(3),
            WAREHOUSE.east(3), WAREHOUSE.south(3), WAREHOUSE.up(3)))
            assertTrue(traverse(project, BUILDER, point), point.toString());
        for (var point : List.of(WALL.west(4), WALL.north(4), WALL.down(4),
            WAREHOUSE.east(4), WAREHOUSE.south(4), WAREHOUSE.up(4)))
            assertFalse(traverse(project, BUILDER, point), point.toString());
    }

    @Test void solidOrProtectedCellStillNeedsTheExistingWorkPermit() {
        var project = project();
        assertFalse(BlueprintProjects.mayTraverse(project, BUILDER, BETWEEN, () -> true, DENIED, DENIED));
        assertTrue(BlueprintProjects.mayTraverse(project, BUILDER, BETWEEN, () -> true, AIR, DENIED));
        assertTrue(BlueprintProjects.mayTraverse(project, BUILDER, WAREHOUSE.east(20), () -> true, AIR, DENIED),
            "existing permitted traversal remains available outside the new corridor");
    }

    @Test void finishedProjectLosesCorridorEvenWhenScaffoldCleanupRemains() {
        var project = project();
        project.complete(0);
        assertFalse(traverse(project, BUILDER, BETWEEN));
        project.scaffolds.put(BUILDER, new ArrayDeque<>(List.of(WALL.up())));
        assertFalse(traverse(project, BUILDER, BETWEEN));
        assertTrue(BlueprintProjects.mayTraverse(project, BUILDER, WALL.up(), () -> true, AIR, DENIED),
            "scaffold cleanup retains its existing work permit path");
    }

    @Test void hostedCrewCanTravelBeyondPlacementPermitWhileScopeIsActive() {
        var project = project();
        project.hosted = true;
        assertTrue(traverse(project, HAULER, BETWEEN), "no placement permit is needed for project air travel");
        assertFalse(BlueprintProjects.mayTraverse(project, HAULER, BETWEEN, () -> false, DENIED, AIR));
    }

    @Test void liveAdapterRetainsScopeOwnershipTitleFenceAndAirChecks() throws Exception {
        assertFalse(Stage3WiringTest.calls("fabric/BlueprintProjects", "mayTraverse").stream()
            .anyMatch(call -> call.name.equals("mayEnterCombat")),
            "unknown title must not block project air through the combat policy");
        Stage3WiringTest.requires("fabric/BlueprintProjects", "mayTraverse", "scope", "ownedBy", "permit", "allows",
            "loaded", "fenced", "hasForeignTitle", "workSealed", "getBlockState", "isAir");
        Stage3WiringTest.requires("fabric/LandAuthority", "hasForeignTitle", "title", "known", "owner");
        Stage3WiringTest.requires("fabric/BlueprintProjects", "permit", "fenced", "mayDoExplicitWork", "mayBuild");
        Stage3WiringTest.requires("fabric/LandAuthority", "mayTraverseLight", "loaded", "mayTraverse");
        Stage3WiringTest.requires("militia/LightUnitEntity", "blueprintCorridor", "loadedCorridor", "movementPermitted");
    }
}
