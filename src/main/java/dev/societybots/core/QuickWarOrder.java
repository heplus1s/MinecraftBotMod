package dev.societybots.core;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class QuickWarOrder {
   private static final String ACTION = "(跟随|坚守(?:此地)?|冲锋|停火|撤退)";
   private static final Pattern GROUP = Pattern.compile("(全军|近战|射手)[ \\t，,:：]*(跟随|坚守(?:此地)?|冲锋|停火|撤退)");
   private static final Pattern NAMED = Pattern.compile("[@＠]?([A-Za-z0-9_]{1,16})(?:[ \\t，,:：]+|(?=[\\p{IsHan}]))(跟随|坚守(?:此地)?|冲锋|停火|撤退)");

   private QuickWarOrder() {
   }

   public static Optional<QuickWarOrder.Intent> parse(String var0) {
      if (var0 != null && var0.length() <= 64 && var0.indexOf(10) < 0 && var0.indexOf(13) < 0) {
         String var1 = var0.strip();
         Matcher var2 = GROUP.matcher(var1);
         if (!var2.matches()) {
            Matcher var5 = NAMED.matcher(var1);
            return !var5.matches()
               ? Optional.empty()
               : Optional.of(new QuickWarOrder.Intent(QuickWarOrder.Target.OFFICER, var5.group(1).toLowerCase(Locale.ROOT), action(var5.group(2))));
         } else {
            QuickWarOrder.Target var10000;
            label30: {
               String var4;
               switch ((var4 = var2.group(1)).hashCode()) {
                  case 755399:
                     if (var4.equals("射手")) {
                        var10000 = QuickWarOrder.Target.RANGED;
                        break label30;
                     }
                     break;
                  case 1166439:
                     if (var4.equals("近战")) {
                        var10000 = QuickWarOrder.Target.MELEE;
                        break label30;
                     }
               }

               var10000 = QuickWarOrder.Target.ALL;
            }

            QuickWarOrder.Target var3 = var10000;
            return Optional.of(new QuickWarOrder.Intent(var3, null, action(var2.group(2))));
         }
      } else {
         return Optional.empty();
      }
   }

   private static QuickWarOrder.Action action(String var0) {
      switch (var0.hashCode()) {
         case 666511:
            if (!var0.equals("停火")) {
               throw new IllegalArgumentException("unknown order");
            }

            return QuickWarOrder.Action.CEASEFIRE;
         case 686489:
            if (!var0.equals("冲锋")) {
               throw new IllegalArgumentException("unknown order");
            }

            return QuickWarOrder.Action.CHARGE;
         case 716654:
            if (!var0.equals("坚守")) {
               throw new IllegalArgumentException("unknown order");
            }
            break;
         case 835548:
            if (!var0.equals("撤退")) {
               throw new IllegalArgumentException("unknown order");
            }

            return QuickWarOrder.Action.WITHDRAW;
         case 1164432:
            if (!var0.equals("跟随")) {
               throw new IllegalArgumentException("unknown order");
            }

            return QuickWarOrder.Action.FOLLOW;
         case 689579066:
            if (!var0.equals("坚守此地")) {
               throw new IllegalArgumentException("unknown order");
            }
            break;
         default:
            throw new IllegalArgumentException("unknown order");
      }

      return QuickWarOrder.Action.HOLD;
   }

   public static boolean dispatch(UUID var0, UUID var1, UUID var2, UUID var3, boolean var4) {
      if (var0 == null || var1 == null || var2 == null) {
         return false;
      } else {
         return var1.equals(var0) ? var3 == null && var1.equals(var2) : var4 && Objects.equals(var0, var3) && var2.equals(var3) && !var3.equals(var1);
      }
   }

   public static enum Action {
      FOLLOW,
      HOLD,
      CHARGE,
      CEASEFIRE,
      WITHDRAW;
   }

   public record Intent(QuickWarOrder.Target target, String officer, QuickWarOrder.Action action) {
   }

   public record State(QuickWarOrder.Action posture, boolean ceasefire) {
      public static final QuickWarOrder.State DEFAULT = new QuickWarOrder.State(QuickWarOrder.Action.CHARGE, false);

      public QuickWarOrder.State apply(QuickWarOrder.Action var1) {
         return switch (var1) {
            case CHARGE -> DEFAULT;
            case CEASEFIRE -> new QuickWarOrder.State(this.posture, true);
            case WITHDRAW -> new QuickWarOrder.State(var1, true);
            default -> new QuickWarOrder.State(var1, this.ceasefire);
         };
      }

      public boolean advances() {
         return this.posture == QuickWarOrder.Action.CHARGE && !this.ceasefire;
      }

      public boolean attacks() {
         return this.posture == QuickWarOrder.Action.CHARGE || this.posture == QuickWarOrder.Action.HOLD;
      }

      public boolean fire() {
         return this.attacks() && !this.ceasefire;
      }
   }

   public static enum Target {
      ALL,
      MELEE,
      RANGED,
      OFFICER;
   }
}
