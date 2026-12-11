package dev.societybots.core;
import java.math.*;
import java.util.*;

/** BotMod statistics and mandate policy. Every debit belongs to the bank; statistics cannot create money. */
public final class LordEconomy {
 private LordEconomy() {}
 public enum Status { PENDING, ACTIVE, REVOKING, REVOKED }
 public enum Receipt { PAID, DECLINED, NOT_FOUND, UNKNOWN }
 public record Mandate(UUID id,UUID vassal,UUID liege,int percent,long period,long started,Status status) {
  public Mandate {Objects.requireNonNull(id);Objects.requireNonNull(vassal);Objects.requireNonNull(liege);Objects.requireNonNull(status);
   if(vassal.equals(liege)||percent<5||percent>15||period<1||started<0)throw new IllegalArgumentException("tribute terms");}
  public Mandate status(Status status){return new Mandate(id,vassal,liege,percent,period,started,status);}
 }
 public record Due(UUID operation,UUID mandate,UUID from,UUID to,long start,long end,BigDecimal amount) {
  public Due {if(start<0||end<=start||amount.signum()<=0||from.equals(to))throw new IllegalArgumentException("tribute payment");}
 }
 public interface Bank {
  boolean create(Mandate mandate);boolean revoke(Mandate mandate);
  /** Verified bank net increase for a completed period. When no interval ledger API exists,
   * BotMod may use max(0, end balance - opening balance) from persisted bank balance snapshots.
   * Missing observations are unavailable, never invented income or a zero opening balance. */
  Optional<BigDecimal> netInflow(UUID account,long start,long end);
  Receipt receipt(Due payment);Receipt pay(Due payment);
 }
 public static Mandate pledge(UUID vassal,UUID liege,int rate,long period,long now) {return new Mandate(UUID.randomUUID(),vassal,liege,rate,period,now,Status.PENDING);}
 public static Mandate activate(Mandate mandate,Bank bank){return mandate.status==Status.PENDING&&bank.create(mandate)?mandate.status(Status.ACTIVE):mandate;}
 public static Mandate leave(Mandate mandate,Bank bank) {
  if(mandate.status==Status.REVOKED)return mandate;
  var revoking=mandate.status(Status.REVOKING);return bank.revoke(revoking)?revoking.status(Status.REVOKED):revoking;
 }
 public static Optional<Due> due(Mandate mandate,long periodStart,long now,Bank bank) {
  if(mandate.status!=Status.ACTIVE||periodStart<mandate.started||(periodStart-mandate.started)%mandate.period!=0)return Optional.empty();
  long end=Math.addExact(periodStart,mandate.period);if(now<end)return Optional.empty();
  var net=bank.netInflow(mandate.vassal,periodStart,end);if(net.isEmpty()||net.get().signum()<=0)return Optional.empty();
  BigDecimal amount=net.get().multiply(BigDecimal.valueOf(mandate.percent)).divide(BigDecimal.valueOf(100)).setScale(0,RoundingMode.DOWN);
  if(amount.signum()==0)return Optional.empty();
  UUID op=UUID.nameUUIDFromBytes(("tribute:"+mandate.id+":"+periodStart).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  return Optional.of(new Due(op,mandate.id,mandate.vassal,mandate.liege,periodStart,end,amount));
 }
 /** Only a known NOT_FOUND response may be posted. UNKNOWN never retries an uncertain debit. */
 public static Receipt settle(Due due,Bank bank){var prior=bank.receipt(due);return prior==Receipt.NOT_FOUND?bank.pay(due):prior;}
 public record Buckets(BigDecimal payrollReserve,BigDecimal expansion,BigDecimal fortification) {
  public Buckets {if(payrollReserve.signum()<0||expansion.signum()<0||fortification.signum()<0)throw new IllegalArgumentException("buckets");}
  public BigDecimal total(){return payrollReserve.add(expansion).add(fortification);}
 }
 public static Buckets buckets(BigDecimal actualCash,BigDecimal payrollTarget,BigDecimal expansionTarget) {
  if(actualCash.signum()<0||payrollTarget.signum()<0||expansionTarget.signum()<0)throw new IllegalArgumentException("fund targets");
  var payroll=actualCash.min(payrollTarget);var remaining=actualCash.subtract(payroll);var expansion=remaining.min(expansionTarget);
  return new Buckets(payroll,expansion,remaining.subtract(expansion));
 }
 public static int surplus(int held,int selfUse,int committed,int batchLimit) {
  if(held<0||selfUse<0||committed<0||batchLimit<0)throw new IllegalArgumentException("inventory quota");
  return (int)Math.min(batchLimit,Math.max(0L,(long)held-selfUse-committed));
 }
 public enum Work { MINING, LUMBER, FARMING }
 /** Rotation is deterministic by game day; only idle workers may be assigned by the live scheduler. */
 public static Work schedule(long day,int workerSlot) {return Work.values()[Math.floorMod(day+workerSlot,3)];}
}
