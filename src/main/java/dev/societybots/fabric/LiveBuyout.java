package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.BotMarket;
import dev.societybots.core.BotOccupation;
import dev.societybots.core.BuyoutJournal;
import dev.societybots.core.Employment;
import dev.societybots.core.OwnershipRules;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.Roster;
import dev.societybots.core.SpawnPreset;
import dev.societybots.core.StaffTrade;
import dev.societybots.core.WagePricing;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

public final class LiveBuyout {
   private static final Map<MinecraftServer, LiveBuyout.Market> MARKETS = new WeakHashMap<>();
   private static final long MONTH = 720000L;
   private static final int PERIODS = 12;

   private LiveBuyout() {
   }

   static BuyoutJournal journal(MinecraftServer var0) {
      return new BuyoutJournal(var0.getSavePath(WorldSavePath.ROOT).resolve("societybots-buyouts"));
   }

   static boolean locked(MinecraftServer var0, UUID var1) {
      LiveBuyout.Market var2 = MARKETS.get(var0);
      return var2 != null && var2.signing.contains(var1) || pending(var0, var1);
   }

   private static boolean pending(MinecraftServer var0, UUID var1) {
      try {
         return journal(var0).pending(var1).isPresent();
      } catch (IOException var2) {
         return true;
      }
   }

   private static boolean working(MinecraftServer var0, UUID var1) {
      return ConstructionWork.busy(var0, var1) || LiveWork.busy(var0, var1) || WorkAssignments.busy(var0, var1) || MilitaryWork.busy(var0, var1);
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(MARKETS::remove);
      ServerTickEvents.END_SERVER_TICK
         .register(
            var0 -> {
               if (var0.getTicks() % 120 == 49) {
                  LiveBuyout.Market var1 = MARKETS.computeIfAbsent(var0, var0x -> new LiveBuyout.Market());
                  long var2 = var0.getOverworld().getTime();
                  var1.listings.values().removeIf(var2x -> var2 >= var2x.quote().expiresAt());
                  var1.previews.values().removeIf(var2x -> var2 >= var2x.expires());
                  List var4 = BotLifecycle.entries(var0);
                  if (!var4.isEmpty()) {
                     Roster.Bot var5 = (Roster.Bot)var4.get(Math.floorMod(var1.cursor++, var4.size()));

                     try {
                        BuyoutJournal var6 = journal(var0);
                        Optional var7 = var6.pending(var5.id());
                        if (var7.isPresent()) {
                           settle(var0, var6, (StaffTrade.BuyoutCheckout)var7.orElseThrow());
                           return;
                        }

                        if (LiveRedemption.locked(var0, var5.id())
                           || var1.listings.containsKey(var5.id())
                           || var1.signing.contains(var5.id())
                           || LiveHiring.negotiating(var0, var5.id())
                           || working(var0, var5.id())
                           || var0.getPlayerManager().getPlayerList().stream().noneMatch(LiveHiring::human)) {
                           return;
                        }

                        ServerPlayerEntity var8 = var0.getPlayerManager().getPlayer(var5.id());
                        ResidentAuthority.Stamp var9 = SocietyBotsMod.ordinaryStamp(var8);
                        PayrollJournal var10 = LiveHiring.read(var0);
                        if (var10.dismissalCleanupPending(var5.id())) {
                           return;
                        }

                        Employment var11 = LiveHiring.employment(var10, var5.id());
                        WagePricing.Quote var12 = StaffEconomy.quote("note").orElse(null);
                        if (var9 == null
                           || var12 == null
                           || OwnershipGate.admission(var0, var10, var5.id(), OwnershipRules.Transfer.BUY_FORMAL) != OwnershipRules.Result.ALLOWED) {
                           return;
                        }

                        BigDecimal var13 = WagePricing.defaultRedemptionDiamonds(var5.skills().specialty());
                        BigDecimal var14 = convert(var5.skills().valuation(var13, false), var12);
                        BigDecimal var15 = convert(var13, var12);
                        WagePricing.ContractPrice var16 = new WagePricing.ContractPrice(
                           var5.id(), var12.currency(), convert(WagePricing.BOUGHT_STIPEND, var12), 720000L
                        );
                        SocietyBotsMod.requestBuyoutListing(
                           var5.id(),
                           var14.toPlainString(),
                           var15.toPlainString(),
                           var10x -> var0.execute(
                              () -> {
                                 if ("list".equals(var10x)
                                    && MARKETS.get(var0) == var1
                                    && var9.equals(SocietyBotsMod.ordinaryStamp(var8))
                                    && !locked(var0, var5.id())
                                    && !LiveHiring.negotiating(var0, var5.id())
                                    && !working(var0, var5.id())) {
                                    try {
                                       PayrollJournal var11x = LiveHiring.read(var0);
                                       if (var11x.dismissalCleanupPending(var5.id())) {
                                          return;
                                       }

                                       Employment var12x = LiveHiring.employment(var11x, var5.id());
                                       if (!var11.equals(var12x)
                                          || OwnershipGate.admission(var0, var11x, var5.id(), OwnershipRules.Transfer.BUY_FORMAL)
                                             != OwnershipRules.Result.ALLOWED) {
                                          return;
                                       }

                                       BotMarket.voluntaryOffer(UUID.randomUUID(), var12x, true, var14)
                                          .ifPresent(
                                             var7xxx -> var1.listings
                                                .putIfAbsent(
                                                   var5.id(),
                                                   new LiveBuyout.Listing(
                                                      new StaffTrade.BuyoutQuote(
                                                         var7xxx, var12x.contractId(), var12.currency(), var15, var0.getOverworld().getTime() + 24000L
                                                      ),
                                                      var16,
                                                      var5.name()
                                                   )
                                                )
                                          );
                                    } catch (IllegalArgumentException | IOException var13x) {
                                    }
                                 }
                              }
                           )
                        );
                     } catch (IllegalArgumentException | ArithmeticException | IOException var17) {
                     }
                  }
               }
            }
         );
   }

