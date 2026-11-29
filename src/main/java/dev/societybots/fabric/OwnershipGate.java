package dev.societybots.fabric;

import dev.societybots.core.BuyoutJournal;
import dev.societybots.core.Employment;
import dev.societybots.core.OwnershipRules;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.Roster;
import dev.societybots.core.StaffTrade;
import dev.societybots.militia.LightUnitEconomy;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

final class OwnershipGate {
   private OwnershipGate() {
   }

   static boolean hasFormal(MinecraftServer var0, PayrollJournal var1, UUID var2) throws IOException {
      if (var1.entries()
         .stream()
         .map(var0x -> var0x.agreement())
         .anyMatch(var1x -> var2.equals(var1x.employer()) && var1x.scheme() != Employment.Scheme.INDEPENDENT)) {
         return true;
      } else {
         BuyoutJournal var3 = LiveBuyout.journal(var0);

         for (Roster.Bot var4 : BotLifecycle.entries(var0)) {
            Optional var6 = var3.pending(var4.id());
            if (var6.isPresent() && var2.equals(((StaffTrade.BuyoutCheckout)var6.get()).pending().employer())) {
               return true;
            }
         }

         return false;
      }
   }

   static OwnershipRules.Result admission(MinecraftServer var0, PayrollJournal var1, UUID var2, OwnershipRules.Transfer var3) throws IOException {
      OwnershipRules.Role var4 = OwnershipRules.forScheme(LiveHiring.employment(var1, var2).scheme());
      return var4 != OwnershipRules.Role.INDEPENDENT
         ? OwnershipRules.Result.NOT_INDEPENDENT
         : OwnershipRules.admission(
            var4, var3, hasFormal(var0, var1, var2), var3 == OwnershipRules.Transfer.BUY_FORMAL && LightUnitEconomy.hasOwnedOrPending(var0, var2)
         );
   }

   static OwnershipRules.Result formal(MinecraftServer var0, PayrollJournal var1, ServerPlayerEntity var2, UUID var3, OwnershipRules.Transfer var4) throws IOException {
      if (var2 != null && var0.getPlayerManager().getPlayer(var2.getUuid()) == var2) {
         OwnershipRules.Role var5;
         if (LiveHiring.human(var2)) {
            var5 = OwnershipRules.Role.HUMAN;
         } else {
            if (!SocietyBotsMod.isRegisteredOrdinary(var2)
               || LiveBuyout.locked(var0, var2.getUuid())
               || LiveRedemption.locked(var0, var2.getUuid())
               || var1.dismissalCleanupPending(var2.getUuid())) {
               return OwnershipRules.Result.NOT_EMPLOYER;
            }

            var5 = OwnershipRules.forScheme(LiveHiring.employment(var1, var2.getUuid()).scheme());
         }

         return formal(var0, var1, var2.getUuid(), var5, var3, var4);
      } else {
         return OwnershipRules.Result.NOT_EMPLOYER;
      }
   }

   static OwnershipRules.Result formal(MinecraftServer var0, PayrollJournal var1, UUID var2, OwnershipRules.Role var3, UUID var4, OwnershipRules.Transfer var5) throws IOException {
      return var2 != null && var4 != null && !var2.equals(var4) && OwnershipRules.formalEmployer(var3)
         ? admission(var0, var1, var4, var5)
         : OwnershipRules.Result.NOT_EMPLOYER;
   }

   static String denial(OwnershipRules.Result var0) {
      return switch (var0) {
         case ALLOWED -> "";
         case NOT_EMPLOYER -> "只有真人或独立正式 Bot 可以签正式雇佣/买断。";
         case NOT_INDEPENDENT -> "只有独立正式 Bot 可以签入新的正式合同。";
         case FORMAL_DEPENDENTS -> "这位 Bot 有直属正式下属或未结交割，不能再被雇佣或买断。";
         case LIGHT_DEPENDENTS -> "这位 Bot 带有轻量团队，只能受雇，不能被买断。";
      };
   }
}
