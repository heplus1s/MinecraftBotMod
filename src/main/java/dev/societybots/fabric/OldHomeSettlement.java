package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Compensating paid sale. Checkpoints pin the buyer and amount before external effects. */
final class OldHomeSettlement {
   enum Phase { PAYING, PAID, REFUND_PENDING, REFUNDED, SOLD }
   record Payment(UUID buyer, BigInteger amount, Phase phase) {
      Payment {
         if (buyer == null || amount == null || amount.signum() <= 0 || phase == null) throw new IllegalArgumentException("invalid sale payment");
      }
   }
   private OldHomeSettlement() {}
   static String payRef(UUID id) { return "botmod:old-home-pay:" + id; }
   static String refundRef(UUID id) { return "botmod:old-home-refund:" + id; }

   static String sell(UUID id, UUID seller, UUID buyer, BigInteger amount, Supplier<String> eligibility,
                      BooleanSupplier deed, Consumer<Phase> checkpoint) {
      String blocked = eligibility.get();
      if (!"OK".equals(blocked)) return blocked;
      checkpoint.accept(Phase.PAYING);
      var paid = OldHomePayments.transfer(buyer, seller, amount, payRef(id));
      if (paid == OldHomePayments.Result.FAILED) { checkpoint.accept(null); return "PAYMENT_FAILED"; }
      if (paid != OldHomePayments.Result.SUCCESS) return "PAYMENT_UNCERTAIN";
      checkpoint.accept(Phase.PAID);
      boolean transferred;
      try { transferred = deed.getAsBoolean(); }
      catch (RuntimeException | LinkageError failure) { transferred = false; }
      if (transferred) { checkpoint.accept(Phase.SOLD); return "SOLD"; }
      checkpoint.accept(Phase.REFUND_PENDING);
      return refund(id, seller, buyer, amount, checkpoint);
   }

   static String refund(UUID id, UUID seller, UUID buyer, BigInteger amount, Consumer<Phase> checkpoint) {
      if (OldHomePayments.transfer(seller, buyer, amount, refundRef(id)) != OldHomePayments.Result.SUCCESS)
         return "REFUND_PENDING";
      checkpoint.accept(Phase.REFUNDED);
      return "LAND_FAILED_REFUNDED";
   }
}
