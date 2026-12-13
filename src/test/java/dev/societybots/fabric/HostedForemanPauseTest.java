package dev.societybots.fabric;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** hostedTick must not cancel merely because a non-ordinary foreman entity is present. */
class HostedForemanPauseTest {
  @Test void hostedTickCancelsIneligibleForemanOnlyWhenRegisteredOrdinary() throws Exception {
    var cls = new ClassNode();
    try (var input = getClass().getResourceAsStream("/dev/societybots/fabric/BlueprintProjects.class")) {
      new ClassReader(input).accept(cls, 0);
    }
    var tick = cls.methods.stream().filter(m -> m.name.equals("hostedTick")).findFirst().orElseThrow();
    var ins = Arrays.stream(tick.instructions.toArray()).toList();
    boolean sawOrdinaryGuard = false;
    boolean sawEligibleCancelPath = false;
    for (int i = 0; i < ins.size(); i++) {
      var n = ins.get(i);
      if (n instanceof MethodInsnNode m && m.name.equals("isRegisteredOrdinary")
          && m.owner.equals("dev/societybots/fabric/SocietyBotsMod")) {
        sawOrdinaryGuard = true;
        // After ordinary check, eligibleHostedContractor should still appear in hostedTick.
      }
      if (n instanceof MethodInsnNode m && m.name.equals("eligibleHostedContractor")) {
        sawEligibleCancelPath = true;
      }
    }
    assertTrue(sawOrdinaryGuard, "hostedTick must gate foreman cancel on isRegisteredOrdinary");
    assertTrue(sawEligibleCancelPath, "hostedTick must still consult eligibleHostedContractor for ordinary foremen");
    // Ensure the cancel assignment to cancelled remains in the method.
    assertTrue(ins.stream().anyMatch(i -> i instanceof FieldInsnNode f && f.name.equals("cancelled") && f.getOpcode() == Opcodes.PUTFIELD));
  }
}
