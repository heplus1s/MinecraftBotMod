package dev.societybots.militia;

import dev.societybots.fabric.CombatArms;
import dev.societybots.fabric.HouseholdBank;
import dev.societybots.fabric.LightBuyerAccess;
import dev.societybots.fabric.IndependentAutonomy;
import dev.societybots.fabric.LiveWars;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

public final class LightUnitEconomy {
   static final long MONTH = 720000L;
   private static final String AUTHORIZE = "授权家庭账户：每 30 游戏日支付该工人 1 央行券；最多 120 期。";
   private static final String LIST = "以 10 央行券挂牌。工人挂牌即停工；已有欠薪必须先结清。";
   private static final String BUY = "支付 10 央行券购买，并授权家庭账户每 30 游戏日支付该工人 1 央行券，最多 120 期。";
   private static final String CANCEL = "撤下这名工人的出售价签。";
   private static final String DISMISS = "遣散工人。先撤旧代付；欠薪仍记在原雇主名下。";
   private static final String RECRUIT = "用 10 央行券招安，并授权家庭账户每 30 游戏日付 1 央行券，最多 120 期。";
   private static final String CAPTURE = "支付 10 央行券收编这名俘虏，并授权家庭账户每 30 游戏日付 1 央行券，最多 120 期。";
   private static final Map<MinecraftServer, LightUnitLedger> BOOKS = new WeakHashMap<>();
   private static final Map<MinecraftServer, Integer> CURSOR = new WeakHashMap<>();
   private static final int BOT_ARREARS_LIMIT = 3;
   private static final Map<MinecraftServer, Map<UUID, LightUnitEconomy.PendingDeath>> DEATH_RETRIES = new WeakHashMap<>();

   private LightUnitEconomy() {
   }

   static LightUnitLedger book(MinecraftServer var0) throws IOException {
      if (!var0.isOnThread()) {
         throw new IOException("light ledger off server thread");
      } else {
         LightUnitLedger var1 = BOOKS.get(var0);
         if (var1 == null) {
            var1 = LightUnitLedger.read(var0.getSavePath(WorldSavePath.ROOT).resolve("societybots-light-units.tsv"));
            BOOKS.put(var0, var1);
         }

         return var1;
      }
   }

   static LightUnitLedger.Unit unit(MinecraftServer var0, UUID var1) {
      try {
         return var0 != null && !quarantined(var0, var1) ? book(var0).get(var1) : null;
      } catch (IOException var2) {
         return null;
      }
   }

   public static boolean isFreeCivilian(MinecraftServer var0, UUID var1) {
      LightUnitLedger.Unit var2 = unit(var0, var1);
      return var2 != null && var2.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN && var2.sale() == null;
   }

   private static boolean quarantined(MinecraftServer var0, UUID var1) {
      var var2 = DEATH_RETRIES.get(var0);
      return var2 != null && var2.containsKey(var1);
   }