   private static BigDecimal convert(BigDecimal var0, WagePricing.Quote var1) {
      return var0.multiply(var1.unitsPerDiamond()).setScale(var1.scale(), RoundingMode.CEILING);
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      return CommandManager.literal("buyout")
         .executes(var0 -> list(var0.getSource()))
         .then(
            CommandManager.literal("offer")
               .then(
                  CommandManager.argument("name", StringArgumentType.greedyString())
                     .executes(var0 -> preview(var0.getSource(), StringArgumentType.getString(var0, "name")))
               )
         )
         .then(
            CommandManager.literal("confirm")
               .then(
                  CommandManager.argument("code", StringArgumentType.word())
                     .executes(var0 -> confirm(var0.getSource(), StringArgumentType.getString(var0, "code")))
               )
         );
   }

   private static int list(ServerCommandSource var0) {
      ServerPlayerEntity var1 = var0.getPlayer();
      if (!LiveHiring.human(var1)) {
         return 0;
      } else {
         try {
            List var2 = eligibleListings(var1).stream().map(var0x -> var0x.name() + "（" + var0x.quote().listing().price().toPlainString() + " 央行券）").toList();
            say(var1, var2.isEmpty() ? "暂无可成交的自愿挂牌。" : String.join("、", var2) + "；用 /botmod buyout offer 名字 查看条款。");
            return 1;
         } catch (IllegalArgumentException | IOException var3) {
            say(var1, "人员账本不可用。");
            return 0;
         }
      }
   }

   private static List<LiveBuyout.Listing> eligibleListings(ServerPlayerEntity var0) throws IOException {
      MinecraftServer var1 = var0.getServer();
      LiveBuyout.Market var2 = MARKETS.computeIfAbsent(var1, var0x -> new LiveBuyout.Market());
      PayrollJournal var3 = LiveHiring.read(var1);
      long var4 = var1.getOverworld().getTime();
      return var2.listings
         .values()
         .stream()
         .filter(var5 -> eligible(var1, var0, var5, var3, var4))
         .sorted(Comparator.comparing(LiveBuyout.Listing::name))
         .toList();
   }

