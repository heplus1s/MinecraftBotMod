package dev.societybots.fabric;

import dev.societybots.core.PlanGate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import net.minecraft.server.command.CommandOutput;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlanFeedbackTest {
   private static final PlanGate.Observation OBSERVED = new PlanGate.Observation(1, true, false, true);
   private static final PlanGate.Ticket TICKET = new PlanGate.Ticket(OBSERVED, 10, 50);
   private static final String FALLBACK = "模拟规划（本地规则回退）：MINE；未执行任何动作。";

   @Test void completingAfterPlayerMovesOneBlockStillDeliversFallback() {
      var player = new MovingPlayer();
      BlockPos submittedPosition = player.position;
      var future = new CompletableFuture<String>();
      assertFalse(future.isDone());
      player.position = player.position.east();
      future.complete("{\"goal\":\"STOP\"}");
      var output = new RecordingOutput();
      String message = PlanFeedback.completed(future, TICKET, PlanGate.Goal.MINE,
            submittedPosition.equals(player.position), 11);
      PlanFeedback.deliver(message, source(output), true, text -> player.messages.add(text.getString()));
      assertEquals(List.of(FALLBACK), output.messages);
      assertTrue(player.messages.isEmpty(), "a working source should receive exactly one feedback");
   }

   @Test void freshAcceptedProposalKeepsModelFeedbackButStaleObservationUsesOriginalFallback() {
      var future = CompletableFuture.completedFuture("{\"goal\":\"STOP\"}");
      assertEquals("模拟规划（模型）：STOP；未执行任何动作。",
            PlanFeedback.completed(future, TICKET, PlanGate.Goal.MINE, true, 11));
      assertEquals(FALLBACK, PlanFeedback.completed(future, TICKET, PlanGate.Goal.MINE, false, 11));
      assertEquals(FALLBACK, PlanFeedback.completed(future, TICKET, PlanGate.Goal.MINE, true, 60));
   }

   @Test void timeoutEmptyInvalidDisallowedExceptionalAndCancelledRepliesAllReportFallback() {
      var cancelled = new CompletableFuture<String>();
      cancelled.cancel(false);
      for (var future : List.of(CompletableFuture.completedFuture(""),
            CompletableFuture.<String>completedFuture(null), CompletableFuture.completedFuture("bad"),
            CompletableFuture.completedFuture("{\"goal\":\"UNLOAD\"}"),
            CompletableFuture.completedFuture("{\"goal\":\"MINE\",\"path\":[]}"),
            CompletableFuture.<String>failedFuture(new TimeoutException()), cancelled)) {
         assertEquals(FALLBACK, PlanFeedback.completed(future, TICKET, PlanGate.Goal.MINE, true, 11));
      }
   }

   @Test void unavailableMutedSilentAndThrowingSourcesFallBackToOnlinePlayer() {
      var output = new RecordingOutput();
      var muted = new RecordingOutput();
      muted.feedback = false;
      var broken = new RecordingOutput();
      broken.broken = true;
      var sources = new ArrayList<ServerCommandSource>();
      sources.add(null);
      sources.add(source(muted));
      sources.add(source(output).withSilent());
      sources.add(source(broken));
      for (var source : sources) {
         var received = new ArrayList<String>();
         PlanFeedback.deliver(FALLBACK, source, true, text -> received.add(text.getString()));
         assertEquals(List.of(FALLBACK), received);
      }
      assertTrue(output.messages.isEmpty());
      assertTrue(muted.messages.isEmpty());
   }

   @Test void replacedPlayerReceivesFallbackEvenWhenOriginalRconSourceStillAcceptsFeedback() {
      var output = new RecordingOutput();
      var reconnectedPlayer = new ArrayList<String>();
      PlanFeedback.deliver(FALLBACK, source(output), false, text -> reconnectedPlayer.add(text.getString()));
      assertEquals(List.of(FALLBACK), output.messages);
      assertEquals(List.of(FALLBACK), reconnectedPlayer);
   }

   @Test void lostPlayerConnectionDoesNotPreventCompletionOrLogFallback() throws Exception {
      assertDoesNotThrow(() -> PlanFeedback.deliver(FALLBACK, null, false, text -> { throw new IllegalStateException("disconnected"); }));
      Stage3WiringTest.requires("fabric/PlanFeedback", "deliver", "getLogger", "info");
   }

   @Test void serverPollChecksLivePositionAndRoutesEveryCompletedResultThroughFeedback() throws Exception {
      Stage3WiringTest.requires("fabric/SocietyBotsMod", "pollPlans", "isDone", "remove", "getPlayer",
            "canConfigure", "getWorld", "getBlockPos", "equals", "completed", "deliver", "sendMessage");
      var calls = Stage3WiringTest.calls("fabric/SocietyBotsMod", "pollPlans");
      assertTrue(calls.stream().anyMatch(c -> c.owner.equals("dev/societybots/fabric/PlanFeedback") && c.name.equals("completed")));
      assertTrue(calls.stream().anyMatch(c -> c.owner.equals("dev/societybots/fabric/PlanFeedback") && c.name.equals("deliver")));
   }

   private static ServerCommandSource source(CommandOutput output) {
      return new ServerCommandSource(output, Vec3d.ZERO, Vec2f.ZERO, null, 4, "test", Text.literal("test"), null, null);
   }

   private static final class MovingPlayer {
      BlockPos position = new BlockPos(0, 64, 0);
      final List<String> messages = new ArrayList<>();
   }

   private static final class RecordingOutput implements CommandOutput {
      final List<String> messages = new ArrayList<>();
      boolean feedback = true;
      boolean broken;
      @Override public void sendMessage(Text text) {
         if (broken) throw new IllegalStateException("source closed");
         messages.add(text.getString());
      }
      @Override public boolean shouldReceiveFeedback() { return feedback; }
      @Override public boolean shouldTrackOutput() { return true; }
      @Override public boolean shouldBroadcastConsoleToOps() { return false; }
   }
}
