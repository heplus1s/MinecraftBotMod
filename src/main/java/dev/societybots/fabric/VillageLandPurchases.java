package dev.societybots.fabric;

import dev.societybots.core.Employment;
import dev.societybots.core.HomesteadRules;
import java.io.BufferedReader;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

final class VillageLandPurchases {
   private static final String CURRENCY = "note";
   private static final Logger LOG = System.getLogger("societybots-homestead");

   private VillageLandPurchases() {
   }

   static boolean owns(ServerWorld var0, UUID var1, BlockPos var2) {
      return LandAuthority.ownsTitle(var0, var1, var2);
   }

   static BlockPos pendingCenter(ServerWorld var0, UUID var1) {
      return pendingCenter(var0, var1, VillageLandPurchases.Scope.HOMESTEAD);
   }

   static BlockPos pendingResidenceCenter(ServerWorld var0, UUID var1) {
      return pendingCenter(var0, var1, VillageLandPurchases.Scope.RESIDENCE);
   }

   private static BlockPos pendingCenter(ServerWorld var0, UUID var1, VillageLandPurchases.Scope var2) {
      try {
         VillageLandPurchases.Intent var3 = read(var0, var1, var2);
         return var3 != null && var3.dimension.equals(dimension(var0)) ? var3.anchor : null;
      } catch (RuntimeException | IOException var4) {
         return null;
      }
   }

   static boolean approved(ServerWorld var0, UUID var1, BlockPos var2) {
      return approved(var0, var1, var2, VillageLandPurchases.Scope.HOMESTEAD);
   }

   static boolean residenceApproved(ServerWorld var0, UUID var1, BlockPos var2) {
      return approved(var0, var1, var2, VillageLandPurchases.Scope.RESIDENCE);
   }

   private static boolean approved(ServerWorld var0, UUID var1, BlockPos var2, VillageLandPurchases.Scope var3) {
      try {
         if (!bankReady(var0)) {
            return false;
         } else {
            VillageLandPurchases.Intent var4 = read(var0, var1, var3);
            return var4 != null
               && var4.anchor.equals(var2)
               && var4.dimension.equals(dimension(var0))
               && "applied".equals(status(var0, ref(var1, var3)))
               && receipt("market-pay:" + ref(var1, var3))
               && allOwned(var0, var1, var2, var4.side);
         }
      } catch (ReflectiveOperationException | LinkageError | RuntimeException | IOException var5) {
         return false;
      }
   }

   static boolean acquire(ServerWorld var0, UUID var1, BlockPos var2, BigDecimal var3, BigDecimal var4) {
      return acquire(var0, var1, var2, var3, var4, VillageLandPurchases.Scope.HOMESTEAD);
   }

   static boolean acquireResidence(ServerWorld var0, UUID var1, BlockPos var2, BigDecimal var3, BigDecimal var4) {
      return acquire(var0, var1, var2, var3, var4, VillageLandPurchases.Scope.RESIDENCE);
   }

