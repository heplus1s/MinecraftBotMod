package dev.societybots.fabric;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import java.util.ArrayList;
import java.util.List;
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

import static org.junit.jupiter.api.Assertions.*;

class HouseholdCommandsTest {
   @Test void registersOpenBalanceAndStrictPositiveBoundedFunding() throws Exception {
      var dispatcher = dispatcher();
      var household = dispatcher.getRoot().getChild("botmod").getChild("household");
      assertNotNull(household.getChild("open").getCommand());
      assertNotNull(household.getChild("balance").getCommand());
      var amount = (ArgumentCommandNode<?, ?>) household.getChild("fund").getChild("amount");
      var integer = (IntegerArgumentType) amount.getType();
      assertEquals(1, integer.getMinimum());
      assertEquals(1_000_000_000, integer.getMaximum());
      for (String invalid : List.of("0", "-1", "1000000001", "2147483648", "1.5", "no")) {
         var parsed = dispatcher.parse("botmod household fund " + invalid, new RecordingSource());
         assertFalse(parsed.getExceptions().isEmpty(), invalid);
      }
      var installed = Stage3WiringTest.calls("fabric/SocietyBotsMod", "onInitialize");
      assertTrue(installed.stream().anyMatch(c -> c.owner.equals("dev/societybots/fabric/HouseholdCommands") && c.name.equals("command")));
   }

   @ParameterizedTest
   @ValueSource(strings = {"open", "balance", "fund 1", "fund 1000000000"})
   void humanGateRunsAfterParseAndExecuteAsRedirection(String suffix) throws Exception {
      var dispatcher = dispatcher();
      var console = new RecordingSource();
      var redirected = new RecordingSource();
      dispatcher.register(CommandManager.literal("execute").then(CommandManager.literal("as")
            .then(CommandManager.literal("Testhost").then(CommandManager.literal("run")
                  .redirect(dispatcher.getRoot(), c -> redirected)))));
      for (String prefix : List.of("", "execute as Testhost run ")) {
         console.messages.clear();
         redirected.messages.clear();
         console.entityReads = redirected.entityReads = 0;
         var parsed = dispatcher.parse(prefix + "botmod household " + suffix, console);
         assertEquals(0, console.entityReads);
         assertEquals(0, redirected.entityReads);
         assertFalse(parsed.getReader().canRead());
         assertTrue(parsed.getExceptions().isEmpty());
         assertEquals(0, dispatcher.execute(parsed));
         var executed = prefix.isEmpty() ? console : redirected;
         assertTrue(executed.entityReads > 0);
         assertEquals(List.of("家庭账户命令需要在线、存活的真人玩家（live human order required）。"), executed.messages);
         if (!prefix.isEmpty()) assertTrue(console.messages.isEmpty());
      }
   }

   @Test void uiAndCommandsShareTheSameBankOperationsAndBalanceReads() throws Exception {
      Stage3WiringTest.requires("fabric/StaffNetwork", "openFamily", "openFamilyResult");
      Stage3WiringTest.requires("fabric/StaffNetwork", "fundFamily", "fundFamilyResult");
      Stage3WiringTest.requires("fabric/StaffNetwork", "openFamilyResult", "bankType", "getMethod", "getUuid", "invoke");
      Stage3WiringTest.requires("fabric/StaffNetwork", "fundFamilyResult", "bankType", "getMethod", "getUuid", "valueOf", "invoke");
      var calls = Stage3WiringTest.calls("fabric/HouseholdCommands", "run");
      var guard = calls.stream().filter(c -> c.owner.equals("dev/societybots/fabric/LiveHiring") && c.name.equals("human")).findFirst().orElseThrow();
      for (String name : List.of("openFamilyResult", "fundFamilyResult", "balance", "titleSavings")) {
         var operation = calls.stream().filter(c -> c.name.equals(name)).findFirst().orElseThrow();
         assertTrue(calls.indexOf(guard) < calls.indexOf(operation), name);
      }
      assertTrue(calls.stream().anyMatch(c -> c.name.equals("randomUUID")), "each explicit fund request gets its own operation ID");
   }

   @Test void bankSuccessAndExplicitRefusalCodesArePreserved() throws Exception {
      assertTrue(HouseholdCommands.successful(new BankReply(true, "opened")));
      assertFalse(HouseholdCommands.successful(new BankReply(false, "not_authenticated")));
      assertEquals("银行返回 not_authenticated", HouseholdCommands.reason(new BankReply(false, "not_authenticated")));
      assertEquals("银行返回 insufficient_funds", HouseholdCommands.reason(new BankReply(false, "insufficient_funds")));
      assertFalse(HouseholdCommands.successful(null));
      assertEquals("银行未返回结果", HouseholdCommands.reason(null));
   }

   public record BankReply(boolean success, String code) {}

   private static CommandDispatcher<ServerCommandSource> dispatcher() {
      var dispatcher = new CommandDispatcher<ServerCommandSource>();
      dispatcher.register(CommandManager.literal("botmod").then(HouseholdCommands.command()));
      return dispatcher;
   }

   private static final class RecordingSource extends ServerCommandSource {
      final List<String> messages = new ArrayList<>();
      int entityReads;
      RecordingSource() {
         super(CommandOutput.DUMMY, Vec3d.ZERO, Vec2f.ZERO, null, 4, "console", Text.literal("console"), null, null);
      }
      @Override public Entity getEntity() { entityReads++; return null; }
      @Override public void sendFeedback(Supplier<Text> message, boolean broadcastToOps) {
         assertFalse(broadcastToOps);
         messages.add(message.get().getString());
      }
   }
}
