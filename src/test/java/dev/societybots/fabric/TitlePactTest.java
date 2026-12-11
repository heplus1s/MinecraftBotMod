package dev.societybots.fabric;

import com.mojang.brigadier.CommandDispatcher;
import dev.societybots.core.DiplomacyLedger;
import java.util.List;
import java.util.Locale;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;

import static org.junit.jupiter.api.Assertions.*;

class TitlePactTest {
   @Test void mapsOnlyTheSevenPactActionsCaseInsensitively() {
      for (var action : List.of(DiplomacyLedger.Action.ALLY, DiplomacyLedger.Action.BREAK,
         DiplomacyLedger.Action.WAR, DiplomacyLedger.Action.TRUCE, DiplomacyLedger.Action.INVITE,
         DiplomacyLedger.Action.PLEDGE, DiplomacyLedger.Action.LEAVE)) {
         assertEquals(action, NobilityCommands.pactAction(action.name().toLowerCase(Locale.ROOT)));
         assertEquals(action, NobilityCommands.pactAction(action.name()));
      }
      assertEquals(DiplomacyLedger.Action.INVITE, NobilityCommands.pactAction("iNvItE"));
      for (String word : List.of("accept", "reject", "unknown", "")) {
         assertNull(NobilityCommands.pactAction(word), word);
      }
   }

   @Test void registersPactUnderTitleAndKeepsTheHumanGate() throws Exception {
      var dispatcher = new CommandDispatcher<ServerCommandSource>();
      dispatcher.register(CommandManager.literal("botmod").then(NobilityCommands.command()));
      var botmod = dispatcher.getRoot().getChild("botmod");
      var title = botmod.getChild("title");
      var pact = title.getChild("pact");
      assertNotNull(pact);
      assertNull(pact.getCommand());
      assertNull(pact.getChild("action").getCommand());
      assertNotNull(pact.getChild("action").getChild("target").getCommand());
      assertNull(botmod.getChild("diplomacy"));
      assertNull(botmod.getChild("nobility"));
      var console = new ServerCommandSource(net.minecraft.server.command.CommandOutput.DUMMY,
         net.minecraft.util.math.Vec3d.ZERO, net.minecraft.util.math.Vec2f.ZERO, null,
         4, "console", net.minecraft.text.Text.literal("console"), null, null);
      assertFalse(title.canUse(console));
      assertTrue(Stage3WiringTest.calls("fabric/NobilityCommands", "command").stream()
         .anyMatch(call -> call.owner.equals("dev/societybots/fabric/LiveHiring") && call.name.equals("human")));
   }

   @Test void delegatesToTheUiActionWithHumanGuardOnlineLookupAndOneBasedOrdinal() throws Exception {
      var calls = Stage3WiringTest.calls("fabric/NobilityCommands", "pact");
      var live = calls.stream().filter(call -> call.owner.equals("dev/societybots/fabric/LiveDiplomacy")
         && call.name.equals("action")).findFirst().orElseThrow();
      assertEquals("(Lnet/minecraft/server/network/ServerPlayerEntity;ILjava/util/UUID;)Ljava/lang/String;", live.desc);
      assertTrue(calls.stream().anyMatch(call -> call.owner.equals("dev/societybots/fabric/LiveHiring")
         && call.name.equals("human") && calls.indexOf(call) < calls.indexOf(live)));
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("parseUuid")));
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("getPlayer")
         && call.desc.equals("(Ljava/lang/String;)Lnet/minecraft/server/network/ServerPlayerEntity;")));
      MethodInsnNode ordinal = calls.stream().filter(call -> call.name.equals("ordinal")).findFirst().orElseThrow();
      assertEquals(Opcodes.ICONST_1, ordinal.getNext().getOpcode());
      assertEquals(Opcodes.IADD, ordinal.getNext().getNext().getOpcode());
      assertEquals("net/minecraft/text/Text", live.getNext() instanceof MethodInsnNode text ? text.owner : "");
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("feedback") && calls.indexOf(call) > calls.indexOf(live)));
   }
}
