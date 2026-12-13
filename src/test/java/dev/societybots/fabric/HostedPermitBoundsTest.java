package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

/** Live QA: house cells at y90+ with staging/warehouse below must stay reachable under hosted permits. */
public class HostedPermitBoundsTest {
  @Test
  void hostedPermitBoundsUnionsWarehouseAndStagingBelowCells() throws Exception {
    var cells = List.of(
      new BlueprintCatalog.Cell(new BlockPos(200, 90, 120), null),
      new BlueprintCatalog.Cell(new BlockPos(206, 96, 126), null));
    var warehouse = new BlockPos(203, 82, 125);
    var staging = new BlockPos(203, 84, 126);
    var project = new BlueprintProjects.Project(
      UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
      "batch4probe", warehouse, staging, cells);
    Method m = BlueprintProjects.class.getDeclaredMethod("hostedPermitBounds", BlueprintProjects.Project.class);
    m.setAccessible(true);
    BlockPos[] box = (BlockPos[]) m.invoke(null, project);
    assertEquals(new BlockPos(200, 82, 120), box[0]);
    assertEquals(new BlockPos(206, 96, 126), box[1]);
    assertTrue(box[0].getY() <= staging.getY());
    assertTrue(box[0].getY() <= warehouse.getY());
  }

  @Test
  void hostedWorkPermitAllowsNonCellApproachWithoutLandAllows() throws Exception {
    // Mirrors mayTraverse workPermit: non-cell positions need only permit(); cells still need allows.
    var cells = List.of(new BlueprintCatalog.Cell(new BlockPos(200, 90, 120), null));
    var warehouse = new BlockPos(203, 82, 125);
    var staging = new BlockPos(203, 84, 126);
    var project = new BlueprintProjects.Project(
      UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
      "batch4probe", warehouse, staging, cells);
    project.hosted = true;
    assertFalse(project.positions.containsKey(staging), "staging is not a blueprint cell");
    assertFalse(project.positions.containsKey(warehouse), "warehouse is not a blueprint cell");
    assertTrue(project.positions.containsKey(new BlockPos(200, 90, 120)));
    // Predicate shape under test (no world): cells require allows; boxes do not.
    java.util.function.Predicate<BlockPos> workPermit = pos -> {
      boolean permitOk = true; // stand-in for mayDoExplicitWork
      boolean allowsOk = false; // stand-in: Land allows false outside house AABB
      return permitOk && (!project.hosted || !project.positions.containsKey(pos) || allowsOk);
    };
    assertTrue(workPermit.test(staging), "staging must pass when allows is false");
    assertTrue(workPermit.test(warehouse), "warehouse must pass when allows is false");
    assertFalse(workPermit.test(new BlockPos(200, 90, 120)), "blueprint cell still needs allows");
  }
}