   static List<String> uiListings(ServerPlayerEntity var0) {
      if (!LiveHiring.human(var0)) {
         return List.of();
      } else {
         try {
            return eligibleListings(var0).stream().map(LiveBuyout.Listing::name).toList();
         } catch (IllegalArgumentException | IOException var1) {
            return List.of();
         }
      }
   }

   static String uiPreview(ServerPlayerEntity var0, String var1) {
      StringBuilder var2 = new StringBuilder();
      preview(var0, var1, var2::append);
      return var2.isEmpty() ? "当前不能查看买断报价。" : var2.toString();
   }

   static String uiConfirm(ServerPlayerEntity var0, String var1) {
      StringBuilder var2 = new StringBuilder();
      confirm(var0, var1, var2::append);
      return var2.isEmpty() ? "当前不能确认买断。" : var2.toString();
   }

   private static int preview(ServerCommandSource var0, String var1) {
      ServerPlayerEntity var2 = var0.getPlayer();
      return preview(var2, var1, var1x -> say(var2, var1x));
   }

   private static int preview(ServerPlayerEntity var0, String var1, Consumer<String> var2) {
      if (LiveHiring.human(var0) && var1 != null) {
         MinecraftServer var3 = var0.getServer();
         LiveBuyout.Market var4 = MARKETS.computeIfAbsent(var3, var0x -> new LiveBuyout.Market());
         OfferNames.Match<LiveBuyout.Listing> match = OfferNames.find(var4.listings.values(), LiveBuyout.Listing::name, var1);
         if (match.ambiguous()) {
            var2.accept(OfferNames.AMBIGUOUS);
            return 0;
         }
         LiveBuyout.Listing var5 = match.value();

         try {
            long var6 = var3.getOverworld().getTime();
            PayrollJournal var8 = LiveHiring.read(var3);
            if (var5 != null) {
               OwnershipRules.Result var9 = OwnershipGate.formal(var3, var8, var0, var5.quote().listing().bot(), OwnershipRules.Transfer.BUY_FORMAL);
               if (var9 != OwnershipRules.Result.ALLOWED) {
                  var2.accept(OwnershipGate.denial(var9));
                  return 0;
               }
            }

            if (var5 != null && eligible(var3, var0, var5, var8, var6)) {
               LiveBuyout.Preview var16 = new LiveBuyout.Preview(var5, var0.getUuid(), UUID.randomUUID(), Math.min(var6 + 1200L, var5.quote().expiresAt()));
               var4.previews.put(var0.getUuid(), var16);
               StaffTrade.BuyoutQuote var10 = var5.quote();
               BigDecimal var11 = var5.stipend().wage();
               Roster.Bot var12 = BotLifecycle.entries(var3).stream().filter(var1x -> var1x.id().equals(var10.listing().bot())).findFirst().orElse(null);
               if (var12 == null) {
                  var4.previews.remove(var0.getUuid(), var16);
                  var2.accept("找不到该 Bot 的职业档案。");
                  return 0;
               } else {
                  BotOccupation.Profession var13 = var12.profession();
                  String var14 = var12.defaultContractProfession(Employment.Scheme.BUYOUT) == var13 ? "" : "（保留职业；买断不会授予受雇专属岗位或任命）";
                  var2.accept(
                     "拟买断 "
                        + var5.name()
                        + "，职业："
                        + SpawnPreset.professionLabel(var13)
                        + var14
                        + "。从家庭银行一次性付 "
                        + var10.listing().price().toPlainString()
                        + " 央行券；锁定赎身价 "
                        + var10.lockedRedemption().toPlainString()
                        + "；月津贴 "
                        + var11.toPlainString()
                        + "，家庭代付最多 12 期／"
                        + var11.multiply(BigDecimal.valueOf(12L)).toPlainString()
                        + " 央行券。Bot 要再次确认。确认请输入 /botmod buyout confirm "
                        + var16.code()
                        + "。"
                  );
                  return 1;
               }
            } else {
               var2.accept("挂牌已经结束、正在签约或 Bot 不在线。");
               return 0;
            }
         } catch (IllegalArgumentException | IOException var15) {
            var2.accept("人员账本不可用。");
            return 0;
         }
      } else {
         return 0;
      }
   }

