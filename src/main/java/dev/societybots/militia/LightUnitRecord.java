package dev.societybots.militia;

import java.util.UUID;

public record LightUnitRecord(
   LightUnitRecord.Status status, UUID captor, long captureUntil, LightUnitRecord.Status departingTo, UUID debtOwner, UUID debtContract, long debtPeriod
) {
   public static final LightUnitRecord OWNED = new LightUnitRecord(LightUnitRecord.Status.OWNED, null, 0L, null, null, null, 0L);

   public LightUnitRecord(
      LightUnitRecord.Status status, UUID captor, long captureUntil, LightUnitRecord.Status departingTo, UUID debtOwner, UUID debtContract, long debtPeriod
   ) {
      if (status != null
         && captureUntil >= 0L
         && debtPeriod >= 0L
         && status == LightUnitRecord.Status.CAPTURED == (captor != null && captureUntil > 0L)
         && (captor != null || captureUntil == 0L)
         && debtOwner == null == (debtContract == null)
         && debtOwner == null == (debtPeriod == 0L)
         && (
            departingTo == null
               || status == LightUnitRecord.Status.OWNED
                  && departingTo != LightUnitRecord.Status.OWNED
                  && departingTo != LightUnitRecord.Status.CAPTURED
                  && departingTo != LightUnitRecord.Status.DEAD
         )) {
         this.captor = captor;
         this.captureUntil = captureUntil;
         this.debtContract = debtContract;
         this.debtOwner = debtOwner;
         this.debtPeriod = debtPeriod;
         this.departingTo = departingTo;
         this.status = status;
      } else {
         throw new IllegalArgumentException("unit campaign state");
      }
   }

   public boolean hostile() {
      return this.status == LightUnitRecord.Status.DESERTER || this.status == LightUnitRecord.Status.BANDIT;
   }

   public LightUnitRecord change(LightUnitRecord.Status var1, UUID var2, long var3) {
      return new LightUnitRecord(var1, var2, var3, null, this.debtOwner, this.debtContract, this.debtPeriod);
   }

   public LightUnitRecord leave(LightUnitRecord.Status var1, UUID var2, UUID var3, long var4) {
      return new LightUnitRecord(
         this.status, null, 0L, var1, var4 > 0L ? var2 : this.debtOwner, var4 > 0L ? var3 : this.debtContract, var4 > 0L ? var4 : this.debtPeriod
      );
   }

   public static enum Status {
      OWNED,
      FREE_CIVILIAN,
      DESERTER,
      BANDIT,
      CAPTURED,
      DEAD;
   }
}
