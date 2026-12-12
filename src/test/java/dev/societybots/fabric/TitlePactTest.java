package dev.societybots.fabric;

import com.mojang.brigadier.CommandDispatcher;
import dev.societybots.core.DiplomacyLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.entity.Entity;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.CommandOutput;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

   @Test void registersPactUnderTitleWithoutAParseTimeHumanGate() {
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
      var console = new RecordingSource();
      assertTrue(title.canUse(console));
      assertEquals(0, console.entityReads);
      assertFalse(title.getChild("approve").canUse(console.withLevel(0)), "approval still requires OP");
   }

   @ParameterizedTest
   @ValueSource(strings = {
      "", "info", "list", "list 2", "inbox", "inbox 2", "help",
      "residence verify", "residence verify 200 64 120", "residence verify ~ ~ ~",
      "apply target", "grant target", "crown", "approve proposal", "transfer target", "swap target",
      "accept proposal", "reject proposal", "appoint target", "dismiss", "dismiss target",
      "forward proposal", "peace target", "pact ally target", "pact unknown target",
      "audience ruler grant subject", "audience ruler unknown subject",
      "apply 00000000-0000-0000-0000-000000000001",
      "accept 00000000-0000-0000-0000-000000000001"
   })
   void everyExecutePathRejectsNonHumansAfterParsingAndRedirection(String suffix) throws Exception {
      var dispatcher = new CommandDispatcher<ServerCommandSource>();
      dispatcher.register(CommandManager.literal("botmod").then(NobilityCommands.command()));
      var rcon = new RecordingSource();
      var redirected = new RecordingSource();
      // Model execute-as's Brigadier redirect without starting Minecraft or resolving real entities.
      dispatcher.register(CommandManager.literal("execute")
         .then(CommandManager.literal("as").then(CommandManager.literal("Testhost")
            .then(CommandManager.literal("at").then(CommandManager.literal("Testhost")
               .then(CommandManager.literal("run").redirect(dispatcher.getRoot(), context -> redirected)))))));
      String command = "botmod title" + (suffix.isEmpty() ? "" : " " + suffix);
      for (String input : List.of(command, "execute as Testhost at Testhost run " + command)) {
         rcon.entityReads = redirected.entityReads = 0;
         rcon.messages.clear();
         redirected.messages.clear();
         var parsed = dispatcher.parse(input, rcon);
         assertEquals(0, rcon.entityReads, "must defer entity resolution until execution");
         assertEquals(0, redirected.entityReads);
         assertFalse(parsed.getReader().canRead(), "whole command must parse");
         assertTrue(parsed.getExceptions().isEmpty());
         assertEquals(0, dispatcher.execute(parsed), "non-human commands must fail cleanly");
         var executed = input.startsWith("execute ") ? redirected : rcon;
         assertTrue(executed.entityReads > 0, "guard must use the execution source");
         assertEquals(List.of("爵位命令需要在线、存活的真人玩家（live human order required）。"), executed.messages);
         if (executed == redirected) {
            assertEquals(0, rcon.entityReads);
            assertTrue(rcon.messages.isEmpty());
         }
      }
   }

   @Test void sharedGuardUsesTheExistingLiveHumanPolicyAndReportsRefusal() throws Exception {
      var calls = Stage3WiringTest.calls("fabric/NobilityCommands", "human");
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("getEntity")));
      assertTrue(calls.stream().anyMatch(call -> call.owner.equals("dev/societybots/fabric/LiveHiring")
         && call.name.equals("human")));
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("feedback")));
   }

   @Test void delegatesToTheUiActionWithHumanGuardOnlineLookupAndOneBasedOrdinal() throws Exception {
      var calls = Stage3WiringTest.calls("fabric/NobilityCommands", "pact");
      var live = calls.stream().filter(call -> call.owner.equals("dev/societybots/fabric/LiveDiplomacy")
         && call.name.equals("action")).findFirst().orElseThrow();
      assertEquals("(Lnet/minecraft/server/network/ServerPlayerEntity;ILjava/util/UUID;)Ljava/lang/String;", live.desc);
      assertTrue(calls.stream().anyMatch(call -> call.owner.equals("dev/societybots/fabric/NobilityCommands")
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

   private static final class RecordingSource extends ServerCommandSource {
      private final List<String> messages = new ArrayList<>();
      private int entityReads;

      private RecordingSource() {
         super(CommandOutput.DUMMY, Vec3d.ZERO, Vec2f.ZERO, null, 4, "console", Text.literal("console"), null, null);
      }

      @Override public Entity getEntity() {
         entityReads++;
         return null;
      }

      @Override public void sendFeedback(Supplier<Text> message, boolean broadcastToOps) {
         assertFalse(broadcastToOps);
         messages.add(message.get().getString());
      }
   }
}