   private static boolean eligible(MinecraftServer var0, ServerPlayerEntity var1, LiveBuyout.Listing var2, PayrollJournal var3, long var4) {
      StaffTrade.BuyoutQuote var6 = var2.quote();
      BotMarket.Listing var7 = var6.listing();

      try {
         if (OwnershipGate.formal(var0, var3, var1, var7.bot(), OwnershipRules.Transfer.BUY_FORMAL) != OwnershipRules.Result.ALLOWED) {
            return false;
         }
      } catch (IOException var8) {
         return false;
      }

      return !var3.dismissalCleanupPending(var7.bot())
         && !locked(var0, var7.bot())
         && !LiveRedemption.locked(var0, var7.bot())
         && !LiveHiring.negotiating(var0, var7.bot())
         && !working(var0, var7.bot())
         && SocietyBotsMod.isRegisteredOrdinary(var0.getPlayerManager().getPlayer(var7.bot()))
         && var6.confirmable(
            var1.getUuid(), var7.id(), var7.price(), var6.currency(), var6.lockedRedemption(), var7, LiveHiring.employment(var3, var7.bot()), var4
         );
   }

   private static int confirm(ServerCommandSource var0, String var1) {
      ServerPlayerEntity var2 = var0.getPlayer();
      return confirm(var2, var1, var1x -> say(var2, var1x));
   }

   private static int confirm(ServerPlayerEntity var0, String var1, Consumer<String> var2) {
      if (LiveHiring.human(var0) && var1 != null) {
         MinecraftServer var3 = var0.getServer();
         LiveBuyout.Market var4 = MARKETS.computeIfAbsent(var3, var0x -> new LiveBuyout.Market());
         LiveBuyout.Preview var5 = var4.previews.get(var0.getUuid());
         if (var5 != null && var5.code().equalsIgnoreCase(var1) && var0.getUuid().equals(var5.buyer()) && var3.getOverworld().getTime() < var5.expires()) {
            LiveBuyout.Listing var6 = var5.listing();
            StaffTrade.BuyoutQuote var7 = var6.quote();
            BotMarket.Listing var8 = var7.listing();
            ServerPlayerEntity var9 = var3.getPlayerManager().getPlayer(var8.bot());
            ResidentAuthority.Stamp var10 = SocietyBotsMod.ordinaryStamp(var9);

            try {
               if (var10 != null
                  && var6.equals(var4.listings.get(var8.bot()))
                  && eligible(var3, var0, var6, LiveHiring.read(var3), var3.getOverworld().getTime())
                  && var4.signing.add(var8.bot())) {
                  var4.previews.remove(var0.getUuid(), var5);
                  if (!SocietyBotsMod.requestBuyoutConsent(
                     var8.bot(),
                     var8.price().toPlainString(),
                     var7.lockedRedemption().toPlainString(),
                     var6.stipend().wage().toPlainString(),
                     var7x -> var3.execute(() -> {
                        var4.signing.remove(var8.bot());
                        if (LiveHiring.human(var0) && MARKETS.get(var3) == var4) {
                           if ("accept".equals(var7x) && var10.equals(SocietyBotsMod.ordinaryStamp(var9))) {
                              authorize(var0, var4, var5);
                           } else {
                              say(var0, "Bot 未接受，未扣款。");
                           }
                        }
                     })
                  )) {
                     var4.signing.remove(var8.bot());
                     var2.accept("模型当前不可用，未扣款。");
                     return 0;
                  } else {
                     var2.accept("开始核对这份条款，尚未扣款。");
                     return 1;
                  }
               } else {
                  var2.accept("挂牌已变化，未成交。");
                  return 0;
               }
            } catch (IllegalArgumentException | IOException var11) {
               var2.accept("人员账本不可用。");
               return 0;
            }
         } else {
            var2.accept("确认码不存在或已过期。");
            return 0;
         }
      } else {
         return 0;
      }
   }

