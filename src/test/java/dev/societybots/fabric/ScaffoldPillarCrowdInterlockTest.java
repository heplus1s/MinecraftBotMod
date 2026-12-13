package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;

class ScaffoldPillarCrowdInterlockTest {
    @Test void crowdedFootingLetsOneBuilderContinueUpward() throws Exception {
        var source = Files.readString(Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java"))
            .replaceAll("\\s+", "");
        int context = source.indexOf("newdev.societybots.survival.ScaffoldUp.Context(){");
        int start = source.indexOf("publicbooleanpillar(){", context);
        int end = source.indexOf("publicbooleantearLast(){", start);
        assertTrue(context >= 0 && start > context && end > start);
        var pillar = source.substring(start, end);
        assertFalse(pillar.contains(".stretch(0,2,0)"), "Headroom must not veto a footing");
        assertTrue(pillar.contains("if(scaffoldPillarBlockedByEntity("));
        assertTrue(pillar.contains("world.setBlockState(root,Blocks.COARSE_DIRT.getDefaultState(),3)"));

        int gate = source.indexOf("staticbooleanscaffoldPillarBlockedByEntity(");
        var check = source.substring(gate, source.indexOf("privatestaticvoidscaffoldTick(", gate));
        assertTrue(check.contains("world.getOtherEntities(worker,newBox(root),Entity::isAlive)"));
        int crewGuard = check.indexOf("if(!(otherinstanceofLightUnitEntitymate)||!p.crew.containsKey(mate.unitId()))returntrue;");
        assertTrue(crewGuard >= 0 && check.indexOf("if(ownsFooting)returnfalse;") > crewGuard,
            "Even a footing owner must wait for non-crew occupants");
        assertTrue(check.contains("ownsScaffoldFooting(root,worker.getBlockPos(),p.scaffolds.get(worker.unitId()))"));
        assertTrue(check.contains("scaffoldPillarYieldStand(root,mate.getBlockPos(),"));
        assertTrue(check.contains("mate.engineeringApproachFooting(world,stand)"));

        var root = new BlockPos(204, 83, 125);
        var above = new Box(204.2, 84, 125.2, 204.8, 85.8, 125.8);
        assertTrue(new Box(root).stretch(0, 2, 0).intersects(above));
        assertFalse(new Box(root).intersects(above));
        assertNull(BlueprintProjects.scaffoldPillarYieldStand(root, root.east(), root::equals),
            "Yielding must never send a neighboring worker onto the placement cell");

        // Two or three builders sharing a first footing can split onto distinct free stands.
        // Once a pillar exists, only the worker on its own last block keeps priority.
        for (int size : List.of(2, 3)) {
            var free = new HashSet<>(List.of(root.east(), root.west()));
            var owner = new ArrayDeque<>(List.of(root.down()));
            assertTrue(BlueprintProjects.ownsScaffoldFooting(root, root, owner));
            assertFalse(BlueprintProjects.ownsScaffoldFooting(root, root.east(), owner));
            for (int i = 1; i < size; i++) {
                assertFalse(BlueprintProjects.ownsScaffoldFooting(root, root, new ArrayDeque<>()));
                var side = BlueprintProjects.scaffoldPillarYieldStand(root, root, free::contains);
                assertTrue(free.remove(side));
                assertFalse(new Box(root).intersects(new Box(side)));
            }
            owner.addLast(root);
            assertTrue(BlueprintProjects.ownsScaffoldFooting(root.up(), root.up(), owner));
        }
    }
}
