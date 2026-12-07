package dev.societybots.core;
/** Conservative personal worker caps: FREE retains 4; LORD reserves capacity at 3;
 * KING retains 4. All existing residence, savings, payroll and purchase gates apply. */
public final class NobleRecruitment {
 private NobleRecruitment() {}
 public static int cap(NobilityLedger.Rank rank) {
  return switch (rank) { case FREE, KING -> 4; case LORD -> 3; };
 }
 public static boolean belowCap(NobilityLedger.Rank rank, long ownedOrPending) {
  return ownedOrPending >= 0 && ownedOrPending < cap(rank);
 }
}