   static boolean registerCivilian(MinecraftServer var0, UUID var1) {
      try {
         LightUnitLedger var2 = book(var0);
         if (!LightUnitPopulation.permits(var2, true)) return false;
         LightUnitNames.create(var0, var1);
         return var2.add(
               new LightUnitLedger.Unit(
                  var1,
                  null,
                  UUID.randomUUID(),
                  LightUnitLedger.Kind.WORKER,
                  0L,
                  false,
                  0,
                  0L,
                  false,
                  null,
                  LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN, null, 0L)
               )
            );
      } catch (IllegalArgumentException | IOException var3) {
         return false;
      }
   }

   static boolean isDead(MinecraftServer var0, UUID var1) {
      try {
         return var0 != null && book(var0).death(var1) != null;
      } catch (IOException var2) {
         return false;
      }
   }

   static boolean queueDeath(ServerWorld var0, LightUnitEntity var1) {
      MinecraftServer var2 = var0.getServer();
      Map var3 = DEATH_RETRIES.computeIfAbsent(var2, var0x -> new LinkedHashMap<>());
      BlockPos var4 = var1.getBlockPos();
      LightUnitLedger.Death var5 = new LightUnitLedger.Death(
         var1.unitId(), var2.getOverworld().getTime(), var0.getRegistryKey().getValue().toString(), var4.getX(), var4.getY(), var4.getZ(), false
      );

      try {
         LightUnitLedger var6 = book(var2);
         if (var6.get(var1.unitId()) == null) {
            return false;
         }
      } catch (IOException var7) {
      }

      var3.putIfAbsent(var1.unitId(), new LightUnitEconomy.PendingDeath(var1, var0, var5));
      drainDeaths(var2);
      return true;
   }

   private static void drainDeaths(MinecraftServer var0) {
      try {
         LightUnitLedger var1 = book(var0);
         var var2 = DEATH_RETRIES.get(var0);
         if (var2 != null) {
            for (LightUnitEconomy.PendingDeath var3 : List.copyOf(var2.values())) {
               UUID var5 = var3.death.id();
               LightUnitLedger.Unit var6 = var1.get(var5);
               if (var6 == null) {
                  var2.remove(var5);
               } else if (var1.markDead(var6, var3.death)) {
                  var2.remove(var5);
                  var3.entity.leaveRemains(var3.world);
               }
            }
         }

         for (UUID var9 : var1.pendingDeaths(8)) {
            if (LightUnitEconomy.DeathBank.POST == null) {
               return;
            }

            LightUnitLedger.Death var11 = var1.death(var9);
            if (!(LightUnitEconomy.DeathBank.POST.invoke(null, var0, var9) instanceof Enum var7 && var7.name().equals("PAID") && var1.finishBank(var11))) {
               var1.deferDeath(var9);
            }
         }
      } catch (ReflectiveOperationException | RuntimeException | LinkageError | IOException var8) {
      }
   }

   public static boolean deathAuthority(MinecraftServer var0, UUID var1) {
      if (var0 == null
         || var1 == null
         || !var0.isOnThread()
         || var0.getPlayerManager().getPlayer(var1) != null
         || var0.getUserCache() != null && var0.getUserCache().getByUuid(var1).isPresent()
         || LightBuyerAccess.isFormalIdentity(var0, var1)) {
         return false;
      } else {
         return !Files.exists(var0.getSavePath(WorldSavePath.PLAYERDATA).resolve(var1 + ".dat"))
               && !Files.exists(var0.getSavePath(WorldSavePath.PLAYERDATA).resolve(var1 + ".dat_old"))
            ? isDead(var0, var1)
            : false;
      }
   }

   static boolean unregisterNew(MinecraftServer var0, UUID var1) {
      try {
         LightUnitLedger var2 = book(var0);
         LightUnitLedger.Unit var3 = var2.get(var1);
         return var3 != null && var2.cancelNew(var3);
      } catch (IOException var4) {
         return false;
      }
   }

   static boolean listed(LightUnitEntity var0) {
      LightUnitLedger.Unit var1 = unit(var0.getServer(), var0.unitId());
      return var1 != null && var1.marketAvailable(var0.getServer().getOverworld().getTime());
   }

   static boolean human(ServerPlayerEntity var0) {
      return var0 != null
         && var0.isAlive()
         && !var0.isSpectator()
         && var0.getServer() != null
         && var0.getServer().isOnThread()
         && var0.getServer().getPlayerManager().getPlayer(var0.getUuid()) == var0
         && !var0.getClass().getName().equals("carpet.patches.EntityPlayerMPFake");
   }

   static boolean recruitable(ServerPlayerEntity var0, LightUnitEntity var1) {
      return terms(var0, var1, 13) != null || terms(var0, var1, 14) != null;
   }

   static String terms(ServerPlayerEntity var0, LightUnitEntity var1, int var2) {
      if (human(var0) && var1 != null && var1.isAlive() && var0.getWorld() == var1.getWorld() && !(var1.squaredDistanceTo(var0) > 576.0)) {
         MinecraftServer var3 = var0.getServer();
         LightUnitLedger.Unit var4 = unit(var3, var1.unitId());
         if ((var2 == 10 || var2 == 13 || var2 == 14) && LiveWars.recruitmentSealed(var0, var1.getBlockPos())) {
            return null;
         } else if (var4 != null
            && var4.sale() == null
            && var4.campaign().departingTo() == null
            && (var4.kind() == LightUnitLedger.Kind.WORKER || var2 == 14 && var4.kind() == LightUnitLedger.Kind.SOLDIER)
            && (var4.owner() == null || var4.funding() != LightUnitLedger.Funding.PERSONAL_BOT)) {
            boolean var5 = var0.getUuid().equals(var4.owner());
            long var6 = var3.getOverworld().getTime();

            return switch (var2) {
               case 8 -> var5 && var4.nextPeriod() == 0L && !var4.listed() ? "授权家庭账户：每 30 游戏日支付该工人 1 央行券；最多 120 期。" : null;
               case 9 -> var5 && !var4.listed() && var4.mayTransfer(var6) && !var1.busyCargo() ? "以 10 央行券挂牌。工人挂牌即停工；已有欠薪必须先结清。" : null;
               case 10 -> !var5 && var4.marketAvailable(var6) && !var1.busyCargo() && LightUnitEconomy.SaleApi.POST != null
                  ? "支付 10 央行券购买，并授权家庭账户每 30 游戏日支付该工人 1 央行券，最多 120 期。"
                  : null;
               case 11 -> var5 && var4.listed() ? "撤下这名工人的出售价签。" : null;
               case 12 -> var5 && !var4.pending() && !var1.busyCargo() && LightUnitEconomy.SaleApi.DISMISS != null ? "遣散工人。先撤旧代付；欠薪仍记在原雇主名下。" : null;
               case 13 -> var4.owner() != null
                     || LightUnitEconomy.SaleApi.POST == null
                     || var4.campaign().status() != LightUnitRecord.Status.FREE_CIVILIAN && (!var4.campaign().hostile() || !var1.canNegotiate(var0))
                  ? null
                  : "用 10 央行券招安，并授权家庭账户每 30 游戏日付 1 央行券，最多 120 期。";
               case 14 -> var4.owner() == null
                     && LightUnitEconomy.SaleApi.POST != null
                     && var4.campaign().status() == LightUnitRecord.Status.CAPTURED
                     && var0.getUuid().equals(var4.campaign().captor())
                     && var6 < var4.campaign().captureUntil()
                  ? "支付 10 央行券收编这名俘虏，并授权家庭账户每 30 游戏日付 1 央行券，最多 120 期。"
                  : null;
               default -> null;
            };
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   static String commit(ServerPlayerEntity var0, LightUnitEntity var1, int var2, String var3) {
      if (var3 != null && var3.equals(terms(var0, var1, var2))) {
         MinecraftServer var4 = var0.getServer();
         long var5 = var4.getOverworld().getTime();

         try {
            LightUnitLedger var7 = book(var4);
            LightUnitLedger.Unit var8 = var7.get(var1.unitId());

            return switch (var2) {
               case 8 -> {
                  if (!HouseholdBank.authorizeLight(var0, var8.contract(), var8.id(), var5 + 87120000L)) {
                     yield "家庭账户未授权，未开始发薪。";
                  } else if (var7.replace(var8, var8.payroll(var5 + 720000L, false, 0, 0L))) {
                     yield "记下了，东家。到期从家庭账户发薪。";
                  } else {
                     HouseholdBank.revokeUnusedLight(var0, var8.contract());
                     yield "工资条款未保存，未发薪。";
                  }
               }
               case 9 -> var7.replace(var8, var8.listing(true)) ? "挂牌了。交割前我先歇着。" : "挂牌未保存。";
               case 10, 13, 14 -> {
                  LightUnitLedger.Sale var14 = new LightUnitLedger.Sale(var0.getUuid(), UUID.randomUUID(), UUID.randomUUID(), var5, var2 == 14);
                  if (!HouseholdBank.authorizeLight(var0, var14.contract(), var8.id(), var5 + 87120000L)) {
                     yield "买方家庭账户未授权，未扣款。";
                  } else if(var8.owner()==null && !HouseholdBank.authorizeLightPurchase(var0,var14.contract(),var14.operation(),var8.id(),var5+87120000L)) {
                     HouseholdBank.revokeUnusedLight(var0,var14.contract());
                     yield "买方家庭买价未授权，未扣款。";
                  } else {
                     LightUnitLedger.Unit var15 = var8.stage(var14);
                     if (!var7.replace(var8, var15)) {
                        HouseholdBank.revokeUnusedLight(var0, var14.contract());
                        if(var8.owner()==null) HouseholdBank.revokeLightPurchase(var0,var14.contract(),var14.operation(),var8.id());
                        yield "交割未保存，未扣款。";
                     } else {
                        boolean var16 = settle(var4, var7, var15);
                        LightUnitLedger.Unit var17 = var7.get(var8.id());
                        yield var16 && var0.getUuid().equals(var17.owner()) ? "银行已确认付款，工人交割完成。" : (var16 ? "交割未成交，没有转移工人。" : "银行回执待核对，请勿重复付款。");
                     }
                  }
               }
               case 11 -> var7.replace(var8, var8.listing(false)) ? "价签已撤。" : "撤牌未保存。";
               case 12 -> {
                  boolean var9 = var8.due(var5) || var8.retry() > 0;
                  LightUnitRecord.Status var10 = departure(var9, var1.satiety());
                  LightUnitRecord var11 = var8.campaign().leave(var10, var8.owner(), var8.contract(), var9 ? var8.nextPeriod() : 0L);
                  LightUnitLedger.Unit var12 = var8.status(var11, var8.owner());
                  yield !var7.replace(var8, var12) ? "遣散未保存。" : (finishDismissal(var4, var7, var12) ? "旧代付已撤，工人已离队。" : "遣散已记下，等银行确认撤权。");
               }
               default -> "未知操作。";
            };
         } catch (IllegalArgumentException | IOException var13) {
            return "工人账本暂不可用。";
         }
      } else {
         return "条款已变化，未扣款。";
      }
   }

   static LightUnitRecord.Status departure(boolean var0, int var1) {
      if (var0 && var1 < 5) {
         return LightUnitRecord.Status.BANDIT;
      } else {
         return !var0 && var1 >= 5 ? LightUnitRecord.Status.FREE_CIVILIAN : LightUnitRecord.Status.DESERTER;
      }
   }

   public static Optional<UUID> warOwner(MinecraftServer var0, UUID var1) {
      LightUnitLedger.Unit var2 = unit(var0, var1);
      return var2 != null && var2.kind() == LightUnitLedger.Kind.SOLDIER && var2.campaign().status() == LightUnitRecord.Status.OWNED
         ? Optional.ofNullable(var2.owner())
         : Optional.empty();
   }

   /**
    * Immutable equipment and ownership evidence taken before the live casualty
    * is captured, removed, or stripped of equipment by death/loot handling.
    */
   public static final class ArmedCasualty {
      private final UUID unit;
      private final UUID owner;

      private ArmedCasualty(UUID unit, UUID owner) {
         this.unit = unit;
         this.owner = owner;
      }

      public UUID unit() {
         return this.unit;
      }

      public UUID owner() {
         return this.owner;
      }
   }

   static ArmedCasualty armedCasualty(LightUnitLedger.Unit entry, UUID actualUnit, boolean armedBeforeEvent) {
      if (!armedBeforeEvent || entry == null || !entry.id().equals(actualUnit)
            || entry.kind() != LightUnitLedger.Kind.SOLDIER
            || entry.campaign().status() != LightUnitRecord.Status.OWNED || entry.owner() == null) {
         return null;
      }
      return new ArmedCasualty(entry.id(), entry.owner());
   }

   static ArmedCasualty armedCasualty(LightUnitEntity entity, LightUnitLedger.Unit entry) {
      return armedCasualty(entry, entity.unitId(), CombatArms.weapon(entity.getMainHandStack()));
   }

   static boolean captureMilitary(ServerWorld var0, LightUnitEntity var1, ServerPlayerEntity var2) {
      MinecraftServer var3 = var0.getServer();

      try {
         LightUnitLedger var4 = book(var3);
         LightUnitLedger.Unit var5 = var4.get(var1.unitId());
         if (var5 != null
            && var5.owner() != null
            && var5.kind() == LightUnitLedger.Kind.SOLDIER
            && var5.nextPeriod() == 0L
            && var5.sale() == null
            && !var5.pending()
            && var5.campaign().departingTo() == null
            && var5.campaign().status() == LightUnitRecord.Status.OWNED
            && LiveWars.mayCaptureGuard(var0, var2, var5.owner(), var1.getBlockPos())) {
            ArmedCasualty proof = armedCasualty(var1, var5);
            LightUnitLedger.Unit var6 = var5.status(
               var5.campaign().change(LightUnitRecord.Status.CAPTURED, var2.getUuid(), var3.getOverworld().getTime() + 1200L), null
            );
            if (!var4.replace(var5, var6)) {
               return false;
            } else {
               var1.refreshContract(var6);
               LiveWars.scoreArmedLightCasualty(var0, var2, proof, true);
               return true;
            }
         } else {
            return false;
         }
      } catch (IllegalArgumentException | IOException var7) {
         return false;
      }
   }

   static boolean capture(ServerWorld var0, LightUnitEntity var1, ServerPlayerEntity var2) {
      if (human(var2) && var2.getWorld() == var0) {
         MinecraftServer var3 = var0.getServer();

         try {
            LightUnitLedger var4 = book(var3);
            LightUnitLedger.Unit var5 = var4.get(var1.unitId());
            if (var5 != null && var5.campaign().hostile() && var5.sale() == null) {
               LightUnitLedger.Unit var6 = var5.status(
                  var5.campaign().change(LightUnitRecord.Status.CAPTURED, var2.getUuid(), var3.getOverworld().getTime() + 1200L), null
               );
               if (!var4.replace(var5, var6)) {
                  return false;
               } else {
                  var1.refreshContract(var6);
                  return true;
               }
            } else {
               return false;
            }
         } catch (IOException var7) {
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean dismissalAuthority(MinecraftServer var0, UUID var1, UUID var2, UUID var3) {
      LightUnitLedger.Unit var4 = unit(var0, var1);
      return var4 != null
         && var2 != null
         && var2.equals(var4.owner())
         && var3.equals(var4.contract())
         && var4.campaign().departingTo() != null
         && !var4.pending()
         && var4.sale() == null;
   }

   private static boolean finishDismissal(MinecraftServer var0, LightUnitLedger var1, LightUnitLedger.Unit var2) {
      if (!LightUnitEconomy.SaleApi.revoke(var0, var2)) {
         return false;
      } else {
         LightUnitLedger.Unit var3 = var2.status(var2.campaign().change(var2.campaign().departingTo(), null, 0L), null);
         if (!var1.replace(var2, var3)) {
            return false;
         } else {
            refreshLoaded(var0, var3);
            return true;
         }
      }
   }

   private static void refreshLoaded(MinecraftServer var0, LightUnitLedger.Unit var1) {
      for (ServerWorld var2 : var0.getWorlds()) {
         Entity var5;
         if ((var5 = var2.getEntity(var1.id())) instanceof LightUnitEntity) {
            LightUnitEntity var4 = (LightUnitEntity)var5;
            var4.refreshContract(var1);
         }
      }
   }

   public static int saleAuthority(MinecraftServer var0, UUID var1, UUID var2, UUID var3, UUID var4, UUID var5, UUID var6) {
      LightUnitLedger.Unit var7 = unit(var0, var1);
      if (var7 != null
         && (var7.owner() == null || var7.funding() != LightUnitLedger.Funding.PERSONAL_BOT)
         && var2.equals(var7.owner() == null ? var1 : var7.owner())
         && var7.contract().equals(var3)
         && !var7.pending()
         && var7.retry() == 0
         && var7.sale() != null
         && var7.campaign().departingTo() == null) {
         LightUnitLedger.Sale var8 = var7.sale();
         if (!var8.botBuyer() && var8.buyer().equals(var4) && var8.contract().equals(var5) && var8.operation().equals(var6)) {
            long var9 = var0.getOverworld().getTime();
            if (var7.owner() != null) {
               return var7.due(var9) ? 2 : 1;
            } else if (!var8.captured()) {
               return 3;
            } else {
               return var4.equals(var7.campaign().captor()) && var9 < var7.campaign().captureUntil() ? 3 : 2;
            }
         } else {
            return 0;
         }
      } else {
         return 0;
      }
   }

   static boolean beginBotPurchase(ServerPlayerEntity var0, LightUnitEntity var1) {
      if (IndependentAutonomy.mayRecruit(var0)
         && var1 != null
         && !dev.societybots.fabric.LiveWars.recruitmentSealed(var0, var1.getBlockPos())
         && IndependentAutonomy.mayApproachWorker(var0, var1.getBlockPos())
         && var1.isAlive()
         && !var1.busyCargo()
         && var0.getWorld() == var1.getWorld()
         && !(var1.squaredDistanceTo(var0) > 36.0)
         && LightUnitEconomy.PersonalApi.POST != null) {
         MinecraftServer var2 = var0.getServer();

         try {
            LightUnitLedger var3 = book(var2);
            LightUnitLedger.Unit var4 = var3.get(var1.unitId());
            long var5 = var2.getOverworld().getTime();
            if (var4 != null
               && (var4.owner() == null || !var4.owner().equals(var0.getUuid()))
               && var4.sale() == null
               && var4.campaign().departingTo() == null
               && var4.kind() == LightUnitLedger.Kind.WORKER) {
               if (var4.owner() != null) {
                  if (!var4.listed() || !var4.mayTransfer(var5)) {
                     return false;
                  }
               } else if (var4.campaign().status() != LightUnitRecord.Status.FREE_CIVILIAN) {
                  return false;
               }

               long var7 = var3.entries()
                  .stream()
                  .filter(
                     var1x -> var0.getUuid().equals(var1x.owner())
                        || var1x.sale() != null && var1x.sale().botBuyer() && var0.getUuid().equals(var1x.sale().buyer())
                  )
                  .count();
               if (!dev.societybots.core.NobleRecruitment.belowCap(dev.societybots.fabric.LiveNobility.rank(var2, var0.getUuid()), var7)) {
                  return false;
               } else {
                  UUID var9 = personalPurchaseOperation(var4.id(), var4.contract(), var0.getUuid(), var5);
                  UUID var10 = UUID.nameUUIDFromBytes(("societybots:bot-light-contract:" + var9).getBytes(StandardCharsets.UTF_8));
                  LightUnitLedger.Unit var11 = var4.stage(new LightUnitLedger.Sale(var0.getUuid(), var10, var9, var5, false, true));
                  return !var3.replace(var4, var11) ? false : settle(var2, var3, var11) && var0.getUuid().equals(var3.get(var4.id()).owner());
               }
            } else {
               return false;
            }
         } catch (IllegalArgumentException | IOException var12) {
            return false;
         }
      } else {
         return false;
      }
   }

   public static void releaseAfterConquest(ServerWorld var0, BlockPos var1, UUID var2) throws IOException {
      MinecraftServer var3 = var0.getServer();
      LightUnitLedger var4 = book(var3);

      for (LightUnitLedger.Unit var5 : var4.entries()) {
         Entity var8;
         if (var2.equals(var5.owner())
            && var5.kind() == LightUnitLedger.Kind.WORKER
            && !var5.pending()
            && var5.sale() == null
            && var5.campaign().departingTo() == null
            && (var8 = var0.getEntity(var5.id())) instanceof LightUnitEntity) {
            LightUnitEntity var7 = (LightUnitEntity)var8;
            if (var7.getBlockX() >> 4 == var1.getX() >> 4 && var7.getBlockZ() >> 4 == var1.getZ() >> 4) {
               long var9 = !var5.due(var3.getOverworld().getTime()) && var5.retry() <= 0 ? 0L : var5.nextPeriod();
               LightUnitLedger.Unit var11 = var5.status(var5.campaign().leave(LightUnitRecord.Status.FREE_CIVILIAN, var2, var5.contract(), var9), var2);
               if (var4.replace(var5, var11)) {
                  finishDismissal(var3, var4, var11);
               }
            }
         }
      }
   }

   public static boolean hasOwnedMilitary(MinecraftServer var0, UUID var1) throws IOException {
      return book(var0).entries().stream().anyMatch(var1x -> var1.equals(var1x.owner()) && var1x.kind() == LightUnitLedger.Kind.SOLDIER);
   }

   public static int titleLivingDependants(MinecraftServer var0, UUID var1) throws IOException {
      return (int)book(var0)
         .entries()
         .stream()
         .filter(var1x -> var1.equals(var1x.owner()) && var1x.campaign().status() == LightUnitRecord.Status.OWNED && var1x.campaign().departingTo() == null)
         .count();
   }

   public static boolean titlePayrollAlert(MinecraftServer var0, UUID var1) throws IOException {
      return book(var0).entries().stream().anyMatch(var1x -> var1.equals(var1x.owner()) && (var1x.retry() > 0 || var1x.pending()));
   }

   public static Map<UUID, UUID> diplomaticParents(MinecraftServer var0) throws IOException {
      HashMap var1 = new HashMap();

      for (LightUnitLedger.Unit var2 : book(var0).entries()) {
         if (var2.owner() != null) {
            var1.put(var2.id(), var2.owner());
         }
      }

      return Map.copyOf(var1);
   }

   public static boolean hasOwnedOrPending(MinecraftServer var0, UUID var1) throws IOException {
      return book(var0).entries().stream().anyMatch(var1x -> var1.equals(var1x.owner()) || var1x.sale() != null && var1.equals(var1x.sale().buyer()));
   }

   public static boolean ownedBy(MinecraftServer var0, UUID var1, UUID var2) {
      LightUnitLedger.Unit var3 = unit(var0, var1);
      return var2 != null
         && var3 != null
         && var2.equals(var3.owner())
         && var3.campaign().status() == LightUnitRecord.Status.OWNED
         && !var3.listed()
         && var3.sale() == null
         && var3.campaign().departingTo() == null;
   }

   public static String directReport(ServerPlayerEntity var0) {
      int var1 = 0;
      int var2 = 0;
      int var3 = 0;
      int var4 = 0;
      MinecraftServer var5 = var0.getServer();

      try {
         for (LightUnitLedger.Unit var6 : book(var5).entries()) {
            if (var0.getUuid().equals(var6.owner()) && var6.funding() != LightUnitLedger.Funding.PERSONAL_BOT) {
               var1++;
               LightUnitEntity var8 = null;

               for (ServerWorld var9 : var5.getWorlds()) {
                  Entity var12;
                  if ((var12 = var9.getEntity(var6.id())) instanceof LightUnitEntity) {
                     LightUnitEntity var11 = (LightUnitEntity)var12;
                     var8 = var11;
                     break;
                  }
               }

               if (var8 == null) {
                  var4++;
               } else {
                  if (var8.needsFood()) {
                     var2++;
                  }

                  if (var8.workStopped()) {
                     var3++;
                  }
               }
            }
         }

         return "东家，直属轻量工人 " + var1 + " 名；已核实缺粮 " + var2 + "，受阻或休养 " + var3 + "，未加载 " + var4 + "。各受雇 Bot 自带人手不记在您的账上。";
      } catch (IllegalArgumentException | IOException var13) {
         return "东家，眼下无法核对直属工人名册。";
      }
   }

   static UUID personalPurchaseOperation(UUID var0, UUID var1, UUID var2, long var3) {
      return UUID.nameUUIDFromBytes(("societybots:bot-light-buy:v1:" + var0 + ":" + var1 + ":" + var2 + ":" + var3 / 1200L).getBytes(StandardCharsets.UTF_8));
   }

   public static int personalPurchaseAuthority(MinecraftServer var0, UUID var1, UUID var2, UUID var3, UUID var4, UUID var5, UUID var6) {
      LightUnitLedger.Unit var7 = unit(var0, var1);
      if (var7 != null
         && var2 != null
         && var2.equals(var7.owner() == null ? var1 : var7.owner())
         && var7.contract().equals(var3)
         && !var7.pending()
         && var7.retry() == 0
         && var7.sale() != null
         && var7.campaign().departingTo() == null
         && LightBuyerAccess.independent(var0, var4)) {
         LightUnitLedger.Sale var8 = var7.sale();
         if (var8.botBuyer()
            && var8.buyer().equals(var4)
            && var8.contract().equals(var5)
            && var8.operation().equals(var6)
            && var6.equals(personalPurchaseOperation(var1, var3, var4, var8.effectiveTick()))) {
            long var9 = var0.getOverworld().getTime();
            if (var7.owner() != null) {
               return var7.due(var9) ? 2 : 1;
            } else {
               return var7.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN ? 3 : 2;
            }
         } else {
            return 0;
         }
      } else {
         return 0;
      }
   }

   public static boolean personalWageAuthority(MinecraftServer var0, UUID var1, UUID var2, UUID var3, UUID var4) {
      LightUnitLedger.Unit var5 = unit(var0, var2);
      return var5 != null
         && var5.funding() == LightUnitLedger.Funding.PERSONAL_BOT
         && var1 != null
         && var1.equals(var5.owner())
         && var3 != null
         && var3.equals(var5.contract())
         && var5.pending()
         && var5.sale() == null
         && var5.campaign().departingTo() == null
         && var5.due(var0.getOverworld().getTime())
         && LightBuyerAccess.mayMaintainTeam(var0, var1)
         && LightUnitLedger.payOperation(var3, var5.nextPeriod(), var5.retry()).equals(var4);
   }

   /** Formal survival skill uses the same bank settlement and ledger path as periodic buying. */
   public static boolean purchaseForCareer(ServerPlayerEntity bot) {
      if (!IndependentAutonomy.mayRecruit(bot)) return false;
      var candidates=bot.getServerWorld().getEntitiesByClass(LightUnitEntity.class,bot.getBoundingBox().expand(6), unit -> {
         var row=unit(bot.getServer(),unit.unitId());
         return row!=null && row.owner()==null && row.sale()==null
            && row.campaign().status()==LightUnitRecord.Status.FREE_CIVILIAN;
      });
      candidates.sort(Comparator.comparingDouble(bot::squaredDistanceTo));
      return !candidates.isEmpty() && beginBotPurchase(bot,candidates.get(0));
   }

   private static void autonomousPurchase(MinecraftServer var0) {
      for (ServerPlayerEntity var1 : var0.getPlayerManager().getPlayerList()) {
         if (LightBuyerAccess.liveIndependent(var1)) {
            boolean allowed = IndependentAutonomy.mayRecruit(var1);
            org.slf4j.LoggerFactory.getLogger("SocietyBots/Autonomy").info(
                  "SB_RECRUIT bot={} status={}",var1.getName().getString(),allowed ? "ATTEMPT" : "POLICY_REFUSED");
            if (!allowed) continue;
            ServerWorld var3 = var1.getServerWorld();
            var var4 = var3.getEntitiesByClass(
               LightUnitEntity.class,
               var1.getBoundingBox().expand(6.0),
               var2 -> {
                  LightUnitLedger.Unit var3x = unit(var0, var2.unitId());
                  return var3x != null
                     && var3x.sale() == null && var3x.owner() == null
                     && var3x.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN
                     && IndependentAutonomy.mayApproachWorker(var1, var2.getBlockPos());
               }
            );
            if (var4.isEmpty()) org.slf4j.LoggerFactory.getLogger("SocietyBots/Autonomy").info(
                  "SB_RECRUIT bot={} status=NO_NEARBY_WORKER",var1.getName().getString());
            if (!var4.isEmpty()) {
               var4.sort(Comparator.comparingDouble(var1x -> var1x.squaredDistanceTo(var1)));
               boolean bought = beginBotPurchase(var1, (LightUnitEntity)var4.get(0));
               org.slf4j.LoggerFactory.getLogger("SocietyBots/Autonomy").info(
                     "SB_RECRUIT bot={} status={}", var1.getName().getString(), bought ? "RECRUITED" : "REFUSED_OR_PENDING");
               return;
            }
         }
      }
   }

   static boolean settle(MinecraftServer var0, LightUnitLedger var1, LightUnitLedger.Unit var2) {
      LightUnitLedger.Sale var3 = var2.sale();
      if (var3 == null) {
         return false;
      } else {
         Method var4 = var3.botBuyer() ? LightUnitEconomy.PersonalApi.RECEIPT : LightUnitEconomy.SaleApi.RECEIPT;
         Method var5 = var3.botBuyer() ? LightUnitEconomy.PersonalApi.POST : LightUnitEconomy.SaleApi.POST;
         String var6 = LightUnitEconomy.SaleApi.call(var4, var0, var2);
         if ("NOT_FOUND".equals(var6)) {
            if(!var3.botBuyer() && var2.owner()==null) {
               // A persisted debit survives capture expiry, disconnects, and a crash before ownership was saved.
               var6=HouseholdBank.lightPurchaseReceipt(var0,var3.buyer(),var3.contract(),var3.operation(),var2.id());
               if("NOT_FOUND".equals(var6)) {
                  int authority=saleAuthority(var0,var2.id(),var2.id(),var2.contract(),var3.buyer(),var3.contract(),var3.operation());
                  var6=authority==3?HouseholdBank.lightPurchase(var0,var3.buyer(),var3.contract(),var3.operation(),var2.id()):"DENIED";
               }
            } else var6 = LightUnitEconomy.SaleApi.call(var5, var0, var2);
         }
         // Declines are terminal for this exact operation. Grants are revoked only by the authenticated owner.
         if(!var3.botBuyer() && var2.owner()==null && ("INSUFFICIENT".equals(var6) || "DENIED".equals(var6))) {
            var buyer=var0.getPlayerManager().getPlayer(var3.buyer());
            if(buyer!=null) {
               HouseholdBank.revokeLightPurchase(buyer,var3.contract(),var3.operation(),var2.id());
               HouseholdBank.revokeUnusedLight(buyer,var3.contract());
            }
         }

         return settle(var1, var2, var6, var0.getOverworld().getTime(), unit -> refreshLoaded(var0, unit));
      }
   }

   /** Same receipt-gated durable delivery for live settlement and offline ledger checks. */
   static boolean settle(LightUnitLedger var1, LightUnitLedger.Unit var2, String var6, long now,
                         java.util.function.Consumer<LightUnitLedger.Unit> refresh) {
         LightUnitLedger.Unit var7 = var2.paidDelivery(var6, now + 720000L);
         if (var7 != null) {
            if (!var1.replace(var2, var7)) {
               return false;
            } else {
               refresh.accept(var7);
               return true;
            }
         } else {
            return !"INSUFFICIENT".equals(var6) && !"DENIED".equals(var6) ? false : var1.replace(var2, var2.listing(false));
         }
   }

   public static void tick(MinecraftServer var0) {
      if (var0.getOverworld() != null && var0.isOnThread()) {
         drainDeaths(var0);
         long var1 = var0.getOverworld().getTime();

         try {
            if (var0.getTicks() % 1200 == 50) {
               autonomousPurchase(var0);
            }

            LightUnitLedger var3 = book(var0);
            List var4 = var3.entries();
            if (var4.isEmpty()) {
               return;
            }

            int var5 = Math.floorMod(CURSOR.getOrDefault(var0, 0), var4.size());
            int var6 = 0;
            int var7 = 0;

            while (var6 < var4.size() && var7 < 8) {
               LightUnitLedger.Unit var8 = (LightUnitLedger.Unit)var4.get((var5 + var6++) % var4.size());
               if (!quarantined(var0, var8.id())) {
                  if (var8.sale() != null) {
                     settle(var0, var3, var8);
                     var7++;
                  } else if (var8.campaign().departingTo() != null) {
                     finishDismissal(var0, var3, var8);
                     var7++;
                  } else if (var8.campaign().status() == LightUnitRecord.Status.CAPTURED && var1 >= var8.campaign().captureUntil()) {
                     LightUnitLedger.Unit var9 = var8.status(var8.campaign().change(LightUnitRecord.Status.DESERTER, null, 0L), null);
                     if (var3.replace(var8, var9)) {
                        refreshLoaded(var0, var9);
                     }

                     var7++;
                  } else if (var8.due(var1) && var1 >= var8.retryAt()) {
                     wage(var0, var3, var8, var1);
                     var7++;
                  }
               }
            }

            CURSOR.put(var0, (var5 + var6) % var4.size());
         } catch (IllegalArgumentException | IOException var10) {
         }
      }
   }

   private static void wage(MinecraftServer var0, LightUnitLedger var1, LightUnitLedger.Unit var2, long var3) {
      LightUnitLedger.Unit var5 = var2.pending() ? var2 : var2.payroll(var2.nextPeriod(), true, var2.retry(), var2.retryAt());
      if (var2.pending() || var1.replace(var2, var5)) {
         UUID var6 = LightUnitLedger.payOperation(var5.contract(), var5.nextPeriod(), var5.retry());
         boolean var7 = var5.funding() == LightUnitLedger.Funding.PERSONAL_BOT;
         String var8 = var7
            ? LightUnitEconomy.PersonalApi.wage(LightUnitEconomy.PersonalApi.WAGE_RECEIPT, var0, var5, var6)
            : HouseholdBank.lightPayment(var0, var5.owner(), var5.contract(), var5.id(), var6, false);
         if ("NOT_FOUND".equals(var8)) {
            var8 = var7
               ? LightUnitEconomy.PersonalApi.wage(LightUnitEconomy.PersonalApi.WAGE_POST, var0, var5, var6)
               : HouseholdBank.lightPayment(var0, var5.owner(), var5.contract(), var5.id(), var6, true);
         }

         if ("PAID".equals(var8)) {
            var1.replace(var5, var5.payroll(var5.nextPeriod() + 720000L, false, 0, 0L));
         } else if ("INSUFFICIENT".equals(var8) && var5.retry() < Integer.MAX_VALUE) {
            LightUnitLedger.Unit var9 = var5.payroll(var5.nextPeriod(), false, var5.retry() + 1, var3 + 24000L);
            if (var7 && var9.retry() >= 3) {
               LightUnitLedger.Unit var10 = var9.status(
                  var9.campaign().leave(LightUnitRecord.Status.BANDIT, var9.owner(), var9.contract(), var9.nextPeriod()), var9.owner()
               );
               if (var1.replace(var5, var10)) {
                  finishDismissal(var0, var1, var10);
               }
            } else {
               var1.replace(var5, var9);
            }
         }
      }
   }

   private static final class DeathBank {
      static final Method POST = find();

      private static Method find() {
         if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
            return null;
         } else {
            try {
               return Class.forName("dev.jdguo.bank.api.LightUnitDeathSettlement").getMethod("post", MinecraftServer.class, UUID.class);
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var0) {
               return null;
            }
         }
      }
   }

   private record PendingDeath(LightUnitEntity entity, ServerWorld world, LightUnitLedger.Death death) {
   }

   private static final class PersonalApi {
      static final Method POST = find("postPurchase", 6);
      static final Method RECEIPT = find("receiptPurchase", 6);
      static final Method WAGE_POST = find("postWage", 4);
      static final Method WAGE_RECEIPT = find("receiptWage", 4);

      private static Method find(String var0, int var1) {
         if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
            return null;
         } else {
            try {
               Class[] var2 = new Class[var1 + 1];
               var2[0] = MinecraftServer.class;
               Arrays.fill(var2, 1, var2.length, UUID.class);
               return Class.forName("dev.jdguo.bank.api.LightBotOwnerBank").getMethod(var0, var2);
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var3) {
               return null;
            }
         }
      }

      static String wage(Method var0, MinecraftServer var1, LightUnitLedger.Unit var2, UUID var3) {
         if (var0 == null) {
            return "UNAVAILABLE";
         } else {
            try {
               return var0.invoke(null, var1, var2.owner(), var2.id(), var2.contract(), var3) instanceof String var5 ? var5 : "UNAVAILABLE";
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var6) {
               return "UNAVAILABLE";
            }
         }
      }
   }

   private static final class SaleApi {
      static final Method POST = find("post");
      static final Method RECEIPT = find("receipt");
      static final Method DISMISS = findDismissal();

      private static Method findDismissal() {
         if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
            return null;
         } else {
            try {
               return Class.forName("dev.jdguo.bank.api.LightUnitSettlement")
                  .getMethod("revokeDismissed", MinecraftServer.class, UUID.class, UUID.class, UUID.class);
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var0) {
               return null;
            }
         }
      }

      static boolean revoke(MinecraftServer var0, LightUnitLedger.Unit var1) {
         if (DISMISS == null) {
            return false;
         } else {
            try {
               return DISMISS.invoke(null, var0, var1.id(), var1.owner(), var1.contract()) instanceof Enum var3 && var3.name().equals("PAID");
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var4) {
               return false;
            }
         }
      }

      private static Method find(String var0) {
         if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
            return null;
         } else {
            try {
               return Class.forName("dev.jdguo.bank.api.LightUnitSettlement")
                  .getMethod(var0, MinecraftServer.class, UUID.class, UUID.class, UUID.class, UUID.class, UUID.class, UUID.class);
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var1) {
               return null;
            }
         }
      }

      static String call(Method var0, MinecraftServer var1, LightUnitLedger.Unit var2) {
         if (var0 == null) {
            return "UNAVAILABLE";
         } else {
            try {
               LightUnitLedger.Sale var3 = var2.sale();
               Object var4 = var0.invoke(
                  null, var1, var2.id(), var2.owner() == null ? var2.id() : var2.owner(), var2.contract(), var3.buyer(), var3.contract(), var3.operation()
               );
               return var4 instanceof Enum var5 ? var5.name() : (var4 instanceof String var6 ? var6 : "UNAVAILABLE");
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var7) {
               return "UNAVAILABLE";
            }
         }
      }
   }
}