   private static void authorize(ServerPlayerEntity var0, LiveBuyout.Market var1, LiveBuyout.Preview var2) {
      MinecraftServer var3 = var0.getServer();
      LiveBuyout.Listing var4 = var2.listing();
      StaffTrade.BuyoutQuote var5 = var4.quote();
      BotMarket.Listing var6 = var5.listing();
      UUID var7 = var6.bot();

      try {
         PayrollJournal var8 = LiveHiring.read(var3);
         long var9 = var3.getOverworld().getTime();
         if (var9 >= var2.expires() || !var4.equals(var1.listings.get(var7)) || !eligible(var3, var0, var4, var8, var9)) {
            say(var0, "挂牌或合同状态已变化，未扣款。");
            return;
         }

         StaffTrade.BuyoutCheckout var11 = var5.reserve(
               var0.getUuid(),
               var6.id(),
               var6.price(),
               var5.currency(),
               var5.lockedRedemption(),
               var6,
               LiveHiring.employment(var8, var7),
               var9,
               false,
               var2.attempt(),
               var4.stipend()
            )
            .orElseThrow();
         BigDecimal var12 = var4.stipend().wage();
         if (!HouseholdBank.authorize(var0, var6.id(), var7, var5.currency(), var12, var12.multiply(BigDecimal.valueOf(12L)), Long.MAX_VALUE)
            || !HouseholdBank.authorize(var0, var2.attempt(), var7, var5.currency(), var6.price(), var6.price(), Long.MAX_VALUE)) {
            HouseholdBank.revoke(var0, var6.id());
            var1.listings.remove(var7, var4);
            say(var0, "家庭银行未批准这两项授权，未扣款。");
            return;
         }

         BuyoutJournal var13 = journal(var3);
         if (!var13.lock(var11)) {
            HouseholdBank.revoke(var0, var6.id());
            HouseholdBank.revoke(var0, var2.attempt());
            var1.listings.remove(var7, var4);
            say(var0, "交易预留失败，没有提交扣款。");
            return;
         }

         var1.listings.remove(var7, var4);
         settle(var3, var13, var11);
      } catch (RuntimeException | IOException var14) {
         say(var0, "交易未确认完成；如已保存交易，会按原编号继续核对，不要另付。");
      }
   }

   private static void settle(MinecraftServer var0, BuyoutJournal var1, StaffTrade.BuyoutCheckout var2) throws IOException {
      StaffTrade.BuyoutPayment var3 = var2.payment();
      BotMarket.Payment var4 = var3.movement();
      PayrollJournal var5 = LiveHiring.read(var0);
      Employment var6 = LiveHiring.employment(var5, var4.payee());
      boolean var7 = var2.quote().independentStatus().equals(var6.contractId()) && var6.scheme() == Employment.Scheme.INDEPENDENT;
      HouseholdBank var8 = HouseholdBank.connect(var0, var4.payer(), var2.pending().attempt());
      if (var8 != null) {
         Employment.Wage var9 = new Employment.Wage(var4.payer(), var4.payee(), var4.amount(), 0L, var4.reference());
         Employment.Receipt var10 = var8.receipt(var9, var3.currency());
         boolean var11 = BotLifecycle.entries(var0).stream().noneMatch(var1x -> var1x.id().equals(var4.payer()))
            || LiveHiring.employment(var5, var4.payer()).scheme() == Employment.Scheme.INDEPENDENT;
         boolean var12 = var7
            && var11
            && OwnershipGate.admission(var0, var5, var4.payee(), OwnershipRules.Transfer.BUY_FORMAL) == OwnershipRules.Result.ALLOWED;
         if (var10 == Employment.Receipt.NOT_FOUND && var12 && !var5.dismissalCleanupPending(var4.payee()) && !working(var0, var4.payee())) {
            var10 = var8.post(var9, var3.currency());
         }

         ServerPlayerEntity var13 = var0.getPlayerManager().getPlayer(var4.payer());
         if (var10 == Employment.Receipt.INSUFFICIENT) {
            if (var1.releaseDeclined(var2, var3, () -> revokeDeclined(var0, var2, var4, var3.currency())) && LiveHiring.human(var13)) {
               say(var13, "家庭余额不足，买断未成交。");
            }
         } else if (var10 == Employment.Receipt.PAID
            && (var12 || var6.scheme() == Employment.Scheme.BUYOUT && var6.contractId().equals(var2.pending().id()) && var4.payer().equals(var6.employer()))
            && var1.finishPaid(var2, var3, var6, var0.getOverworld().getTime(), working(var0, var4.payee()), var5)
            && LiveHiring.human(var13)) {
            say(var13, "买断到账，已加入人员名册；原报价的赎身价已锁定。");
         }
      }
   }

