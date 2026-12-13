package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Live QA t504u: soft ceiling headroom clears to AIR (passage), wired into upward scaffold pillar. */
public class ScaffoldCeilingClearTest {
  static ClassNode type(String type) throws Exception {
    var node = new ClassNode();
    try (var in = ScaffoldCeilingClearTest.class.getResourceAsStream("/dev/societybots/" + type + ".class")) {
      assertNotNull(in, type);
      new ClassReader(in).accept(node, 0);
    }
    return node;
  }

  @Test
  void softNaturalScaffoldClearableRecognizesGrassFamilyInBytecode() throws Exception {
    var method = type("fabric/BlueprintProjects").methods.stream()
      .filter(m -> m.name.equals("softNaturalScaffoldClearable"))
      .findFirst()
      .orElseThrow();
    var fields = Arrays.stream(method.instructions.toArray())
      .filter(i -> i instanceof FieldInsnNode)
      .map(i -> ((FieldInsnNode) i).name)
      .toList();
    assertTrue(fields.contains("GRASS_BLOCK"), fields.toString());
    assertTrue(fields.contains("DIRT"), fields.toString());
    assertTrue(fields.contains("DIRT_PATH"), fields.toString());
    assertTrue(fields.contains("COARSE_DIRT"), fields.toString());
    assertFalse(fields.contains("STONE"), fields.toString());
    assertFalse(fields.contains("CHEST"), fields.toString());
  }

  @Test
  void pillarPathCallsSoftNaturalScaffoldClearable() throws Exception {
    boolean linked = false;
    // Anonymous ScaffoldUp.Context inside scaffoldTick compiles to BlueprintProjects$N
    for (int i = 1; i <= 32 && !linked; i++) {
      var path = "/dev/societybots/fabric/BlueprintProjects$" + i + ".class";
      try (var in = ScaffoldCeilingClearTest.class.getResourceAsStream(path)) {
        if (in == null) continue;
        var node = new ClassNode();
        new ClassReader(in).accept(node, 0);
        linked = node.methods.stream()
          .flatMap(m -> Arrays.stream(m.instructions.toArray()))
          .filter(ins -> ins instanceof MethodInsnNode)
          .map(ins -> (MethodInsnNode) ins)
          .anyMatch(ins -> ins.name.equals("softNaturalScaffoldClearable"));
      }
    }
    assertTrue(linked, "anonymous scaffold Context must call softNaturalScaffoldClearable");
  }

  @Test
  void softHeadroomClearanceUsesAirNotDirtConversionInScaffoldContext() throws Exception {
    boolean sawAir = false;
    for (int i = 1; i <= 32; i++) {
      var path = "/dev/societybots/fabric/BlueprintProjects$" + i + ".class";
      try (var in = ScaffoldCeilingClearTest.class.getResourceAsStream(path)) {
        if (in == null) continue;
        var node = new ClassNode();
        new ClassReader(in).accept(node, 0);
        boolean callsSoft = node.methods.stream()
          .flatMap(m -> Arrays.stream(m.instructions.toArray()))
          .filter(ins -> ins instanceof MethodInsnNode)
          .map(ins -> (MethodInsnNode) ins)
          .anyMatch(ins -> ins.name.equals("softNaturalScaffoldClearable"));
        if (!callsSoft) continue;
        var fields = node.methods.stream()
          .flatMap(m -> Arrays.stream(m.instructions.toArray()))
          .filter(ins -> ins instanceof FieldInsnNode)
          .map(ins -> ((FieldInsnNode) ins).name)
          .toList();
        if (fields.contains("AIR")) sawAir = true;
      }
    }
    assertTrue(sawAir, "scaffold Context that calls softNaturalScaffoldClearable must reference Blocks.AIR for headroom clearance");
  }

}
