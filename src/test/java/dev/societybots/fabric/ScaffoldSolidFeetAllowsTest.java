package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

/**
 * Live QA t506u: scaffold root at solid grass_block deadlocked because Land
 * ConstructionPermits.allowsPlacement requires replaceable; soft feet must skip that gate.
 * Also lock edge getBlockPos flooring so 203.98 stays on cell 203, not adjacent 204.
 */
public class ScaffoldSolidFeetAllowsTest {
  static ClassNode type(String type) throws Exception {
    var node = new ClassNode();
    try (var in = ScaffoldSolidFeetAllowsTest.class.getResourceAsStream("/dev/societybots/" + type + ".class")) {
      assertNotNull(in, type);
      new ClassReader(in).accept(node, 0);
    }
    return node;
  }

  @Test
  void solidSoftFeetHelperSkipsAllowsForSoftNaturalInSource() throws Exception {
    Path src = Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java");
    String text = Files.readString(src, StandardCharsets.UTF_8);
    assertTrue(text.contains("static boolean scaffoldFeetRequiresConstructionAllows"), text);
    // Soft natural → do not require allows (return false from helper when soft clearable and not air).
    assertTrue(text.contains("return at.isAir() || !softNaturalScaffoldClearable(at);"), text);
    int tick = text.indexOf("private static void scaffoldTick");
    int ready = text.indexOf("private static boolean ready", tick);
    String region = text.substring(tick, ready);
    assertTrue(region.contains("scaffoldFeetRequiresConstructionAllows(at)"), region);
    // Must not unconditionally require allows(root) for hosted soft feet (old deadlock).
    assertFalse(region.contains("p.hosted&&(!ContractCompanions.allows(world,worker.unitId(),root)||!ContractCompanions.allows(world,worker.unitId(),root.up(2)))"), region);
  }

  @Test
  void edgeCoordinatesFloorOntoWorkerCellNotAdjacentSolid() {
    // Live Cao Shi Pos [203.98, 87.0, 125.50] → getBlockPos (203, 87, 125), already solid grass.
    double x = 203.984859126565d, y = 87.0d, z = 125.50010145160955d;
    assertEquals(203, MathHelper.floor(x));
    assertEquals(87, MathHelper.floor(y));
    assertEquals(125, MathHelper.floor(z));
    BlockPos pos = new BlockPos(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z));
    assertEquals(new BlockPos(203, 87, 125), pos);
    assertNotEquals(new BlockPos(204, 87, 125), pos);
  }

  @Test
  void pillarPathCallsScaffoldFeetRequiresConstructionAllows() throws Exception {
    boolean linked = false;
    for (int i = 1; i <= 32 && !linked; i++) {
      var path = "/dev/societybots/fabric/BlueprintProjects$" + i + ".class";
      try (var in = ScaffoldSolidFeetAllowsTest.class.getResourceAsStream(path)) {
        if (in == null) continue;
        var node = new ClassNode();
        new ClassReader(in).accept(node, 0);
        linked = node.methods.stream()
          .flatMap(m -> Arrays.stream(m.instructions.toArray()))
          .filter(ins -> ins instanceof MethodInsnNode)
          .map(ins -> (MethodInsnNode) ins)
          .anyMatch(ins -> ins.name.equals("scaffoldFeetRequiresConstructionAllows"));
      }
    }
    assertTrue(linked, "anonymous scaffold Context must call scaffoldFeetRequiresConstructionAllows");
    var method = type("fabric/BlueprintProjects").methods.stream()
      .filter(m -> m.name.equals("scaffoldFeetRequiresConstructionAllows"))
      .findFirst()
      .orElseThrow();
    boolean callsSoft = Arrays.stream(method.instructions.toArray())
      .filter(ins -> ins instanceof MethodInsnNode)
      .map(ins -> (MethodInsnNode) ins)
      .anyMatch(ins -> ins.name.equals("softNaturalScaffoldClearable"));
    assertTrue(callsSoft, "scaffoldFeetRequiresConstructionAllows must consult softNaturalScaffoldClearable");
  }
}