   private static boolean revokeDeclined(MinecraftServer var0, StaffTrade.BuyoutCheckout var1, BotMarket.Payment var2, String var3) {
      try {
         return LiveBuyout.DeclineBridge.REVOKE
               .invoke(
                  null,
                  var0,
                  var2.payer(),
                  var2.payee(),
                  var1.pending().id(),
                  var1.pending().attempt(),
                  HouseholdBank.operation(new Employment.Wage(var2.payer(), var2.payee(), var2.amount(), 0L, var2.reference())),
                  var3,
                  var2.amount()
               ) instanceof Enum var5
            && "PAID".equals(var5.name());
      } catch (RuntimeException | LinkageError | ReflectiveOperationException var6) {
         return false;
      }
   }

   public static boolean permitsDeclinedRevocation(MinecraftServer var0, UUID var1, UUID var2, UUID var3, UUID var4, UUID var5, String var6, BigDecimal var7) {
      if (var0 != null && var0.isOnThread() && var2 != null && var1 != null && var3 != null && var4 != null && var5 != null && var6 != null && var7 != null) {
         try {
            StaffTrade.BuyoutCheckout var8 = journal(var0).pending(var2).orElse(null);
            if (var8 != null && var1.equals(var8.pending().employer()) && var3.equals(var8.pending().id()) && var4.equals(var8.pending().attempt())) {
               StaffTrade.BuyoutPayment var9 = var8.payment();
               BotMarket.Payment var10 = var9.movement();
               return var6.equals(var9.currency())
                  && var7.compareTo(var10.amount()) == 0
                  && var5.equals(HouseholdBank.operation(new Employment.Wage(var1, var2, var10.amount(), 0L, var10.reference())));
            } else {
               return false;
            }
         } catch (RuntimeException | IOException var11) {
            return false;
         }
      } else {
         return false;
      }
   }

   private static void say(ServerPlayerEntity var0, String var1) {
      var0.sendMessage(Text.literal("【买断】" + var1), false);
   }

   private static final class DeclineBridge {
      static final Method REVOKE = lookup();

      private static Method lookup() {
         try {
            return Class.forName("dev.jdguo.bank.api.BotBuyoutCleanup")
               .getMethod("revokeDeclined", MinecraftServer.class, UUID.class, UUID.class, UUID.class, UUID.class, UUID.class, String.class, BigDecimal.class);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var0) {
            return null;
         }
      }
   }

   private record Listing(StaffTrade.BuyoutQuote quote, WagePricing.ContractPrice stipend, String name) {
   }

   private static final class Market {
      final Map<UUID, LiveBuyout.Listing> listings = new HashMap<>();
      final Map<UUID, LiveBuyout.Preview> previews = new HashMap<>();
      final Set<UUID> signing = new HashSet<>();
      int cursor;
   }

   private record Preview(LiveBuyout.Listing listing, UUID buyer, UUID attempt, long expires) {
      String code() {
         return this.attempt.toString().substring(0, 8);
      }
   }
}
