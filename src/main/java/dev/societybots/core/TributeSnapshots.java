package dev.societybots.core;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Observed household balances for one mandate. A boundary's first sample is immutable. */
public final class TributeSnapshots {
 private final Map<Long,BigDecimal> balances=new TreeMap<>();
 public void capture(long boundary,BigDecimal balance) {
  if(boundary<0||balance==null||balance.signum()<0)throw new IllegalArgumentException("balance snapshot");
  balances.putIfAbsent(boundary,balance);
 }
 public boolean contains(long boundary){return balances.containsKey(boundary);}
 public Map<Long,BigDecimal> balances(){return Map.copyOf(balances);}
 public Optional<BigDecimal> netInflow(long start,long end,long now) {
  if(start<0||end<=start||now<end||!contains(start)||!contains(end))return Optional.empty();
  return Optional.of(balances.get(end).subtract(balances.get(start)).max(BigDecimal.ZERO));
 }
}
