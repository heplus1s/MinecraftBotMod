package dev.societybots.core;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NobleRecruitmentTest {
 @Test void conservativeTracksAndPendingCapacity() {
  assertEquals(4,NobleRecruitment.cap(NobilityLedger.Rank.FREE));
  assertEquals(3,NobleRecruitment.cap(NobilityLedger.Rank.LORD));
  assertEquals(4,NobleRecruitment.cap(NobilityLedger.Rank.KING));
  assertFalse(NobleRecruitment.belowCap(NobilityLedger.Rank.LORD,3));
  assertTrue(NobleRecruitment.belowCap(NobilityLedger.Rank.KING,3));
  for(var rank:NobilityLedger.Rank.values()) {
   assertFalse(NobleRecruitment.belowCap(rank,-1));
   assertFalse(NobleRecruitment.belowCap(rank,4));
  }
 }
}