   private static boolean acquire(ServerWorld var0, UUID var1, BlockPos var2, BigDecimal var3, BigDecimal var4, VillageLandPurchases.Scope var5) {
      if (var0 != null
         && var1 != null
         && var2 != null
         && var3 != null
         && var4 != null
         && var3.signum() > 0
         && var4.signum() >= 0
         && var0.getServer().isOnThread()) {
         MinecraftServer var6 = var0.getServer();
         ServerPlayerEntity var7 = var6.getPlayerManager().getPlayer(var1);
         if (var5 == VillageLandPurchases.Scope.HOMESTEAD
            ? LightBuyerAccess.liveIndependent(var7) && LiveNobility.mayLead(var6, var1)
            : liveWaged(var7) || LightBuyerAccess.liveIndependent(var7)) {
            if (FabricLoader.getInstance().isModLoaded("landmod") && FabricLoader.getInstance().isModLoaded("bankmod")) {
               try {
                  if (!bankReady(var0)) {
                     return false;
                  }

                  String var8 = ref(var1, var5);
                  String var9 = "market-pay:" + var8;
                  String var10 = "refund:" + var8;
                  VillageLandPurchases.Intent var11 = read(var0, var1, var5);
                  if (var11 != null && (!var11.anchor.equals(var2) || !var11.dimension.equals(dimension(var0)))) {
                     return false;
                  }

                  if (receipt(var10)) {
                     return false;
                  }

                  String var12 = status(var0, var8);
                  if ("applied".equals(var12)) {
                     if (var11 != null && receipt(var9) && allOwned(var0, var1, var2, var11.side)) {
                        return true;
                     }

                     return false;
                  }

                  if (!"missing".equals(var12) && !"pending".equals(var12)) {
                     return false;
                  }

                  int var13 = var11 != null ? var11.side : claimSide(var5, settings());
                  int[] var14 = selection(var2, var13);
                  boolean var15 = receipt(var9);
                  if (var11 == null) {
                     if (var15 || !"missing".equals(var12) || !safeSelection(var0, var1, var2, var13) || !check(var0, var1, var14)) {
                        return false;
                     }

                     BigInteger var16 = fee(var13, settings());
                     if (!affords(var0, var1, var16, var3, var4)) {
                        return false;
                     }

                     var11 = new VillageLandPurchases.Intent(dimension(var0), var2.toImmutable(), var16, var3, var4, var13);
                     save(var0, var1, var11, var5);
                  }

                  if (!var15) {
                     if (!"missing".equals(var12)
                        || !safeSelection(var0, var1, var2, var13)
                        || !check(var0, var1, var14)
                        || !affords(var0, var1, var11.fee, var3.max(var11.job), var4.max(var11.reserve))) {
                        return false;
                     }

                     if (!movement("creditLandGrant", var1, var11.fee, var9)) {
                        return false;
                     }
                  }

                  if ("missing".equals(var12) && (!safeSelection(var0, var1, var2, var13) || !check(var0, var1, var14))) {
                     return false;
                  }

                  String var18 = (String)land()
                     .getMethod("initialGrant", MinecraftServer.class, UUID.class, String.class, int[].class, String.class)
                     .invoke(null, var6, var1, dimension(var0), var14, var8);
                  if (var18.equals("applied")) {
                     return allOwned(var0, var1, var2, var11.side);
                  }

                  if (var18.startsWith("rejected:") && status(var0, var8).equals("missing")) {
                     movement("refundLandGrant", var1, var11.fee, var10);
                  }
               } catch (ReflectiveOperationException | LinkageError | RuntimeException | IOException var17) {
                  LOG.log(Level.WARNING, "领地家园购地未确认；保留原售单，不自动二次结算。", var17);
               }

               return false;
            } else {
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean safeSelection(ServerWorld var0, UUID var1, BlockPos var2, int var3) {
      int[] var4 = selection(var2, var3);

      for (byte var5 = 0; var5 < var4.length; var5 += 2) {
         BlockPos var6 = new BlockPos(var4[var5] * 16 + 8, var2.getY(), var4[var5 + 1] * 16 + 8);
         if (!LandAuthority.mayPlacePublicRemains(var0, var1, var6)) {
            return false;
         }
      }

      return true;
   }

   private static boolean allOwned(ServerWorld var0, UUID var1, BlockPos var2, int var3) {
      int[] var4 = selection(var2, var3);

      for (byte var5 = 0; var5 < var4.length; var5 += 2) {
         if (!owns(var0, var1, new BlockPos(var4[var5] * 16 + 8, var2.getY(), var4[var5 + 1] * 16 + 8))) {
            return false;
         }
      }

      return true;
   }

   static int[] selection(BlockPos var0) {
      return selection(var0, 3);
   }

   static int[] selection(BlockPos var0, int var1) {
      return HomesteadRules.chunks(var0.getX() >> 4, var0.getZ() >> 4, var1);
   }

   private static String ref(UUID var0, VillageLandPurchases.Scope var1) {
      return (var1 == VillageLandPurchases.Scope.RESIDENCE ? "societybots-personal-residence-v1:" : "societybots-homestead-v1:") + var0;
   }

   private static boolean liveWaged(ServerPlayerEntity var0) {
      if (var0 != null && var0.isAlive() && SocietyBotsMod.isRegisteredOrdinary(var0)) {
         MinecraftServer var1 = var0.getServer();
         UUID var2 = var0.getUuid();

         try {
            return LightBuyerAccess.mayMaintainTeam(var1, var2) && LiveHiring.employment(LiveHiring.read(var1), var2).scheme() == Employment.Scheme.WAGED;
         } catch (IllegalArgumentException | IOException var3) {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean bankReady(ServerWorld var0) throws ReflectiveOperationException {
      Class var1 = Class.forName("dev.jdguo.bank.persistence.BankRuntime");
      return var1.getField("server").get(null) == var0.getServer() && var1.getField("state").get(null) != null;
   }

   private static String dimension(ServerWorld var0) {
      return var0.getRegistryKey().getValue().toString();
   }

   private static Class<?> land() throws ClassNotFoundException {
      return Class.forName("dev.jdguo.land.api.LandApi");
   }

   private static Class<?> market() throws ClassNotFoundException {
      return Class.forName("dev.jdguo.bank.api.MarketSettlement");
   }

   private static boolean check(ServerWorld var0, UUID var1, int[] var2) throws ReflectiveOperationException {
      return "ok"
         .equals(
            land()
               .getMethod("initialGrantCheck", MinecraftServer.class, UUID.class, String.class, int[].class)
               .invoke(null, var0.getServer(), var1, dimension(var0), var2)
         );
   }

   private static String status(ServerWorld var0, String var1) throws ReflectiveOperationException {
      return (String)land().getMethod("initialGrantStatus", MinecraftServer.class, String.class).invoke(null, var0.getServer(), var1);
   }

   private static boolean receipt(String var0) throws ReflectiveOperationException {
      Object var1 = market().getMethod("marketReceipt", String.class).invoke(null, var0);
      if (success(var1)) {
         return true;
      } else if ("unrecorded".equals(var1.getClass().getMethod("code").invoke(var1))) {
         return false;
      } else {
         throw new IllegalStateException("Bank receipt unavailable");
      }
   }

   private static boolean movement(String var0, UUID var1, BigInteger var2, String var3) throws ReflectiveOperationException {
      return success(market().getMethod(var0, UUID.class, String.class, BigInteger.class, String.class).invoke(null, var1, "note", var2, var3));
   }

   private static boolean success(Object var0) throws ReflectiveOperationException {
      return var0 != null && Boolean.TRUE.equals(var0.getClass().getMethod("success").invoke(var0));
   }

   private static boolean affords(ServerWorld var0, UUID var1, BigInteger var2, BigDecimal var3, BigDecimal var4) throws ReflectiveOperationException {
      Class var5 = Class.forName("dev.jdguo.bank.persistence.BankRuntime");
      Object var6 = var5.getMethod("books").invoke(null);
      return var6.getClass().getMethod("balanceExact", UUID.class, String.class).invoke(var6, var1, "note") instanceof BigDecimal var8
         && covers(var8, var2, var3, var4);
   }

   static boolean covers(BigDecimal var0, BigInteger var1, BigDecimal var2, BigDecimal var3) {
      return HomesteadRules.covers(var0, var1, var2, var3);
   }

   private static Properties settings() throws IOException {
      Properties var0 = new Properties();
      Path var1 = FabricLoader.getInstance().getConfigDir().resolve("societybots-homestead.properties");
      if (Files.exists(var1)) {
         try (BufferedReader var4 = Files.newBufferedReader(var1)) {
            var0.load(var4);
         }
      }

      return var0;
   }

   private static int claimSide(VillageLandPurchases.Scope var0, Properties var1) throws IOException {
      if (var0 == VillageLandPurchases.Scope.HOMESTEAD) {
         return 3;
      } else {
         int var2 = Integer.parseInt(var1.getProperty("wagedResidenceSideChunks", "1").strip());
         return HomesteadRules.checkedSide(var2);
      }
   }

   private static BigInteger fee(int var0, Properties var1) throws IOException {
      BigInteger var2 = new BigInteger(var1.getProperty("initialClaimPricePerChunk", "32").strip());
      if (var2.signum() > 0 && var2.bitLength() <= 30) {
         return var2.multiply(BigInteger.valueOf(var0 * var0));
      } else {
         throw new IOException("Invalid initialClaimPricePerChunk");
      }
   }

   private static Path file(ServerWorld var0, UUID var1, VillageLandPurchases.Scope var2) {
      String var3 = var2 == VillageLandPurchases.Scope.RESIDENCE ? "-residence.tsv" : ".tsv";
      return var0.getServer().getSavePath(WorldSavePath.ROOT).resolve("societybots-homestead-purchases").resolve(var1 + var3);
   }

   private static VillageLandPurchases.Intent read(ServerWorld var0, UUID var1, VillageLandPurchases.Scope var2) throws IOException {
      Path var3 = file(var0, var1, var2);
      if (Files.notExists(var3)) {
         return null;
      } else {
         String[] var4 = Files.readString(var3).strip().split("\t", -1);
         boolean var5 = var4.length == 8 && var4[0].equals("v1") && var2 == VillageLandPurchases.Scope.HOMESTEAD;
         if (var5 || var4.length == 9 && var4[0].equals("v2")) {
            BigInteger var6 = new BigInteger(var4[5]);
            BigDecimal var7 = new BigDecimal(var4[6]);
            BigDecimal var8 = new BigDecimal(var4[7]);
            int var9 = var5 ? 3 : Integer.parseInt(var4[8]);
            if (var6.signum() > 0
               && var7.signum() > 0
               && var8.signum() >= 0
               && var9 >= 1
               && var9 <= 3
               && (var2 != VillageLandPurchases.Scope.HOMESTEAD || var9 == 3)) {
               return new VillageLandPurchases.Intent(
                  var4[1], new BlockPos(Integer.parseInt(var4[2]), Integer.parseInt(var4[3]), Integer.parseInt(var4[4])), var6, var7, var8, var9
               );
            } else {
               throw new IOException("Invalid saved purchase terms");
            }
         } else {
            throw new IOException("Malformed homestead intent");
         }
      }
   }

   private static void save(ServerWorld var0, UUID var1, VillageLandPurchases.Intent var2, VillageLandPurchases.Scope var3) throws IOException {
      Path var4 = file(var0, var1, var3);
      Files.createDirectories(var4.getParent());
      Path var5 = Files.createTempFile(var4.getParent(), var1.toString(), ".tmp");

      try {
         String var6 = String.join(
               "\t",
               "v2",
               var2.dimension,
               Integer.toString(var2.anchor.getX()),
               Integer.toString(var2.anchor.getY()),
               Integer.toString(var2.anchor.getZ()),
               var2.fee.toString(),
               var2.job.toPlainString(),
               var2.reserve.toPlainString(),
               Integer.toString(var2.side)
            )
            + "\n";
         ByteBuffer var7 = ByteBuffer.wrap(var6.getBytes(StandardCharsets.UTF_8));
         try (FileChannel var10 = FileChannel.open(var5, StandardOpenOption.WRITE)) {
            while (var7.hasRemaining()) {
               var10.write(var7);
            }

            var10.force(true);
         }

         Files.move(var5, var4, StandardCopyOption.ATOMIC_MOVE);
      } finally {
         Files.deleteIfExists(var5);
      }
   }

   private record Intent(String dimension, BlockPos anchor, BigInteger fee, BigDecimal job, BigDecimal reserve, int side) {
   }

   private static enum Scope {
      HOMESTEAD,
      RESIDENCE;
   }
}
