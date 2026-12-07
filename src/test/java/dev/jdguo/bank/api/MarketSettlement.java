package dev.jdguo.bank.api;

import java.math.BigInteger;
import java.util.*;

/** Reflection fixture only; never packaged in BotMod. */
public final class MarketSettlement {
 public record TxResult(boolean success, String code) {}
 public record Movement(UUID from, UUID to, String currency, BigInteger amount, String reference) {}
 public static final List<Movement> movements = new ArrayList<>();
 public static final List<String> events = new ArrayList<>();
 public static final Map<UUID,BigInteger> balances = new HashMap<>();
 public static boolean paySucceeds = true, refundSucceeds = true;
 public static boolean unknownPayment;
 private static final Map<String,TxResult> receipts = new HashMap<>();
 public static void reset() { movements.clear(); events.clear(); balances.clear(); receipts.clear(); paySucceeds=true; refundSucceeds=true; unknownPayment=false; }
 public static TxResult transfer(UUID from, UUID to, String currency, BigInteger amount, String reference) {
  movements.add(new Movement(from,to,currency,amount,reference));
  boolean refund=reference.startsWith("botmod:old-home-refund:");
  events.add(refund?"refund":"bank");
  if(unknownPayment&&!refund) return null;
  if(!(refund?refundSucceeds:paySucceeds)) return new TxResult(false,"refused");
  return receipts.computeIfAbsent(reference,key->{
   balances.put(from,balances.getOrDefault(from,BigInteger.valueOf(1000)).subtract(amount));
   balances.put(to,balances.getOrDefault(to,BigInteger.valueOf(1000)).add(amount));
   return new TxResult(true,"ok");
  });
 }
 public static TxResult marketReceipt(String reference) { return receipts.getOrDefault(reference,new TxResult(false,"unrecorded")); }
}
