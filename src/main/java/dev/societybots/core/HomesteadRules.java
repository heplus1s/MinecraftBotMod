package dev.societybots.core;

import java.math.BigDecimal;
import java.math.BigInteger;

public final class HomesteadRules {
   private HomesteadRules() {
   }

   public static int checkedSide(int var0) {
      if (var0 >= 1 && var0 <= 3) {
         return var0;
      } else {
         throw new IllegalArgumentException("starter parcel above autonomous cap");
      }
   }

   public static int[] chunks(int var0, int var1, int var2) {
      checkedSide(var2);
      int[] var3 = new int[var2 * var2 * 2];
      int var4 = 0;
      int var5 = -var2 / 2;
      int var6 = var5 + var2;

      for (int var7 = var5; var7 < var6; var7++) {
         for (int var8 = var5; var8 < var6; var8++) {
            var3[var4++] = Math.addExact(var0, var7);
            var3[var4++] = Math.addExact(var1, var8);
         }
      }

      return var3;
   }

   public static boolean covers(BigDecimal var0, BigInteger var1, BigDecimal var2, BigDecimal var3) {
      return var0 != null
         && var1 != null
         && var1.signum() > 0
         && var2 != null
         && var2.signum() > 0
         && var3 != null
         && var3.signum() >= 0
         && var0.compareTo(new BigDecimal(var1).add(var2).add(var3)) > 0;
   }
}
