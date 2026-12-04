package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.TransitManifest;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeMap;
import java.util.Map.Entry;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.item.PlayerInventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

final class LogisticsProfessions {
   private LogisticsProfessions() {
   }

   static Optional<ProfessionActions.Action> choose(
      ServerPlayerEntity var0,
      ServerPlayerEntity var1,
      WorkSites.Pin var2,
      WorkSites.Pin var3,
      BotOccupation.Profession var4,
      String var5,
      LogisticsProfessions.Session var6,
      int var7,
      boolean var8,
      Consumer<String> var9
   ) {
      if (var2 == null || var6 == null || var0 == null || var1 == null) {
         return Optional.empty();
      } else if (var4 == BotOccupation.Profession.CLERK) {
         return !var6.complete() && container(var0, var1, var2, false) != null
            ? Optional.of(new ProfessionActions.Action("在登记仓库旁盘点实际库存", var2.position(), true, () -> stocktake(var0, var1, var2, var6, var9)))
            : Optional.empty();
      } else if (var4 == BotOccupation.Profession.TRANSPORTER && var3 != null && !var2.position().equals(var3.position())) {
         Identifier var10 = item(var5);
         if (var10 == null || !Registries.ITEM.containsId(var10)) {
            return Optional.empty();
         } else if (var6.inTransit() > 0) {
            return var6.carrying != null && var6.transit.deliveryLimit(var7) != 0 && container(var0, var1, var3, false, var8) != null
               ? Optional.of(new ProfessionActions.Action("把刚取出的货物交进登记目的箱", var3.position(), true, () -> deliver(var0, var1, var3, var6, var7, var8, var9)))
               : Optional.empty();
         } else {
            return var6.transit.pickupLimit(var7) != 0 && container(var0, var1, var2, false, var8) != null && container(var0, var1, var3, false, var8) != null
               ? Optional.of(
                  new ProfessionActions.Action("从登记取货箱领取指定物品", var2.position(), true, () -> pickup(var0, var1, var2, var3, var10, var6, var7, var8, var9))
               )
               : Optional.empty();
         }
      } else {
         return Optional.empty();
      }
   }

   private static Identifier item(String var0) {
      if (var0 != null && var0.length() <= 96 && !var0.isBlank()) {
         String var1 = var0.strip().toLowerCase(Locale.ROOT);
         if (!var1.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+")) {
            return null;
         } else {
            try {
               return new Identifier(var1);
            } catch (RuntimeException var2) {
               return null;
            }
         }
      } else {
         return null;
      }
   }

   static LootableContainerBlockEntity container(ServerPlayerEntity var0, ServerPlayerEntity var1, WorkSites.Pin var2, boolean var3) {
      return container(var0, var1, var2, var3, false);
   }

   private static LootableContainerBlockEntity container(ServerPlayerEntity var0, ServerPlayerEntity var1, WorkSites.Pin var2, boolean var3, boolean var4) {
      if (var2 != null
         && var2.kind() == WorkSites.Kind.DEPOT
         && LiveHiring.human(var0)
         && SocietyBotsMod.isRegisteredOrdinary(var1)
         && !CombatBoundary.militaryActive(var1)) {
         ServerWorld var5 = var1.getServerWorld();
         BlockPos var6 = var2.position();
         return var0.getServerWorld() == var5
               && var2.in(var5)
               && WorkWalk.loaded(var5, var6)
               && var5.canPlayerModifyAt(var0, var6)
               && var5.canPlayerModifyAt(var1, var6)
               && (var4 ? LandAuthority.mayDoExplicitWork(var5, var0.getUuid(), var6) : LandAuthority.mayWork(var1, var6))
               && (!var3 || WorkWalk.reachable(var1, var6))
            ? LightWork.physicalContainer(var5, var6, var3 ? var1 : null)
            : null;
      } else {
         return null;
      }
   }

   private static boolean pickup(
      ServerPlayerEntity var0,
      ServerPlayerEntity var1,
      WorkSites.Pin var2,
      WorkSites.Pin var3,
      Identifier var4,
      LogisticsProfessions.Session var5,
      int var6,
      boolean var7,
      Consumer<String> var8
   ) {
      int var9 = var5.transit.pickupLimit(var6);
      if (var9 == 0) {
         return fail(var5, "当前还有同一工单的货物未交付。");
      } else {
         LootableContainerBlockEntity var10 = container(var0, var1, var2, true, var7);
         LootableContainerBlockEntity var11 = container(var0, var1, var3, false, var7);
         if (var10 != null && var11 != null && var10 != var11) {
            InventoryStorage var12 = InventoryStorage.of(var10, null);
            InventoryStorage var13 = InventoryStorage.of(var11, null);
            PlayerInventoryStorage var14 = PlayerInventoryStorage.of(var1);
            ItemVariant var15 = null;
            long var16 = 0L;
            long var18 = 0L;
            try (Transaction var22 = Transaction.openOuter()) {
               for (StorageView var23 : var12) {
                  ItemVariant var25 = (ItemVariant)var23.getResource();
                  if (!var23.isResourceBlank() && var23.getAmount() > 0L && var4.equals(Registries.ITEM.getId(var25.getItem()))) {
                     long var26;
                     try (Transaction var30 = var22.openNested()) {
                        var26 = var13.insert(var25, var9, var30);
                     }

                     if (var26 != 0L) {
                        long var51 = amount(var14, var25);
                        var16 = StorageUtil.move(var12, var14, var25::equals, var26, var22);
                        if (var16 > 0L) {
                           var15 = var25;
                           var18 = var51;
                           var22.commit();
                           break;
                        }
                     }
                  }
               }
            }

            if (var16 <= 0L) {
               return fail(var5, "取货箱没有所选物品，或背包／目的箱无空间。");
            } else {
               var5.transit.picked(Math.toIntExact(var16), var6);
               ProfessionTrace.step(var1, BotOccupation.Profession.TRANSPORTER, "PICKUP");
               var5.carrying = var15;
               var5.carrierStockBeforePickup = var18;
               var5.detail = "从取货箱实际取出 " + var16 + " 件 " + var4 + "。";
               var8.accept(var5.detail);
               return true;
            }
         } else {
            return fail(var5, "取货箱或目的箱不可用，未移动物品。");
         }
      }
   }

