package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.OwnershipRules;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.Roster;
import dev.societybots.core.SpawnPreset;
import dev.societybots.core.StaffTrade;
import dev.societybots.core.WagePricing;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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

final class LiveHiring {
   private static final int AUTHORIZED_PERIODS = 12;
   private static final long LISTING_TIME = 24000L;
   private static final long REQUEST_TIME = 1200L;
   private static final Map<MinecraftServer, LiveHiring.State> MARKETS = new WeakHashMap<>();

   private LiveHiring() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(MARKETS::remove);
      ServerTickEvents.END_SERVER_TICK
         .register(
            var0 -> {
               if (var0.getTicks() % 120 == 13 && !var0.getPlayerManager().getPlayerList().stream().noneMatch(LiveHiring::human)) {
                  LiveHiring.State var1 = market(var0);
                  long var2 = now(var0);
                  var1.availability.values().removeIf(var2x -> !var2x.open() || var2 >= var2x.expiry());
                  var1.quotes.values().removeIf(var2x -> var2 >= var2x.offer().expiresAt());

                  try {
                     List var4 = BotLifecycle.entries(var0);
                     if (var4.isEmpty()) {
                        return;
                     }

                     Roster.Bot var5 = (Roster.Bot)var4.get(Math.floorMod(var1.next++, var4.size()));
                     UUID var6 = var5.id();
                     if (var1.availability.containsKey(var6)
                        || var1.negotiating.contains(var6)
                        || LiveBuyout.locked(var0, var6)
                        || LiveRedemption.locked(var0, var6)) {
                        return;
                     }

                     ServerPlayerEntity var7 = var0.getPlayerManager().getPlayer(var6);
                     ResidentAuthority.Stamp var8 = SocietyBotsMod.ordinaryStamp(var7);
                     if (var8 == null) {
                        return;
                     }

                     PayrollJournal var9 = read(var0);
                     if (var9.dismissalCleanupPending(var6)) {
                        return;
                     }

                     Employment var10 = employment(var9, var6);
                     if (OwnershipGate.admission(var0, var9, var6, OwnershipRules.Transfer.HIRE_FORMAL) != OwnershipRules.Result.ALLOWED) {
                        return;
                     }

                     SocietyBotsMod.requestHiringAvailability(
                        var6,
                        var6x -> var0.execute(
                           () -> {
                              if ("list".equals(var6x) && MARKETS.get(var0) == var1 && var8.equals(SocietyBotsMod.ordinaryStamp(var7))) {
                                 try {
                                    PayrollJournal var7x = read(var0);
                                    if (var7x.dismissalCleanupPending(var6)) {
                                       return;
                                    }

                                    Employment var8x = employment(var7x, var6);
                                    if (!var10.equals(var8x)
                                       || OwnershipGate.admission(var0, var7x, var6, OwnershipRules.Transfer.HIRE_FORMAL) != OwnershipRules.Result.ALLOWED) {
                                       return;
                                    }

                                    long var9x = now(var0);
                                    StaffTrade.Availability.optIn(var6, var8x, var9x, var9x + 24000L, true)
                                       .ifPresent(var2xxx -> var1.availability.putIfAbsent(var6, var2xxx));
                                 } catch (IllegalArgumentException | IOException var11x) {
                                 }
                              }
                           }
                        )
                     );
                  } catch (IllegalArgumentException | IOException var11) {
                  }
               }
            }
         );
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      return CommandManager.literal("hiring")
         .executes(var0 -> list(var0.getSource()))
         .then(
            CommandManager.literal("offer")
               .then(
                  CommandManager.argument("name", StringArgumentType.greedyString())
                     .executes(var0 -> preview(var0.getSource(), StringArgumentType.getString(var0, "name"), ""))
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
      if (!human(var1)) {
         return 0;
      } else {
         try {
            List var2 = listingNames(var1.getServer());
            say(var1, var2.isEmpty() ? "现在没有在线且自愿挂牌的 Bot。" : "自愿求职：" + String.join("、", var2) + "。使用 /botmod hiring offer 名字 查看职业、合同和授权。");
            return 1;
         } catch (IllegalArgumentException | IOException var3) {
            say(var1, "人员账本不可用。");
            return 0;
         }
      }
   }

   private static List<String> listingNames(MinecraftServer var0) throws IOException {
      PayrollJournal var1 = read(var0);
      Map var2 = market(var0).availability;
      long var3 = now(var0);
      return BotLifecycle.entries(var0)
         .stream()
         .filter(
            var5 -> {
               StaffTrade.Availability var6 = (StaffTrade.Availability)var2.get(var5.id());
               return var5.defaultContractProfession(Employment.Scheme.WAGED) != BotOccupation.Profession.NONE
                  && var6 != null
                  && !var1.dismissalCleanupPending(var5.id())
                  && !LiveBuyout.locked(var0, var5.id())
                  && !LiveRedemption.locked(var0, var5.id())
                  && var6.active(employment(var1, var5.id()), var3)
                  && visible(var0, var1, var5.id())
                  && SocietyBotsMod.isRegisteredOrdinary(var0.getPlayerManager().getPlayer(var5.id()));
            }
         )
         .map(Roster.Bot::name)
         .toList();
   }

   private static boolean visible(MinecraftServer var0, PayrollJournal var1, UUID var2) {
      try {
         return OwnershipGate.admission(var0, var1, var2, OwnershipRules.Transfer.HIRE_FORMAL) == OwnershipRules.Result.ALLOWED;
      } catch (IOException var3) {
         return false;
      }
   }

   static List<String> uiListings(ServerPlayerEntity var0) {
      if (!human(var0)) {
         return List.of();
      } else {
         try {
            return listingNames(var0.getServer());
         } catch (IllegalArgumentException | IOException var1) {
            return List.of();
         }
      }
   }

   static List<String> uiProfessions(MinecraftServer var0) {
      return BotLifecycle.entries(var0).stream().map(var0x -> var0x.name() + ":" + var0x.profession().name().toLowerCase(Locale.ROOT)).toList();
   }

   static String uiPreview(ServerPlayerEntity var0, String var1, String var2) {
      StringBuilder var3 = new StringBuilder();
      preview(var0, var1, var2, var3::append);
      return var3.isEmpty() ? "当前不能查看雇佣报价。" : var3.toString();
   }

   static String uiConfirm(ServerPlayerEntity var0, String var1) {
      StringBuilder var2 = new StringBuilder();
      confirm(var0, var1, var2::append);
      return var2.isEmpty() ? "当前不能确认雇佣。" : var2.toString();
   }

   private static int preview(ServerCommandSource var0, String var1, String var2) {
      ServerPlayerEntity var3 = var0.getPlayer();
      return preview(var3, var1, var2, var1x -> say(var3, var1x));
   }

   private static int preview(ServerPlayerEntity var0, String var1, String var2, Consumer<String> var3) {
      if (human(var0) && var1 != null && var2 != null) {
         MinecraftServer var4 = var0.getServer();
         LiveHiring.State var5 = market(var4);

         try {
            OfferNames.Match<Roster.Bot> match = OfferNames.find(BotLifecycle.entries(var4), Roster.Bot::name, var1);
            if (match.ambiguous()) {
               var3.accept(OfferNames.AMBIGUOUS);
               return 0;
            }
            Roster.Bot var6 = match.value();
            if (var6 != null && SocietyBotsMod.isRegisteredOrdinary(var4.getPlayerManager().getPlayer(var6.id()))) {
               BotOccupation.Profession var7 = var6.defaultContractProfession(Employment.Scheme.WAGED);
               if (var7 == BotOccupation.Profession.NONE) {
                  var3.accept("这位居民尚无可招募职业。");
                  return 0;
               } else if (!var2.isBlank() && !var7.name().equalsIgnoreCase(var2)) {
                  var3.accept("职业不可改，请用新版界面直接选择这位 Bot。");
                  return 0;
               } else {
                  StaffTrade.Availability var8 = var5.availability.get(var6.id());
                  long var9 = now(var4);
                  PayrollJournal var11 = read(var4);
                  if (var11.dismissalCleanupPending(var6.id())) {
                     var3.accept("原合同清理还未完成。");
                     return 0;
                  } else {
                     OwnershipRules.Result var12 = OwnershipGate.formal(var4, var11, var0, var6.id(), OwnershipRules.Transfer.HIRE_FORMAL);
                     if (var12 != OwnershipRules.Result.ALLOWED) {
                        var3.accept(OwnershipGate.denial(var12));
                        return 0;
                     } else {
                        Employment var13 = employment(var11, var6.id());
                        if (var8 != null && !LiveBuyout.locked(var4, var6.id()) && var8.active(var13, var9)) {
                           StaffEconomy.Snapshot var14 = StaffEconomy.read(var0);
                           Optional var15 = StaffEconomy.quote("note");
                           if (var14.ready() && !var15.isEmpty()) {
                              BotOccupation var16 = new BotOccupation(
                                 Employment.Scheme.WAGED, var0.getUuid(), BotOccupation.Labor.STANDARD, var7, BotOccupation.Branch.AUTO
                              );
                              int var17 = var7.military() ? var6.skills().combatGeneral() : var6.skills().work(var7);
                              WagePricing.ContractPrice var18 = WagePricing.suggestMonthly(var6.id(), var16, var17, (WagePricing.Quote)var15.orElseThrow());
                              String var19 = var14.settings().getProperty(var0.getUuid() + ".proposal." + var6.id());
                              if (var19 != null && var19.startsWith("note ")) {
                                 var18 = WagePricing.custom(var6.id(), "note", new BigDecimal(var19.substring(5)), 720000L, 4);
                              }

                              long var20 = Math.min(var9 + 1200L, var8.expiry());
                              StaffTrade.HireOffer var22 = new StaffTrade.HireOffer(
                                 UUID.randomUUID(),
                                 var8.listing(),
                                 var13.contractId(),
                                 var0.getUuid(),
                                 var6.id(),
                                 var7,
                                 var18,
                                 var20,
                                 StaffTrade.HireStage.OFFERED
                              );
                              LiveHiring.Quote var23 = new LiveHiring.Quote(
                                 var0.getUuid(),
                                 var22,
                                 var6.name(),
                                 var22.id().toString().substring(0, 8),
                                 var20 + 8640000L + 1L,
                                 var18.wage().multiply(BigDecimal.valueOf(12L))
                              );
                              var5.quotes.put(var0.getUuid(), var23);
                              var3.accept(
                                 "拟雇佣 "
                                    + var6.name()
                                    + "，职业："
                                    + SpawnPreset.professionLabel(var6.profession())
                                    + (var6.profession() != var7 ? "（先按士兵签约，军官需任命）" : "")
                                    + "，每 30 游戏日 "
                                    + var18.wage().toPlainString()
                                    + " 央行券。只从家庭银行账户付，无预扣；授权总额上限 "
                                    + var23.limit().toPlainString()
                                    + "，到上限或期满暂停。Bot 必须同意。"
                                    + stewardAppointment(var7)
                                    + "确认请输入 /botmod hiring confirm "
                                    + var23.code()
                                    + "。"
                              );
                              return 1;
                           } else {
                              var3.accept("人员账本或银行央行券报价不可用。");
                              return 0;
                           }
                        } else {
                           var3.accept("这位 Bot 未挂牌或挂牌已结束。");
                           return 0;
                        }
                     }
                  }
               }
            } else {
               var3.accept("没有这位在线 Bot。");
               return 0;
            }
         } catch (IllegalArgumentException | ArithmeticException | IOException var24) {
            var3.accept("岗位、工资或账本不可用。");
            return 0;
         }
      } else {
         return 0;
      }
   }

   private static int confirm(ServerCommandSource var0, String var1) {
      ServerPlayerEntity var2 = var0.getPlayer();
      return confirm(var2, var1, var1x -> say(var2, var1x));
   }

   private static int confirm(ServerPlayerEntity var0, String var1, Consumer<String> var2) {
      if (human(var0) && var1 != null) {
         MinecraftServer var3 = var0.getServer();
         LiveHiring.State var4 = market(var3);
         LiveHiring.Quote var5 = var4.quotes.get(var0.getUuid());
         if (var5 != null && var5.code().equals(var1) && var5.owner().equals(var0.getUuid()) && now(var3) < var5.offer().expiresAt()) {
            StaffTrade.HireOffer var6 = var5.offer();

            try {
               OwnershipRules.Result var7 = OwnershipGate.formal(var3, read(var3), var0, var6.worker(), OwnershipRules.Transfer.HIRE_FORMAL);
               if (var7 != OwnershipRules.Result.ALLOWED) {
                  var2.accept(OwnershipGate.denial(var7));
                  return 0;
               }
            } catch (IOException var9) {
               var2.accept("人员归属无法核对，未签约。");
               return 0;
            }

            ServerPlayerEntity var10 = var3.getPlayerManager().getPlayer(var6.worker());
            ResidentAuthority.Stamp var8 = SocietyBotsMod.ordinaryStamp(var10);
            if (var8 != null && !LiveBuyout.locked(var3, var6.worker()) && var4.negotiating.add(var6.worker())) {
               var4.quotes.remove(var0.getUuid(), var5);
               if (!SocietyBotsMod.requestHireConsent(var6.worker(), var6.job().name(), var6.wage().wage().toPlainString(), var7x -> var3.execute(() -> {
                  var4.negotiating.remove(var6.worker());
                  if (human(var0) && MARKETS.get(var3) == var4) {
                     if ("accept".equals(var7x) && var8.equals(SocietyBotsMod.ordinaryStamp(var10))) {
                        finish(var0, var5, var4);
                     } else {
                        say(var0, "Bot 未接受这份合同。没有扣款。");
                     }
                  }
               }))) {
                  var4.negotiating.remove(var6.worker());
                  var2.accept("动作模型当前不可用，未提交合同。");
                  return 0;
               } else {
                  var2.accept("已把相同条款交给 " + var5.name() + " 确认。");
                  return 1;
               }
            } else {
               var2.accept("Bot 不在线或正处理另一份合同。");
               return 0;
            }
         } else {
            var2.accept("报价不存在或已过期。");
            return 0;
         }
      } else {
         return 0;
      }
   }

   private static void finish(ServerPlayerEntity var0, LiveHiring.Quote var1, LiveHiring.State var2) {
      MinecraftServer var3 = var0.getServer();
      StaffTrade.HireOffer var4 = var1.offer();
      ServerPlayerEntity var5 = var3.getPlayerManager().getPlayer(var4.worker());
      if (LiveWars.recruitmentSealed(var0, var5 != null && var5.getServerWorld() == var0.getServerWorld() ? var5.getBlockPos() : null)) {
         say(var0, "该地块处于军事占领，不能在这里签约招工。");
      } else {
         StaffTrade.Availability var6 = var2.availability.get(var4.worker());

         try {
            if (LiveBuyout.locked(var3, var4.worker()) || LiveRedemption.locked(var3, var4.worker())) {
               say(var0, "该 Bot 有尚未结清的买断交易。");
               return;
            }

            PayrollJournal var7 = read(var3);
            if (var7.dismissalCleanupPending(var4.worker())) {
               say(var0, "原合同清理还未完成。");
               return;
            }

            OwnershipRules.Result var8 = OwnershipGate.formal(var3, var7, var0, var4.worker(), OwnershipRules.Transfer.HIRE_FORMAL);
            if (var8 != OwnershipRules.Result.ALLOWED) {
               say(var0, OwnershipGate.denial(var8));
               return;
            }

            Employment var9 = employment(var7, var4.worker());
            long var10 = now(var3);
            StaffTrade.HireOffer var12 = var4.decide(var4.worker(), var9, var6, var10, true);
            if (var12.start(var0.getUuid(), var9, var6, var10, 3, true).isEmpty()) {
               say(var0, "挂牌或合同已变化，未签约。");
               return;
            }

            if (!HouseholdBank.authorize(var0, var4.id(), var4.worker(), var4.wage().currency(), var4.wage().wage(), var1.limit(), var1.mandateExpires())) {
               say(var0, "银行未建立代付授权。请先开立家庭银行账户。");
               return;
            }

            if (!var12.activate(var0.getUuid(), var9, var6, var10, 3, true, var7)) {
               HouseholdBank.revoke(var0, var4.id());
               say(var0, "未能保存合同，没有发薪。");
               return;
            }

            var2.availability.remove(var4.worker(), var6);
            say(var0, var1.name() + " 已接受雇佣并加入人员名单。首期在 30 游戏日后到期。" + stewardAppointment(var4.job()));
         } catch (IllegalArgumentException | ArithmeticException | IOException var13) {
            say(var0, "账本不可用，未建立合同。");
         }
      }
   }

   static boolean negotiating(MinecraftServer var0, UUID var1) {
      LiveHiring.State var2 = MARKETS.get(var0);
      return var2 != null && var2.negotiating.contains(var1);
   }

   private static LiveHiring.State market(MinecraftServer var0) {
      return MARKETS.computeIfAbsent(var0, var0x -> new LiveHiring.State());
   }

   private static String stewardAppointment(BotOccupation.Profession var0) {
      return var0 == BotOccupation.Profession.HOUSEHOLD_STEWARD ? "签约不等于任命；须在「家庭人员」任命管家，再由其处理已授权的到期发薪。" : "";
   }

   private static long now(MinecraftServer var0) {
      return var0.getOverworld().getTime();
   }

   static PayrollJournal read(MinecraftServer var0) throws IOException {
      return PayrollJournal.read(var0.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"));
   }

   static Employment employment(PayrollJournal var0, UUID var1) {
      return var0.entries()
         .stream()
         .map(Payroll.State::agreement)
         .filter(var1x -> var1x.bot().equals(var1))
         .findFirst()
         .orElseGet(
            () -> new Employment(
               UUID.nameUUIDFromBytes(("societybots:independent:" + var1).getBytes(StandardCharsets.UTF_8)),
               var1,
               null,
               Employment.Scheme.INDEPENDENT,
               null,
               0L,
               0
            )
         );
   }

   static boolean human(ServerPlayerEntity var0) {
      if (var0 == null || var0.getServer() == null) return false;
      var canonical = var0.getServer().getPlayerManager().getPlayer(var0.getUuid());
      return canonical != null && canonical.isAlive() && !ResidentActors.fake(canonical);
   }

   private static void say(ServerPlayerEntity var0, String var1) {
      var0.sendMessage(Text.literal("【雇佣】" + var1), false);
   }

   private record Quote(UUID owner, StaffTrade.HireOffer offer, String name, String code, long mandateExpires, BigDecimal limit) {
   }

   private static final class State {
      final Map<UUID, StaffTrade.Availability> availability = new HashMap<>();
      final Map<UUID, LiveHiring.Quote> quotes = new HashMap<>();
      final Set<UUID> negotiating = new HashSet<>();
      int next;
   }
}
