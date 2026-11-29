package dev.societybots.core;

import java.util.UUID;

public final class OwnershipRules {
   private OwnershipRules() {
   }

   public static boolean formalEmployer(OwnershipRules.Role var0) {
      return var0 == OwnershipRules.Role.HUMAN || var0 == OwnershipRules.Role.INDEPENDENT;
   }

   public static boolean lightEmployer(OwnershipRules.Role var0) {
      return formalEmployer(var0) || var0 == OwnershipRules.Role.WAGED;
   }

   public static OwnershipRules.Role forScheme(Employment.Scheme var0) {
      if (var0 == null) {
         return OwnershipRules.Role.UNKNOWN;
      } else {
         return switch (var0) {
            case BUYOUT -> OwnershipRules.Role.BUYOUT;
            case WAGED -> OwnershipRules.Role.WAGED;
            case INDEPENDENT -> OwnershipRules.Role.INDEPENDENT;
         };
      }
   }

   public static OwnershipRules.Result admission(OwnershipRules.Role var0, OwnershipRules.Transfer var1, boolean var2, boolean var3) {
      if (var0 != OwnershipRules.Role.INDEPENDENT || var1 == null) {
         return OwnershipRules.Result.NOT_INDEPENDENT;
      } else if (var2) {
         return OwnershipRules.Result.FORMAL_DEPENDENTS;
      } else {
         return var1 == OwnershipRules.Transfer.BUY_FORMAL && var3 ? OwnershipRules.Result.LIGHT_DEPENDENTS : OwnershipRules.Result.ALLOWED;
      }
   }

   public static OwnershipRules.Result formalTransfer(
      UUID var0, OwnershipRules.Role var1, UUID var2, OwnershipRules.Role var3, OwnershipRules.Transfer var4, boolean var5, boolean var6
   ) {
      return var0 != null && var2 != null && !var0.equals(var2) && formalEmployer(var1)
         ? admission(var3, var4, var5, var6)
         : OwnershipRules.Result.NOT_EMPLOYER;
   }

   public static enum Result {
      ALLOWED,
      NOT_EMPLOYER,
      NOT_INDEPENDENT,
      FORMAL_DEPENDENTS,
      LIGHT_DEPENDENTS;
   }

   public static enum Role {
      HUMAN,
      INDEPENDENT,
      WAGED,
      BUYOUT,
      LIGHT,
      UNKNOWN;
   }

   public static enum Transfer {
      HIRE_FORMAL,
      BUY_FORMAL;
   }
}
