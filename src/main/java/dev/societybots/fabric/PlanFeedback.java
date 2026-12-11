package dev.societybots.fabric;

import dev.societybots.core.LocalModel;
import dev.societybots.core.PlanGate;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import org.slf4j.LoggerFactory;

/** Completion and delivery stay independent of whether the original observation is still usable. */
final class PlanFeedback {
   private PlanFeedback() {}

   static String completed(CompletableFuture<String> future, PlanGate.Ticket ticket,
                           PlanGate.Goal fallback, boolean current, long now) {
      Optional<PlanGate.Goal> accepted = Optional.empty();
      if (current) {
         try {
            accepted = LocalModel.proposal(future.getNow(""))
                  .flatMap(goal -> ticket.accept(goal.name(), ticket.observed(), now));
         } catch (RuntimeException failed) {
            // Failed or cancelled requests have the same visible fallback as an empty response.
         }
      }
      return "模拟规划（" + (accepted.isPresent() ? "模型" : "本地规则回退")
            + "）：" + accepted.orElse(fallback) + "；未执行任何动作。";
   }

   static void deliver(String message, ServerCommandSource source, boolean originalPlayerCurrent, Consumer<Text> onlinePlayer) {
      boolean[] sent = {false};
      try {
         if (source != null) {
            source.sendFeedback(() -> {
               // Vanilla only evaluates this supplier when feedback is enabled and not silent.
               sent[0] = true;
               return Text.literal(message);
            }, false);
         }
      } catch (RuntimeException unavailable) {
         sent[0] = false;
      }
      try {
         // The original output might still be RCON, or it might target the replaced player object.
         if (!sent[0] || !originalPlayerCurrent) onlinePlayer.accept(Text.literal(message));
      } catch (RuntimeException disconnected) {
         // The connection can close after PlayerManager's online lookup.
      } finally {
         LoggerFactory.getLogger("societybots-survival").info("SB_PLAN {}", message);
      }
   }
}
