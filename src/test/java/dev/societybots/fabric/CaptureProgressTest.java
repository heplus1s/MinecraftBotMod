package dev.societybots.fabric;

import dev.societybots.core.ConquestJournal;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;

final class CaptureProgressTest {
   private static final ConquestJournal.Key PARCEL = new ConquestJournal.Key("minecraft:overworld", 3, -7);
   private static final UUID D = id(5), A = id(6), B = id(7), C = id(8);
   private static final UUID WAR_A = id(41), WAR_B = id(42), WAR_C = id(43);

   public static void main(String[] args) {
      var a = candidate(10, WAR_A, A, A, 80, "TAKE_BOT");
      var aDeputy = candidate(11, WAR_A, A, A, 80, "TAKE_BOT");
      var b = candidate(12, WAR_B, B, B, 80, "TAKE_BOT");
      var c = candidate(13, WAR_C, C, C, 80, "TAKE_BOT");
      BiPredicate<UUID, UUID> incompatible = (left, right) -> false;
      BiPredicate<UUID, UUID> alliedExceptAC = (left, right) -> !(left.equals(A) && right.equals(C) || left.equals(C) && right.equals(A));

      require(!CaptureProgress.contested(List.of(a, aDeputy), incompatible), "same side is not contested");
      require(CaptureProgress.contested(List.of(a, b), incompatible), "neutral/rival sides must pause");
      require(!CaptureProgress.contested(List.of(a, b), alliedExceptAC), "direct allies may coexist");
      require(CaptureProgress.contested(List.of(a, b, c), alliedExceptAC), "allies must be compatible pairwise");
      require(CaptureProgress.select(List.of(b, aDeputy, a), a.scope(), a.actor()).equals(a), "keep present incumbent actor");
      require(CaptureProgress.select(List.of(b, aDeputy), a.scope(), a.actor()).equals(aDeputy), "same scope may replace actor");

      require(CaptureProgress.advance(595, a.scope(), a.scope(), true, false, 5, 600) == 595, "freeze near capture");
      require(CaptureProgress.advance(595, a.scope(), a.scope(), false, true, 5, 600) == 593, "defenders reverse meter");
      require(CaptureProgress.advance(595, a.scope(), aDeputy.scope(), false, false, 5, 600) == 600, "deputy can finish same scope");
      for (var rival : List.of(b, candidate(11, WAR_B, A, A, 80, "TAKE_BOT"),
         candidate(11, WAR_A, A, C, 80, "TAKE_BOT"), candidate(11, WAR_A, A, A, 81, "TAKE_BOT"),
         candidate(11, WAR_A, A, A, 80, "OCCUPY_HUMAN"))) {
         require(CaptureProgress.advance(600, a.scope(), rival.scope(), false, false, 5, 600) == 5, "changed contest scope cannot inherit");
      }
      var reclaimedOwner = new CaptureProgress.Scope(PARCEL, id(99), WAR_A, A, A, 80, "TAKE_BOT");
      require(CaptureProgress.advance(595, a.scope(), reclaimedOwner, false, false, 5, 600) == 5, "changed owner cannot inherit");

      require(CaptureProgress.ready(a, List.of(a, aDeputy), incompatible, false), "fresh uncontested confirmed");
      require(!CaptureProgress.ready(a, List.of(a, b), incompatible, false), "late-arriving rival vetoes completion");
      require(!CaptureProgress.ready(a, List.of(a), incompatible, true), "late defender vetoes completion");
      require(!CaptureProgress.ready(a, List.of(aDeputy), incompatible, false), "departed actor cannot finalize");
      require(!CaptureProgress.ready(a, List.of(new CaptureProgress.Candidate(a.actor(), reclaimedOwner)), incompatible, false),
         "fresh ownership mismatch vetoes same actor");
      System.out.println("REBUILT_CAPTURE_PROGRESS_POLICY_PASS");
   }

   private static UUID id(int value) {
      return new UUID(0, value);
   }

   private static CaptureProgress.Candidate candidate(int actor, UUID war, UUID side, UUID holder, long anchor, String mode) {
      return new CaptureProgress.Candidate(id(actor), new CaptureProgress.Scope(PARCEL, D, war, side, holder, anchor, mode));
   }

   private static void require(boolean passes, String diagnosis) {
      if (!passes) throw new AssertionError(diagnosis);
   }
}
