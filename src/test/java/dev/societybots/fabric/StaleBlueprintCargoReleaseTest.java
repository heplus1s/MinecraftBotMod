package dev.societybots.fabric;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** When a hosted project disappears, light workers must release stranded haul instead of staying permanently busy. */
class StaleBlueprintCargoReleaseTest {
  @Test void invalidateStaleWorkDropsStrandedHaulInsteadOfBlockingForever() throws Exception {
    var cls = new ClassNode();
    try (var input = getClass().getResourceAsStream("/dev/societybots/militia/LightUnitEntity.class")) {
      assertNotNull(input, "LightUnitEntity.class");
      new ClassReader(input).accept(cls, 0);
    }
    var method = cls.methods.stream().filter(m -> m.name.equals("invalidateStaleWork")).findFirst().orElseThrow();
    var names = Arrays.stream(method.instructions.toArray())
      .filter(i -> i instanceof MethodInsnNode)
      .map(i -> ((MethodInsnNode) i).name)
      .toList();
    assertTrue(names.contains("exists"), "must detect missing project");
    assertTrue(names.contains("dropStack"), "must drop stranded haul");
    assertTrue(names.stream().anyMatch(n -> n.equals("equipStack") || n.equals("method_5673")), "must clear mainhand");
    boolean readsCarrying = Arrays.stream(method.instructions.toArray()).anyMatch(i ->
      i instanceof FieldInsnNode f && f.name.equals("carrying") && f.getOpcode() == Opcodes.GETFIELD);
    assertTrue(readsCarrying, "must also recognize orphan carrying without blueprintCargo");
  }
}
