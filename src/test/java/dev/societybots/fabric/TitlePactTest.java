package dev.societybots.fabric;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.NobilityLedger;
import dev.societybots.core.OwnershipRules;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.entity.Entity;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.CommandOutput;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;

import static org.junit.jupiter.api.Assertions.*;

class TitlePactTest {
   @Test void mapsAllNinePactActionsCaseInsensitively() {
      for (var action : DiplomacyLedger.Action.values()) {
         assertEquals(action, NobilityCommands.pactAction(action.name().toLowerCase(Locale.ROOT)));
         assertEquals(action, NobilityCommands.pactAction(action.name()));
      }
      assertEquals(DiplomacyLedger.Action.INVITE, NobilityCommands.pactAction("iNvItE"));
      for (String word : List.of("inbox", "unknown", "")) {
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
      assertNotNull(pact.getChild("inbox"));
      assertNotNull(pact.getChild("inbox").getCommand());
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
      "pact inbox", "pact accept 00000000-0000-0000-0000-000000000001",
      "pact reject 00000000-0000-0000-0000-000000000001",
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

   @ParameterizedTest
   @CsvSource({"INVITE,accept,8", "PLEDGE,accept,8", "INVITE,reject,9", "PLEDGE,reject,9"})
   void onlyRecipientCanAnswerAnIncomingProposal(DiplomacyLedger.Action offer, String word, int ordinal,
                                                @TempDir Path temp) throws Exception {
      var reply = NobilityCommands.pactAction(word);
      assertNotNull(reply);
      assertEquals(ordinal, reply.ordinal() + 1);
      var ledger = new DiplomacyLedger(temp.resolve("pacts.tsv"));
      UUID sender = UUID.randomUUID(), recipient = UUID.randomUUID();
      Function<UUID, OwnershipRules.Role> roles = id -> OwnershipRules.Role.HUMAN;
      Function<UUID, NobilityLedger.Rank> ranks = id -> NobilityLedger.Rank.LORD;
      assertTrue(ledger.transact(sender, recipient, offer, 0, roles, ranks).isEmpty());
      var proposal = ledger.incoming(recipient, 1).get(0);
      assertTrue(ledger.incoming(sender, 1).isEmpty());
      assertTrue(ledger.transact(sender, proposal.id(), reply, 1, roles, ranks).isPresent());
      assertTrue(ledger.transact(recipient, sender, reply, 1, roles, ranks).isPresent());
      assertEquals(List.of(proposal), ledger.incoming(recipient, 1));

      assertTrue(ledger.transact(recipient, proposal.id(), reply, 2, roles, ranks).isEmpty());
      assertTrue(ledger.incoming(recipient, 2).isEmpty());
      UUID vassal = offer == DiplomacyLedger.Action.INVITE ? recipient : sender;
      UUID liege = offer == DiplomacyLedger.Action.INVITE ? sender : recipient;
      assertEquals(word.equals("accept") ? liege : null, ledger.liege(vassal).orElse(null));
      assertTrue(ledger.transact(recipient, proposal.id(), reply, 3, roles, ranks).isPresent());
   }

   @ParameterizedTest
   @ValueSource(strings = {"accept", "reject"})
   void repliesRejectPlayerNamesAndMalformedUuidsWithoutLookingUpPlayers(String word) {
      for (String target : List.of("Testhost", "1-2-3-4-5", "not-a-uuid")) {
         var source = new RecordingSource();
         assertNull(NobilityCommands.pactTarget(source, NobilityCommands.pactAction(word), target,
            name -> fail("a proposal ID must never resolve to an online player")));
         assertEquals(List.of("无效的提案 UUID，请用 /botmod title pact inbox 查看。"), source.messages);
      }
   }

   @Test void inboxSuggestsBothRepliesWithTheExactProposalId() {
      var id = UUID.randomUUID();
      var offer = new LiveDiplomacy.Inbox(id, "Testhost", LiveDiplomacy.description(DiplomacyLedger.Action.INVITE));
      var line = NobilityCommands.pactProposal(offer);
      assertTrue(line.getString().contains(offer.name() + " · " + offer.description() + "  " + id));
      var dispatcher = new CommandDispatcher<ServerCommandSource>();
      dispatcher.register(CommandManager.literal("botmod").then(NobilityCommands.command()));
      var source = new RecordingSource();
      var actions = List.of("accept", "reject");
      assertEquals(actions.size(), line.getSiblings().size());
      for (int i = 0; i < actions.size(); i++) {
         var click = line.getSiblings().get(i).getStyle().getClickEvent();
         assertEquals(ClickEvent.Action.SUGGEST_COMMAND, click.getAction());
         assertEquals("/botmod title pact " + actions.get(i) + " " + id, click.getValue());
         var parsed = dispatcher.parse(click.getValue().substring(1), source);
         assertFalse(parsed.getReader().canRead());
         assertTrue(parsed.getExceptions().isEmpty());
         var context = parsed.getContext().build(parsed.getReader().getString());
         assertNotNull(context.getCommand());
         var action = NobilityCommands.pactAction(StringArgumentType.getString(context, "action"));
         assertEquals(8 + i, action.ordinal() + 1);
         assertEquals(id, NobilityCommands.pactTarget(source, action, StringArgumentType.getString(context, "target"),
            name -> fail("proposal UUID must not trigger a player lookup")));
      }
      assertTrue(source.messages.isEmpty());
   }

   @Test void playerActionsStillAcceptUuidsAndTryNamesForOtherTargets() {
      var id = UUID.randomUUID();
      for (var action : DiplomacyLedger.Action.values()) {
         if (action == DiplomacyLedger.Action.ACCEPT || action == DiplomacyLedger.Action.REJECT) continue;
         var source = new RecordingSource();
         assertEquals(id, NobilityCommands.pactTarget(source, action, id.toString(),
            name -> fail("UUID should not require an online player")));
         Function<String, UUID> lookup = name -> "Testhost".equals(name) ? id : null;
         assertEquals(id, NobilityCommands.pactTarget(source, action, "Testhost", lookup));
         assertNull(NobilityCommands.pactTarget(source, action, "OfflinePlayer", lookup));
         assertEquals(List.of("找不到在线玩家，请用在线玩家名或 UUID。"), source.messages);
      }
   }

   @Test void chatInboxSharesTheUiFilterWithoutRegisteringOrChangingActors() throws Exception {
      Stage3WiringTest.requires("fabric/NobilityCommands", "pactInbox", "human", "inbox", "pactProposal");
      Stage3WiringTest.requires("fabric/LiveDiplomacy", "view", "inbox");
      Stage3WiringTest.requires("fabric/LiveDiplomacy", "inbox", "getUuid", "incoming", "formalEmployer", "description");
      var calls = Stage3WiringTest.calls("fabric/LiveDiplomacy", "inbox");
      assertFalse(calls.stream().anyMatch(c -> List.of("rememberHuman", "transact", "prune", "view").contains(c.name)));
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
      Stage3WiringTest.requires("fabric/NobilityCommands", "pact", "pactAction", "pactTarget");
      Stage3WiringTest.requires("fabric/NobilityCommands", "pactTarget", "parseUuid");
      Stage3WiringTest.requires("fabric/LiveDiplomacy", "action", "incoming", "mayProposePact", "transact", "fealtyChanged");
      assertTrue(calls.stream().anyMatch(call -> call.name.equals("getPlayer")
         && call.desc.equals("(Ljava/lang/String;)Lnet/minecraft/server/network/ServerPlayerEntity;")));
      MethodInsnNode ordinal = calls.stream().filter(call -> call.name.equals("ordinal")).findFirst().orElseThrow();
      assertEquals(Opcodes.ICONST_1, ordinal.getNext().getOpcode());
      var plusOne = ordinal.getNext().getNext();
      assertEquals(Opcodes.IADD, plusOne.getOpcode());
      assertEquals(Opcodes.ALOAD, live.getPrevious().getOpcode());
      assertSame(plusOne, live.getPrevious().getPrevious(), "pass ordinal + 1 and the target to the UI backend");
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
