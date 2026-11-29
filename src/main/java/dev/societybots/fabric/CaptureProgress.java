package dev.societybots.fabric;

import dev.societybots.core.ConquestJournal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;

/** Pure capture-progress policy; the server supplies a fresh set of eligible actors. */
final class CaptureProgress {
   record Scope(ConquestJournal.Key parcel, UUID owner, UUID war, UUID side, UUID holder, long anchor, String mode) {}
   record Candidate(UUID actor, Scope scope) {}

   private CaptureProgress() {}

   static boolean contested(List<Candidate> candidates, BiPredicate<UUID, UUID> allied) {
      List<UUID> sides = candidates.stream().map(c -> c.scope().side()).distinct().toList();
      for (int a = 0; a < sides.size(); a++) {
         for (int b = a + 1; b < sides.size(); b++) {
            if (!allied.test(sides.get(a), sides.get(b))) {
               return true;
            }
         }
      }
      return false;
   }

   static Candidate select(List<Candidate> candidates, Scope incumbent, UUID actor) {
      // Keep the current authorized recipient if possible. If their actor stepped away, another
      // authorized actor of the exact same scope may hold. Never carry a rival's progress.
      return candidates.stream().min(Comparator
         .comparing((Candidate c) -> !c.scope().equals(incumbent))
         .thenComparing(c -> !Objects.equals(c.actor(), actor))
         .thenComparing(Candidate::actor)).orElseThrow();
   }

   static int advance(int held, Scope previous, Scope next, boolean contested, boolean defenders,
                      int stepTicks, int holdTicks) {
      int current = next.equals(previous) ? held : 0;
      if (contested) return current;
      return defenders ? Math.max(0, current - 2) : Math.min(holdTicks, current + stepTicks);
   }

   static boolean ready(Candidate winner, List<Candidate> fresh, BiPredicate<UUID, UUID> allied, boolean defended) {
      return !defended && fresh.contains(winner) && !contested(fresh, allied);
   }
}
