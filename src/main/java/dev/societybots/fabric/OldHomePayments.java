package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.UUID;

/** Reflection only; a non-null result is never treated as a payment receipt. */
final class OldHomePayments {
   enum Result { SUCCESS, FAILED, UNKNOWN }
   private OldHomePayments() {}

   static Result transfer(UUID from, UUID to, BigInteger amount, String reference) {
      try {
         Object reply = Class.forName("dev.jdguo.bank.api.MarketSettlement")
            .getMethod("transfer", UUID.class, UUID.class, String.class, BigInteger.class, String.class)
            .invoke(null, from, to, "note", amount, reference);
         if (reply == null) return Result.UNKNOWN;
         Object success = reply.getClass().getMethod("success").invoke(reply);
         return Boolean.TRUE.equals(success) ? Result.SUCCESS : Boolean.FALSE.equals(success) ? Result.FAILED : Result.UNKNOWN;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return Result.UNKNOWN;
      }
   }

   // Used only to reconcile an interrupted payment, through the existing Bank receipt API.
   static Result receipt(String reference) {
      try {
         Object reply = Class.forName("dev.jdguo.bank.api.MarketSettlement")
            .getMethod("marketReceipt", String.class).invoke(null, reference);
         if (reply == null) return Result.UNKNOWN;
         if (Boolean.TRUE.equals(reply.getClass().getMethod("success").invoke(reply))) return Result.SUCCESS;
         return "unrecorded".equals(reply.getClass().getMethod("code").invoke(reply)) ? Result.FAILED : Result.UNKNOWN;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return Result.UNKNOWN;
      }
   }
}
