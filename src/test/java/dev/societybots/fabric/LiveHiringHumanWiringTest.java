package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import static org.junit.jupiter.api.Assertions.*;

/** Offline execute-as regression: the command-source object need not be the online instance. */
class LiveHiringHumanWiringTest {
   @Test void aliveAndFakeChecksUseTheCanonicalUuidLookupWithoutReferenceEquality() throws Exception {
      var code = InstructionRouteAssertions.code("fabric/LiveHiring", "human");
      var lookup = call(code, "getPlayer");
      assertEquals("net/minecraft/server/PlayerManager", lookup.owner);
      assertEquals("(Ljava/util/UUID;)Lnet/minecraft/server/network/ServerPlayerEntity;", lookup.desc);
      assertEquals("getUuid", assertInstanceOf(MethodInsnNode.class, lookup.getPrevious()).name);
      var canonical = assertInstanceOf(VarInsnNode.class, next(lookup));
      assertEquals(Opcodes.ASTORE, canonical.getOpcode());

      for (String check : List.of("isAlive", "fake")) {
         var checkCall = call(code, check);
         assertTrue(code.indexOf(checkCall) > code.indexOf(lookup));
         var receiver = assertInstanceOf(VarInsnNode.class, checkCall.getPrevious());
         assertEquals(Opcodes.ALOAD, receiver.getOpcode());
         assertEquals(canonical.var, receiver.var, check + " must inspect the online instance");
      }
      assertFalse(code.stream().anyMatch(i -> i.getOpcode() == Opcodes.IF_ACMPEQ
         || i.getOpcode() == Opcodes.IF_ACMPNE), "execute-as must not depend on object identity");

      var nullCheck = assertInstanceOf(JumpInsnNode.class, next(next(canonical)));
      assertEquals(Opcodes.IFNULL, nullCheck.getOpcode());
      assertEquals(Opcodes.ICONST_0, next(nullCheck.label).getOpcode(), "offline UUID must be rejected");
      for (String check : List.of("isAlive", "fake")) {
         var branch = assertInstanceOf(JumpInsnNode.class, next(call(code, check)));
         assertEquals(check.equals("isAlive") ? Opcodes.IFEQ : Opcodes.IFNE, branch.getOpcode());
         assertSame(nullCheck.label, branch.label, "dead and fake canonical players must be rejected");
      }
   }

   @Test void carpetFakePlayerClassNameGuardRemainsWired() throws Exception {
      var code = InstructionRouteAssertions.code("fabric/ResidentActors", "fake");
      assertTrue(code.stream().anyMatch(i -> i instanceof LdcInsnNode constant
         && "carpet.patches.EntityPlayerMPFake".equals(constant.cst)));
      assertEquals("java/lang/String", call(code, "equals").owner);
   }

   private static MethodInsnNode call(List<AbstractInsnNode> code, String name) {
      return code.stream().filter(i -> i instanceof MethodInsnNode call && call.name.equals(name))
         .map(i -> (MethodInsnNode)i).findFirst().orElseThrow();
   }

   private static AbstractInsnNode next(AbstractInsnNode instruction) {
      do { instruction = instruction.getNext(); } while (instruction != null && instruction.getOpcode() < 0);
      assertNotNull(instruction);
      return instruction;
   }
}
