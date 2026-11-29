package dev.societybots.fabric;

import dev.societybots.core.TerritoryTransferJournal.Change;
import dev.societybots.core.TerritoryTransferJournal.Parcel;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

final class WarLandBridge {
   private static final String CLASS = "dev.jdguo.land.api.LandApi";

   private WarLandBridge() {
   }

   private static Class<?> api() throws ClassNotFoundException {
      return Class.forName("dev.jdguo.land.api.LandApi");
   }

   private static Method method(String var0, Class<?>... var1) {
      if (!FabricLoader.getInstance().isModLoaded("landmod")) {
         return null;
      } else {
         try {
            return api().getMethod(var0, var1);
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var2) {
            return null;
         }
      }
   }

   static boolean accessible() {
      return WarLandBridge.Access.OWNER != null;
   }

   static UUID owner(ServerWorld var0, BlockPos var1) {
      if (WarLandBridge.Access.OWNER != null && WorkWalk.loaded(var0, var1)) {
         try {
            return (UUID)WarLandBridge.Access.OWNER.invoke(null, var0, var1);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var2) {
            return null;
         }
      } else {
         return null;
      }
   }

   static UUID recordedOwner(MinecraftServer var0, String var1, int var2, int var3) {
      if (WarLandBridge.Access.TITLE != null && var0 != null && var0.isOnThread()) {
         try {
            Object var4 = WarLandBridge.Access.TITLE.invoke(null, var0, var1, var2, var3);
            return var4 == null ? null : (UUID)var4.getClass().getMethod("owner").invoke(var4);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var5) {
            return null;
         }
      } else {
         return null;
      }
   }

   static int count(MinecraftServer var0, UUID var1) {
      if (WarLandBridge.Access.COUNT == null) {
         return -1;
      } else {
         try {
            return (Integer)WarLandBridge.Access.COUNT.invoke(null, var0, var1);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var2) {
            return -1;
         }
      }
   }

   static String capture(ServerPlayerEntity var0, ServerWorld var1, BlockPos var2, UUID var3, UUID var4) {
      if (WarLandBridge.Access.CAPTURE == null) {
         return "rejected:missing_bridge";
      } else {
         try {
            return (String)WarLandBridge.Access.CAPTURE.invoke(null, var0, var1, var2, var3, var4);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var5) {
            return "pending";
         }
      }
   }

   static UUID confirmedOwner(MinecraftServer server, Parcel parcel) {
      if (Access.CONFIRMED_OWNER == null || server == null || !server.isOnThread()) return null;
      try {
         return (UUID)Access.CONFIRMED_OWNER.invoke(null, server, parcel.dimension(), parcel.chunkX(), parcel.chunkZ());
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
         return null;
      }
   }

   static boolean confirmed(MinecraftServer server, Change intent) {
      if (Access.CONFIRMED_TRANSFER == null || server == null || !server.isOnThread()) return false;
      Parcel parcel = intent.parcel();
      try {
         return Boolean.TRUE.equals(Access.CONFIRMED_TRANSFER.invoke(null, server, parcel.dimension(),
                 parcel.chunkX(), parcel.chunkZ(), intent.oldOwner(), intent.winner(), intent.operation()));
      } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
         return false;
      }
   }

   private static boolean hook(String var0, String var1, WarLandBridge.Query var2) {
      if (!FabricLoader.getInstance().isModLoaded("landmod")) {
         return false;
      } else {
         try {
            Class var3 = Class.forName("dev.jdguo.land.api.LandApi$" + var0);
            Object var4 = Proxy.newProxyInstance(var3.getClassLoader(), new Class[]{var3}, (var1x, var2x, var3x) -> {
               if (var2x.getDeclaringClass() != Object.class) {
                  try {
                     return var2.test(var3x);
                  } catch (LinkageError | RuntimeException var5x) {
                     return false;
                  }
               } else {
                  String var4x;
                  switch ((var4x = var2x.getName()).hashCode()) {
                     case -1295482945:
                        if (var4x.equals("equals")) {
                           return var1x == var3x[0];
                        }
                        break;
                     case 147696667:
                        if (var4x.equals("hashCode")) {
                           return System.identityHashCode(var1x);
                        }
                  }

                  return "SocietyBots verified war bridge";
               }
            });
            return Boolean.TRUE.equals(api().getMethod(var1, var3).invoke(null, var4));
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var5) {
            return false;
         }
      }
   }

   static void install() {
      hook("OfflineBotSaveProof", "registerOfflineBotSaveProof", args ->
         OfflineBotSaveEvidence.hasVerifiedFakeSaves((MinecraftServer)args[0], (UUID)args[1]));
      hook("BeforeOwnerChange", "registerBeforeOwnerChange", args -> TerritoryTransferCleanup.before(
         (MinecraftServer)args[0], (String)args[1], (Integer)args[2], (Integer)args[3],
         (UUID)args[4], (UUID)args[5], (UUID)args[6]));
      hook("AfterOwnerChange", "registerAfterOwnerChange", args -> TerritoryTransferCleanup.after(
         (MinecraftServer)args[0], (String)args[1], (Integer)args[2], (Integer)args[3],
         (UUID)args[4], (UUID)args[5], (UUID)args[6]));
      hook(
         "WarBreak",
         "registerWarBreak",
         var0 -> LiveWars.mayBreak((ServerPlayerEntity)var0[0], (ServerWorld)var0[1], (BlockPos)var0[2], (UUID)var0[3], (BlockState)var0[4])
      );
      hook(
         "WarCapture",
         "registerWarCapture",
         var0 -> LiveWars.authorizeConquest((ServerPlayerEntity)var0[0], (ServerWorld)var0[1], (BlockPos)var0[2], (UUID)var0[3], (UUID)var0[4])
      );
      hook(
         "OccupationBuildGuard",
         "registerOccupationBuildGuard",
         var0 -> LiveWars.denyHumanBuild((ServerPlayerEntity)var0[0], (ServerWorld)var0[1], (BlockPos)var0[2])
      );
   }

   private static final class Access {
      static final Method OWNER = WarLandBridge.method("getClaimOwner", ServerWorld.class, BlockPos.class);
      static final Method COUNT = WarLandBridge.method("ownedChunkCount", MinecraftServer.class, UUID.class);
      static final Method TITLE = WarLandBridge.method("claimAt", MinecraftServer.class, String.class, int.class, int.class);
      static final Method CONFIRMED_OWNER = WarLandBridge.method("confirmedClaimOwner",
         MinecraftServer.class, String.class, int.class, int.class);
      static final Method CONFIRMED_TRANSFER = WarLandBridge.method("confirmedWarTransfer",
         MinecraftServer.class, String.class, int.class, int.class, UUID.class, UUID.class, UUID.class);
      static final Method CAPTURE = WarLandBridge.method(
         "transferBotClaimOwner", ServerPlayerEntity.class, ServerWorld.class, BlockPos.class, UUID.class, UUID.class
      );
   }

   interface Query {
      boolean test(Object[] var1);
   }
}
