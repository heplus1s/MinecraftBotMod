package dev.societybots.fabric;

import com.mojang.authlib.GameProfile;
import dev.societybots.core.Employment;
import dev.societybots.core.OwnershipRules;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.Roster;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

public final class LightBuyerAccess {
   private LightBuyerAccess() {
   }

   public static boolean independent(MinecraftServer var0, UUID var1) {
      return eligible(var0, var1, false);
   }

   public static boolean mayMaintainTeam(MinecraftServer var0, UUID var1) {
      return eligible(var0, var1, true);
   }

   private static boolean eligible(MinecraftServer var0, UUID var1, boolean var2) {
      if (var0 != null && var1 != null && var0.isOnThread()) {
         Roster.Bot var3 = BotLifecycle.entries(var0).stream().filter(var1x -> var1x.id().equals(var1)).findFirst().orElse(null);
         if (var3 != null && !var0.getPlayerManager().isOperator(new GameProfile(var1, var3.name()))) {
            ServerPlayerEntity var4 = var0.getPlayerManager().getPlayer(var1);
            if (var4 != null && SocietyBotsMod.ordinaryStamp(var4) == null) {
               return false;
            } else {
               try {
                  PayrollJournal var5 = LiveHiring.read(var0);
                  Employment.Scheme var6 = LiveHiring.employment(var5, var1).scheme();
                  return !var5.dismissalCleanupPending(var1)
                     && (
                        var6 == Employment.Scheme.INDEPENDENT
                           || var2 && OwnershipRules.lightEmployer(OwnershipRules.forScheme(var6)) && !OwnershipGate.hasFormal(var0, var5, var1)
                     )
                     && !LiveRedemption.locked(var0, var1)
                     && !LiveBuyout.locked(var0, var1);
               } catch (IllegalArgumentException | IOException var7) {
                  return false;
               }
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean isFormalIdentity(MinecraftServer var0, UUID var1) {
      return BotLifecycle.entries(var0).stream().anyMatch(var1x -> var1x.id().equals(var1));
   }

   public static String registeredName(MinecraftServer var0, UUID var1) {
      return BotLifecycle.entries(var0).stream().filter(var1x -> var1x.id().equals(var1)).map(var0x -> var0x.name()).findFirst().orElse("工头");
   }

   public static boolean liveIndependent(ServerPlayerEntity var0) {
      return var0 != null && var0.getServer() != null && SocietyBotsMod.ordinaryStamp(var0) != null && independent(var0.getServer(), var0.getUuid());
   }
}
