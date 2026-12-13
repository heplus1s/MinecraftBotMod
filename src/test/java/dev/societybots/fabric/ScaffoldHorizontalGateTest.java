package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;

/** Live QA t504u: staging→first plains_house cell is Manhattan ~7; climb gate must exceed old 5. */
public class ScaffoldHorizontalGateTest {
  static ClassNode type(String type) throws Exception {
    var node = new ClassNode();
    try (var in = ScaffoldHorizontalGateTest.class.getResourceAsStream("/dev/societybots/" + type + ".class")) {
      assertNotNull(in, type);
      new ClassReader(in).accept(node, 0);
    }
    return node;
  }

  static boolean encodesInt(AbstractInsnNode i, int value) {
    if (i instanceof IntInsnNode n && (n.getOpcode() == Opcodes.BIPUSH || n.getOpcode() == Opcodes.SIPUSH) && n.operand == value) return true;
    if (i instanceof LdcInsnNode l && l.cst instanceof Integer iv && iv == value) return true;
    if (value >= 0 && value <= 5 && i.getOpcode() == Opcodes.ICONST_0 + value) return true;
    return false;
  }

  @Test
  void scaffoldHorizontalConstantIsTwelveCoveringStagingDistance() throws Exception {
    assertEquals(12, BlueprintProjects.SCAFFOLD_HORIZONTAL);
    var node = type("fabric/BlueprintProjects");
    assertTrue(node.fields.stream().anyMatch(f -> f.name.equals("SCAFFOLD_HORIZONTAL")));
    var step = node.methods.stream().filter(m -> m.name.equals("scaffoldStep")).findFirst().orElseThrow();
    boolean usesFieldOrTwelve = Arrays.stream(step.instructions.toArray()).anyMatch(i ->
      (i instanceof FieldInsnNode f && f.name.equals("SCAFFOLD_HORIZONTAL")) || encodesInt(i, 12));
    assertTrue(usesFieldOrTwelve, "scaffoldStep must use SCAFFOLD_HORIZONTAL or inlined 12");
    long fiveLiterals = Arrays.stream(step.instructions.toArray()).filter(i -> encodesInt(i, 5)).count();
    assertEquals(0, fiveLiterals, "scaffoldStep must not keep hardcoded Manhattan 5");
  }
}
