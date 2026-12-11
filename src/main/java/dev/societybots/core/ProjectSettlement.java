package dev.societybots.core;
import java.math.*;
public final class ProjectSettlement {
 private ProjectSettlement() {}
 public static BigDecimal ratio(int completed,int total) {
  if(total<=0||completed<0||completed>total) throw new IllegalArgumentException("progress");
  // Prices are limited to signed 63-bit integers and project counts to positive Java ints.
  // An upward error < 1e-36 cannot cross the next payout integer; downward
  // rounding would underpay exact cases such as 3 notes * one-third.
  return BigDecimal.valueOf(completed).divide(BigDecimal.valueOf(total),36,RoundingMode.CEILING);
 }
}