   private static boolean deliver(
      ServerPlayerEntity var0, ServerPlayerEntity var1, WorkSites.Pin var2, LogisticsProfessions.Session var3, int var4, boolean var5, Consumer<String> var6
   ) {
      int var7 = var3.transit.deliveryLimit(var4);
      if (var7 != 0 && var3.carrying != null) {
         LootableContainerBlockEntity var8 = container(var0, var1, var2, true, var5);
         if (var8 == null) {
            return fail(var3, "目的箱不可用，未交付。");
         } else {
            ItemVariant var9 = var3.carrying;
            PlayerInventoryStorage var10 = PlayerInventoryStorage.of(var1);
            long var11 = Math.min((long)var7, amount(var10, var9) - var3.carrierStockBeforePickup);
            if (var11 <= 0L) {
               return fail(var3, "取出的货物已不在 Bot 背包，不动 Bot 原有库存。");
            } else {
               long var13;
               try (Transaction var17 = Transaction.openOuter()) {
                  var13 = StorageUtil.move(var10, InventoryStorage.of(var8, null), var9::equals, var11, var17);
                  if (var13 <= 0L) {
                     return fail(var3, "目的箱已满，或所取货物不在 Bot 背包，未交付。");
                  }
                  var17.commit();
               }

               var3.transit.deposited(Math.toIntExact(var13), var4);
               ProfessionTrace.step(var1, BotOccupation.Profession.TRANSPORTER, "DELIVER");
               if (var3.inTransit() == 0) {
                  var3.carrying = null;
                  var3.carrierStockBeforePickup = 0L;
               }

               var3.detail = "已在目的箱实际交付 " + var13 + " 件 " + Registries.ITEM.getId(var9.getItem()) + "；累计 " + var3.delivered() + " 件。";
               var6.accept(var3.detail);
               return true;
            }
         }
      } else {
         return fail(var3, "没有可交付的本工单货物。");
      }
   }

   private static long amount(PlayerInventoryStorage var0, ItemVariant var1) {
      long var2 = 0L;

      for (StorageView var4 : var0) {
         if (var1.equals(var4.getResource())) {
            var2 += var4.getAmount();
         }
      }

      return var2;
   }

   private static boolean stocktake(
      ServerPlayerEntity var0, ServerPlayerEntity var1, WorkSites.Pin var2, LogisticsProfessions.Session var3, Consumer<String> var4
   ) {
      if (var3.complete()) {
         return false;
      } else {
         LootableContainerBlockEntity var5 = container(var0, var1, var2, true);
         if (var5 == null) {
            return fail(var3, "仓库当前不可盘点。");
         } else {
            int var6 = 0;
            int var7 = 0;
            TreeMap<String, Integer> var8 = new TreeMap<>();

            for (int var9 = 0; var9 < var5.size(); var9++) {
               ItemStack var10 = var5.getStack(var9);
               if (!var10.isEmpty()) {
                  var6++;
                  var7 += var10.getCount();
                  var8.merge(Registries.ITEM.getId(var10.getItem()).toString(), var10.getCount(), Integer::sum);
               }
            }

            StringBuilder var12 = new StringBuilder("已现场盘点仓库：")
               .append(var6)
               .append('/')
               .append(var5.size())
               .append(" 格，合计 ")
               .append(var7)
               .append(" 件、")
               .append(var8.size())
               .append(" 种。");

            for (Entry var13 : var8.entrySet()) {
               var12.append(' ').append((String)var13.getKey()).append(" ×").append(var13.getValue()).append('；');
            }

            var3.detail = var12.toString();
            var3.counted = true;
            var profession = StaffEconomy.read(var0).civilianWork(var1.getUuid());
            ProfessionTrace.step(var1, profession == null ? BotOccupation.Profession.CLERK : profession.role().profession(), "STOCKTAKE");
            var4.accept(var3.detail);
            return true;
         }
      }
   }

   private static boolean fail(LogisticsProfessions.Session var0, String var1) {
      var0.detail = var1;
      return false;
   }

   static final class Session {
      private final TransitManifest transit = new TransitManifest();
      private ItemVariant carrying;
      private long carrierStockBeforePickup;
      private boolean counted;
      private String detail = "尚未操作仓库。";

      int delivered() {
         return this.transit.delivered();
      }

      int inTransit() {
         return this.transit.carried();
      }

      boolean complete() {
         return this.counted;
      }

      String detail() {
         return this.detail + (this.inTransit() > 0 ? " 本工单仍有 " + this.inTransit() + " 件已取货、未交付，请核对 Bot 背包。" : "");
      }
   }
}
