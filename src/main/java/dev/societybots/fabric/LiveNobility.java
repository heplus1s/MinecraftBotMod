package dev.societybots.fabric;

import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.Employment;
import dev.societybots.core.NobilityLedger;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.PayrollWindow;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.Roster;
import dev.societybots.core.WarLedger;
import dev.societybots.militia.LightUnitEconomy;
import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.UserCache;
import net.minecraft.util.WorldSavePath;

public final class LiveNobility {
   static final int REQUEST_LORD = 1;
   static final int GRANT_LORD = 2;
   static final int REQUEST_KING = 3;
   static final int APPROVE_KING = 4;
   static final int TRANSFER = 5;
   static final int SWAP = 6;
   static final int ACCEPT = 7;
   static final int REJECT = 8;
   static final int APPOINT = 9;
   static final int DISMISS = 10;
   static final int FORWARD = 11;
   static final int AFTER_WAR = 12;
   private static final Map<MinecraftServer, NobilityLedger> BOOKS = new WeakHashMap<>();
   private static final Map<MinecraftServer, Set<UUID>> DECIDING = new WeakHashMap<>();
   private static final Map<MinecraftServer, Map<UUID, Long>> ROUTED = new WeakHashMap<>();
   private static final Map<MinecraftServer, Map<UUID, Long>> AUDIENCES = new WeakHashMap<>();
   private static final long ACTIVE_WINDOW = 48000L;
   private static LiveNobility.Settings settings = LiveNobility.Settings.DEFAULT;

   private LiveNobility() {
   }

   public static void install() {
      ServerLifecycleEvents.SERVER_STARTING.register(var0 -> settings = loadSettings());
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         BOOKS.remove(var0);
         DECIDING.remove(var0);
         ROUTED.remove(var0);
         AUDIENCES.remove(var0);
      });
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         if (var0.getTicks() % 200 == 139) {
            tick(var0);
         }
      });
      ServerLivingEntityEvents.AFTER_DEATH
         .register(
            (var0, var1) -> {
               if(var0 instanceof ServerPlayerEntity deceased) {
                  try {
                     var ledger=book(deceased.getServer());
                     var office=ledger.office(deceased.getUuid()).orElse(null);
                     if(office!=null && ledger.appoint(office,null)) refreshTitleViews(deceased.getServer());
                  } catch (RuntimeException | IOException ignored) {
                  }
               }
               Entity var4;
               if (var0 instanceof ServerPlayerEntity var2 && (var4 = var1.getAttacker()) instanceof ServerPlayerEntity) {
                  ServerPlayerEntity var3 = (ServerPlayerEntity)var4;
                  MinecraftServer var5 = var3.getServer();
                  long var6 = now(var5);
                  if (authenticated(var3, true)
                     && authenticated(var2, false)
                     && var3 != var2
                     && !var3.isCreative()
                     && !var3.isSpectator()
                     && !var2.isCreative()
                     && !var2.isSpectator()
                     && var3.getWorld() == var2.getWorld()) {
                     try {
                        if (!LiveDiplomacy.foundingHostile(var5, var3.getUuid(), var2.getUuid())) {
                           return;
                        }

                        NobilityLedger var8 = book(var5);
                        LiveNobility.Facts var9 = facts(var5, var8);
                        if (!first(var5, var9, var3.getUuid()) || !first(var5, var9, var2.getUuid())) {
                           return;
                        }

                        NobilityLedger.Crown var10 = var8.crown(var2.getUuid()).orElse(null);
                        if (var10 != null) {
                           var8.recordVictory(var3.getUuid(), var10, var6);
                        }
                     } catch (RuntimeException | IOException var11) {
                     }
                  }
               }
            }
         );
   }

   private static LiveNobility.Settings loadSettings() {
      Path var0 = FabricLoader.getInstance().getConfigDir().resolve("societybots-nobility.properties");
      if (Files.notExists(var0)) {
         return LiveNobility.Settings.DEFAULT;
      } else {
         Properties var1 = new Properties();

         try (BufferedReader reader = Files.newBufferedReader(var0)) {
            var1.load(reader);
            return new LiveNobility.Settings(
               (long)number(var1, "minSavings", 500, 1, 1000000000),
               number(var1, "stableResidenceTicks", 1200, 1, 240000),
               number(var1, "arrearsLookbackTicks", 24000, 1, 2400000),
               number(var1, "kingVassals", 3, 3, 64)
            );
         } catch (IllegalArgumentException | IOException var13) {
            return LiveNobility.Settings.DEFAULT;
         }
      }
   }

   private static int number(Properties var0, String var1, int var2, int var3, int var4) {
      int var5 = Integer.parseInt(var0.getProperty(var1, Integer.toString(var2)).strip());
      return Math.max(var3, Math.min(var4, var5));
   }

   private static boolean ready(MinecraftServer var0) {
      return var0 != null && var0.isOnThread();
   }

   private static long now(MinecraftServer var0) {
      return var0 == null ? 0L : Math.max(0L, var0.getOverworld().getTime());
   }

   private static NobilityLedger book(MinecraftServer var0) throws IOException {
      if (!ready(var0)) {
         throw new IOException("nobility access off server");
      } else {
         NobilityLedger var1 = BOOKS.get(var0);
         if (var1 == null) {
            var1 = NobilityLedger.read(var0.getSavePath(WorldSavePath.ROOT).resolve("societybots-nobility.tsv"));
            BOOKS.put(var0, var1);
         }

         return var1;
      }
   }

   private static LiveNobility.Facts facts(MinecraftServer var0, NobilityLedger var1) throws IOException {
      LinkedHashMap var2 = new LinkedHashMap();
      HashSet var3 = new HashSet();

      for (Roster.Bot var4 : BotLifecycle.entries(var0)) {
         var3.add(var4.id());
         var2.put(var4.id(), var4.name());
      }

      for (ServerPlayerEntity var8 : var0.getPlayerManager().getPlayerList()) {
         if (!ResidentActors.fake(var8)) {
            var2.put(var8.getUuid(), var8.getGameProfile().getName());
         }
      }

      var var9 = new LinkedHashSet<>(var1.tracked());
      var1.crowns().forEach(var1x -> {
         var9.add(var1x.king());
         if (var1x.chancellor() != null) {
            var9.add(var1x.chancellor());
         }
      });

      for (UUID var11 : var9) {
         if (!var2.containsKey(var11)) {
            UserCache var7 = var0.getUserCache();
            if (var7 != null) {
               var7.getByUuid(var11).ifPresent(var2x -> var2.put(var11, var2x.getName()));
            }
         }
      }

      return new LiveNobility.Facts(LiveHiring.read(var0), Map.copyOf(var2), Set.copyOf(var3));
   }

   private static boolean authenticated(ServerPlayerEntity var0, boolean var1) {
      if (var0 != null && var0.getServer() != null && var0.getServer().getPlayerManager().getPlayer(var0.getUuid()) == var0 && (!var1 || var0.isAlive())) {
         return !ResidentActors.fake(var0)
            ? true
            : !var0.hasPermissionLevel(1) && !var0.getServer().getPlayerManager().isOperator(var0.getGameProfile()) && BotLifecycle.enrolled(var0);
      } else {
         return false;
      }
   }

   private static boolean first(MinecraftServer var0, LiveNobility.Facts var1, UUID var2) {
      if (var2 == null) {
         return false;
      } else if (var1.formal.contains(var2)) {
         return LiveHiring.employment(var1.payroll, var2).scheme() == Employment.Scheme.INDEPENDENT;
      } else {
         try {
            return LiveDiplomacy.foundingHuman(var0, var2);
         } catch (IOException var3) {
            return false;
         }
      }
   }

   public static NobilityLedger.Rank rank(MinecraftServer var0, UUID var1) {
      try {
         return !LiveDiplomacy.foundingSubject(var0, var1) ? NobilityLedger.Rank.FREE : book(var0).rank(var1);
      } catch (RuntimeException | IOException var2) {
         return NobilityLedger.Rank.FREE;
      }
   }

   static java.util.function.Function<UUID,NobilityLedger.Rank> fealtyRanks(MinecraftServer server) throws IOException {
      return book(server)::rank;
   }

   static boolean mayPledge(MinecraftServer server,UUID subject) {
      try {
         return DiplomacyLedger.vassalRankAllows(fealtyRanks(server).apply(subject));
      } catch (RuntimeException | IOException ignored) {
         return false;
      }
   }

   public static boolean mayLead(MinecraftServer var0, UUID var1) {
      return rank(var0, var1) != NobilityLedger.Rank.FREE;
   }

   private static boolean active(MinecraftServer var0, UUID var1) {
      ServerPlayerEntity var2 = var0.getPlayerManager().getPlayer(var1);
      return authenticated(var2, true) && (!ResidentActors.fake(var2) || SocietyBotsMod.isRegisteredOrdinary(var2));
   }

   private static LiveNobility.Census census(MinecraftServer var0, LiveNobility.Facts var1, UUID var2, long var3) throws IOException {
      int var5 = LightUnitEconomy.titleLivingDependants(var0, var2);
      boolean var6 = LightUnitEconomy.titlePayrollAlert(var0, var2);

      for (Payroll.State var7 : var1.payroll.entries()) {
         Employment var9 = var7.agreement();
         if (var2.equals(var9.employer())) {
            ServerPlayerEntity var10 = var0.getPlayerManager().getPlayer(var9.bot());
            if (var1.formal.contains(var9.bot()) && (var10 == null || var10.isAlive()) && !var1.payroll.dismissalCleanupPending(var9.bot())) {
               var5++;
            }

            if (var9.terms() != null) {
               var6 |= var9.consecutiveMisses() > 0
                  || var7.attempt() > 0
                  || var7.pending() != null
                  || PayrollWindow.status(var3, var9.nextPeriod()) == PayrollWindow.Status.OVERDUE;
            }
         }
      }

      return new LiveNobility.Census(var5, var6);
   }

   private static LiveNobility.Qualification qualification(
      MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, long var4, boolean var6
   ) throws IOException {
      if (!first(var0, var2, var3)) {
         return new LiveNobility.Qualification(false, false, 0, false, false);
      } else {
         LiveNobility.Census var7 = census(var0, var2, var3, var4);
         boolean var8 = VillageSettlements.lordResidence(var0, var3);
         if (var6) {
            var1.observe(var3, var8, var7.arrears, active(var0, var3), var4);
         }

         BigDecimal var9 = VillageSettlements.titleSavings(var0, var3);
         BigDecimal var10 = VillageSettlements.titleReserve(var0, var3);
         boolean var11 = var9 != null && var10 != null && var10.signum() >= 0 && var9.compareTo(var10.add(BigDecimal.valueOf(settings.minimum))) >= 0;
         return new LiveNobility.Qualification(
            true, var11, var7.dependents, var8 && var1.settled(var3, var4, settings.stable), !var7.arrears && !var1.recentArrears(var3, var4, settings.arrears)
         );
      }
   }

   public static LiveNobility.Qualification qualification(MinecraftServer var0, UUID var1) {
      try {
         NobilityLedger var2 = book(var0);
         return qualification(var0, var2, facts(var0, var2), var1, now(var0), false);
      } catch (RuntimeException | IOException var3) {
         return new LiveNobility.Qualification(false, false, 0, false, false);
      }
   }

   private static boolean activeLord(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, long var4) throws IOException {
      return var1.rank(var3) == NobilityLedger.Rank.LORD
         && (active(var0, var3) || var1.current(var3, var4, 48000L))
         && qualification(var0, var1, var2, var3, var4, false).qualifies();
   }

   private static int lords(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, long var4) throws IOException {
      int var6 = 0;

      for (UUID var7 : LiveDiplomacy.foundingVassals(var0, var3)) {
         if (activeLord(var0, var1, var2, var7, var4)) {
            var6++;
         }
      }

      return var6;
   }

   private static boolean hasKings(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2) {
      return var1.crowns().stream().anyMatch(var2x -> first(var0, var2, var2x.king()));
   }

   private static NobilityLedger.Crown crown(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3) {
      return first(var0, var2, var3) ? var1.crown(var3).orElse(null) : null;
   }

   private static NobilityLedger.Crown office(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3) throws IOException {
      NobilityLedger.Crown var4 = var1.office(var3).orElse(null);
      if(var4!=null && (!first(var0,var2,var4.king()) || !officeEligible(var0,var1,var2,var4.king(),var3))) {
         if(var1.appoint(var4,null)) refreshTitleViews(var0);
         return null;
      }
      return var4;
   }

   private static void clearInvalidOffices(MinecraftServer server,NobilityLedger ledger,Facts facts) throws IOException {
      Set<UUID> qualified=new HashSet<>();
      for(var crown:ledger.crowns()) if(crown.chancellor()!=null && first(server,facts,crown.king())
            && officeEligible(server,ledger,facts,crown.king(),crown.chancellor())) qualified.add(crown.chancellor());
      if(ledger.retainChancellors(qualified)) refreshTitleViews(server);
   }

   private static void refreshTitleViews(MinecraftServer server) {
      for(var player:server.getPlayerManager().getPlayerList()) StaffNetwork.refreshTitles(player);
   }

   private static boolean officeEligible(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, UUID var4) throws IOException {
      if (var4 != null && !var3.equals(var4)) {
         var live=player(var0,var4);
         if(live!=null && !live.isAlive()) return false;
         if (var2.formal.contains(var4)) {
            Employment var5 = LiveHiring.employment(var2.payroll, var4);
            if (var5.scheme() == Employment.Scheme.WAGED && var3.equals(var5.employer()) && !var2.payroll.dismissalCleanupPending(var4)) {
               return true;
            }
         }

         return var1.rank(var4) == NobilityLedger.Rank.LORD
            && first(var0, var2, var4)
            && LiveDiplomacy.foundingLiege(var0, var4).filter(var3::equals).isPresent();
      } else {
         return false;
      }
   }

   private static ServerPlayerEntity player(MinecraftServer var0, UUID var1) {
      return var1 == null ? null : var0.getPlayerManager().getPlayer(var1);
   }

   private static String name(LiveNobility.Facts var0, UUID var1) {
      return var1 == null ? "" : var0.names.getOrDefault(var1, "未知");
   }

   private static int bit(int var0) {
      return 1 << var0 - 1;
   }

   private static void notice(MinecraftServer var0, UUID var1, String var2) {
      ServerPlayerEntity var3 = player(var0, var1);
      if (LiveHiring.human(var3)) {
         var3.sendMessage(Text.literal("【爵位】" + var2), false);
         StaffNetwork.refreshTitles(var3);
      }
   }

   private static void courtResult(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, NobilityLedger.Crown var3, UUID var4, String var5) {
      if (var3 != null && var3.chancellor() != null) {
         try {
            UUID var6 = var3.chancellor();
            if (active(var0, var6) && officeEligible(var0, var1, var2, var3.king(), var6)) {
               LiveDiplomacy.deliverFoundingDigest(var0, var6, "国王 " + name(var2, var3.king()) + " 已签发给 " + name(var2, var4) + "：" + var5);
               LiveDiplomacy.deliverFoundingDigest(var0, var4, "代国王 " + name(var2, var3.king()) + " 转达：" + var5);
               ServerPlayerEntity var7 = player(var0, var4);
               if (LiveHiring.human(var7)) {
                  StaffNetwork.refreshTitles(var7);
               }

               return;
            }
         } catch (RuntimeException | IOException var8) {
         }
      }

      notice(var0, var4, var5);
   }

   static String action(ServerPlayerEntity var0, int var1, UUID var2) {
      if (LiveHiring.human(var0) && !var0.isSpectator() && var2 != null) {
         MinecraftServer var3 = var0.getServer();

         try {
            NobilityLedger var4 = book(var3);
            return apply(var3, var4, facts(var3, var4), var0.getUuid(), var0.hasPermissionLevel(2), var1, var2);
         } catch (RuntimeException | IOException var5) {
            return "爵位账本或证据不可用，未变更头衔。";
         }
      } else {
         return "无权执行爵位操作。";
      }
   }

   static String audience(ServerPlayerEntity var0, UUID var1, UUID var2, int var3) {
      if (LiveHiring.human(var0) && !var0.isSpectator() && var1 != null && var2 != null) {
         MinecraftServer var4 = var0.getServer();

         try {
            NobilityLedger var5 = book(var4);
            LiveNobility.Facts var6 = facts(var4, var5);
            long var7 = now(var4);
            ServerPlayerEntity var9 = player(var4, var1);
            ResidentAuthority.Stamp var10 = SocietyBotsMod.ordinaryStamp(var9);
            NobilityLedger.Crown var11 = crown(var4, var5, var6, var1);
            UUID var12 = var0.getUuid();
            if (var10 != null && var11 != null) {
               if (!var0.hasPermissionLevel(2) && !var12.equals(var2) && LiveDiplomacy.foundingLiege(var4, var12).filter(var1::equals).isEmpty()) {
                  return "只有当事人、直属封臣或服主可递交该提议。";
               } else {
                  String var14 = switch (var3) {
                     case 2 -> qualification(var4, var5, var6, var2, var7, false).qualifies() ? "授予领主" : "";
                     default -> "";
                     case 5 -> activeLord(var4, var5, var6, var2, var7) ? "发起双方确认的王位让渡" : "";
                     case 6 -> crown(var4, var5, var6, var2) != null && !var1.equals(var2) ? "发起双方确认的王位交换" : "";
                     case 9 -> officeEligible(var4, var5, var6, var1, var2) ? "任命首相" : "";
                     case 10 -> var2.equals(var11.chancellor()) ? "免去首相" : "";
                  };
                  if (var14.isBlank()) {
                     return "提议不满足当前权限或达标条件。";
                  } else {
                     var var15 = AUDIENCES.computeIfAbsent(var4, var0x -> new HashMap<>());
                     var15.values().removeIf(var2x -> var2x <= var7);
                     if (var15.containsKey(var1)) {
                        return "国王正在处理朝见，请稍后。";
                     } else {
                        var15.put(var1, var7 + 200L);
                        if (!SocietyBotsMod.requestDiplomaticConsent(
                           var1, "朝见提议：" + var14 + "，对象 " + name(var6, var2) + "；同意也不能越过服务端门槛或单方转移领地。", name(var6, var12), var8 -> var4.execute(() -> {
                              if (var10.equals(SocietyBotsMod.ordinaryStamp(var9)) && BOOKS.get(var4) == var5) {
                                 if (!"accept".equals(var8)) {
                                    notice(var4, var12, "国王未采纳朝见提议。");
                                 } else {
                                    try {
                                       notice(var4, var12, apply(var4, var5, facts(var4, var5), var1, false, var3, var2));
                                    } catch (RuntimeException | IOException var9x) {
                                       notice(var4, var12, "复核时依据已不可用。");
                                    }
                                 }
                              }
                           })
                        )) {
                           var15.remove(var1);
                           return "国王的模型暂不可用，未代国王决定。";
                        } else {
                           return "已转给国王独立决定，未先执行。";
                        }
                     }
                  }
               }
            } else {
               return "该对象不是在线的正式 Bot 国王。";
            }
         } catch (RuntimeException | IOException var16) {
            return "无法核实朝见权限，未受理。";
         }
      } else {
         return "朝见无权。";
      }
   }

   static UUID warSeat(MinecraftServer var0, UUID var1) throws IOException {
      NobilityLedger var2 = book(var0);
      NobilityLedger.Crown var3 = crown(var0, var2, facts(var0, var2), var1);
      return var3 == null ? null : var3.seat();
   }

   static boolean applyWarCrown(MinecraftServer var0, WarLedger.Offer var1) throws IOException {
      WarLedger.Terms var2 = var1.terms();
      if (var2.kind() == WarLedger.Term.CROWN && LiveWars.signed(var0, var1)) {
         NobilityLedger var3 = book(var0);
         LiveNobility.Facts var4 = facts(var0, var3);
         if (first(var0, var4, var2.from()) && first(var0, var4, var2.to())) {
            NobilityLedger.Crown var5 = var3.crown(var2.to()).orElse(null);
            if (var5 != null && var5.seat().equals(var2.seat())) {
               return true;
            } else {
               return !activeLord(var0, var3, var4, var2.to(), now(var0)) ? false : var3.transferSignedSeat(var2.seat(), var2.from(), var2.to());
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static String apply(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, boolean var4, int var5, UUID var6) throws IOException {
      long var7 = now(var0);
      NobilityLedger.Crown var9 = crown(var0, var1, var2, var3);
      NobilityLedger.Crown var10 = office(var0, var1, var2, var3);
      if (!first(var0, var2, var3) && var10 == null) {
         return "仅第一层主体或现任首相可处理相应事项。";
      } else {
         switch (var5) {
            case 1:
               if (var1.rank(var3) != NobilityLedger.Rank.FREE) {
                  return "你已有头衔。";
               } else {
                  LiveNobility.Qualification var11 = qualification(var0, var1, var2, var3, var7, true);
                  if (!var11.qualifies()) {
                     return var11.summary();
                  } else {
                     NobilityLedger.Crown var12 = crown(var0, var1, var2, var6);
                     NobilityLedger.Crown var13 = office(var0, var1, var2, var6);
                     if (var12 != null || var13 != null || !hasKings(var0, var1, var2) && var3.equals(var6)) {
                        UUID var14 = var12 != null ? var12.king() : (var13 != null ? var13.king() : null);
                        if (!var1.open(NobilityLedger.Kind.LORD, var3, var14, var13 == null ? null : var6, null, null, var7)) {
                           return "已有授爵申请或申请队列已满。";
                        } else {
                           notice(var0, var13 == null ? var14 : var6, name(var2, var3) + "递交了授爵申请。");
                           return "已递交授爵申请。";
                        }
                     } else {
                        return "请选择国王或在任首相递交。";
                     }
                  }
               }
            case 2:
               if (var9 != null || var4 && !hasKings(var0, var1, var2)) {
                  LiveNobility.Qualification var15 = qualification(var0, var1, var2, var6, var7, true);
                  if (!var15.qualifies()) {
                     return "不可授爵：" + var15.summary();
                  }

                  if (!var1.grant(var6)) {
                     return "该对象已有爵位或无法登记。";
                  }

                  courtResult(var0, var1, var2, var9, var6, "已获封领主。");
                  return "已授予领主爵位。";
               }

               return "只允许国王或无王开局的服务器授爵。";
            case 3:
               if (var3.equals(var6)
                  && var1.rank(var3) == NobilityLedger.Rank.LORD
                  && qualification(var0, var1, var2, var3, var7, true).qualifies()
                  && !LiveDiplomacy.foundingLiege(var0, var3).isPresent()) {
                  int var16 = lords(var0, var1, var2, var3, var7);
                  if (var16 < settings.vassals) {
                     return "有效直属领主 " + var16 + "/" + settings.vassals + "，尚不可称王。";
                  }

                  return var1.open(NobilityLedger.Kind.KING, var3, null, null, null, null, var7) ? "已提交称王申请，等待服务器审批。" : "已有称王申请或队列已满。";
               }

               return "独立且达标的领主才可申请称王。";
            case 4:
               if (!var4) {
                  return "仅服务器审批称王。";
               } else {
                  NobilityLedger.Offer var17 = var1.offer(var6, var7).filter(var0x -> var0x.kind() == NobilityLedger.Kind.KING).orElse(null);
                  if (var17 != null
                     && !LiveDiplomacy.foundingLiege(var0, var17.from()).isPresent()
                     && qualification(var0, var1, var2, var17.from(), var7, true).qualifies()
                     && lords(var0, var1, var2, var17.from(), var7) >= settings.vassals) {
                     if (!var1.coronate(var17)) {
                        return "审批未生效。";
                     }

                     notice(var0, var17.from(), "服务器已批准称王。");
                     return "已加冕。";
                  }

                  return "申请失效或当前称王条件未达标。";
               }
            case 5:
            case 6:
            case 12:
               return propose(var0, var1, var2, var3, var6, var9, var5, var7);
            case 7:
            case 8:
            case 11:
               NobilityLedger.Offer var18 = var1.offer(var6, var7).orElse(null);
               if (var18 == null) {
                  return var5 == 11 ? forwardDiplomacy(var0, var2, var10, var6, var7) : "申请已过期或不存在。";
               } else if (var5 == 11) {
                  if (var10 != null && var18.kind() == NobilityLedger.Kind.LORD && var3.equals(var18.via()) && var10.king().equals(var18.to())) {
                     String var21 = qualification(var0, var1, var2, var18.from(), var7, false).summary();
                     if (!var1.forward(var18)) {
                        return "未转呈。";
                     }

                     notice(var0, var18.to(), "首相转呈 " + name(var2, var18.from()) + " 的授爵申请。" + var21);
                     return "已预审并转呈：" + var21;
                  }

                  return "不属于你的代收事项。";
               } else if (var18.kind() == NobilityLedger.Kind.KING) {
                  if (var4 && var5 == 8) {
                     return var1.remove(var18) ? "已拒绝称王。" : "没有变更。";
                  }

                  return "只能由服务器审批称王。";
               } else {
                  boolean var19 = var18.kind() == NobilityLedger.Kind.LORD && var18.to() == null && var4 && !hasKings(var0, var1, var2);
                  if (var19 || var3.equals(var18.to()) && var18.via() == null) {
                     if (var5 == 8) {
                        if (!var1.remove(var18)) {
                           return "没有变更。";
                        }

                        courtResult(var0, var1, var2, var9, var18.from(), "申请被拒绝。");
                        return "已拒绝。";
                     }

                     if (var18.kind() == NobilityLedger.Kind.LORD) {
                        if (!var19 && var9 == null) {
                           return "收件人不再是在位国王。";
                        }

                        LiveNobility.Qualification var20 = qualification(var0, var1, var2, var18.from(), var7, true);
                        if (!var20.qualifies()) {
                           return "不可授爵：" + var20.summary();
                        }

                        if (!var1.grant(var18.from())) {
                           return "对象已获爵或无法登记。";
                        }

                        courtResult(var0, var1, var2, var9, var18.from(), "已获封领主。");
                        return "已授爵。";
                     }

                     if (!validTransfer(var0, var1, var2, var18, var7)) {
                        return "授权、资格或战争／停战凭据已变化。";
                     }

                     if (!var1.transfer(var18, var7)) {
                        return "王位没有变更。";
                     }

                     notice(var0, var18.from(), "王位流转条款已获双方确认。");
                     return "王位已流转，未变更任何领地所有权。";
                  }

                  return "只有获授权的直接收件人能决定。";
               }
            case 9:
               if (var9 != null && active(var0, var6) && officeEligible(var0, var1, var2, var3, var6)) {
                  if (!var1.appoint(var9, var6)) {
                     return "候选人已经任职，或当前任命无变化。";
                  }

                  notice(var0, var6, "已受任首相：可预审和转呈，但不能替国王决定。");
                  return "已任命首相。";
               }

               return "仅国王可任命在任直属受雇人员或效忠领主。";
            case 10:
               return var9 != null && (var3.equals(var6) || var6.equals(var9.chancellor())) && var1.appoint(var9, null) ? "已免去首相。" : "无可免职的首相。";
            default:
               return "未知爵位操作。";
         }
      }
   }

   private static String propose(
      MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, UUID var3, UUID var4, NobilityLedger.Crown var5, int var6, long var7
   ) throws IOException {
      if (!var3.equals(var4) && first(var0, var2, var4)) {
         NobilityLedger.Kind var9 = var6 == 5 ? NobilityLedger.Kind.TRANSFER : (var6 == 6 ? NobilityLedger.Kind.SWAP : NobilityLedger.Kind.WAR);
         NobilityLedger.Crown var10 = crown(var0, var1, var2, var4);
         UUID var11 = var9 == NobilityLedger.Kind.WAR ? (var10 == null ? null : var10.seat()) : (var5 == null ? null : var5.seat());
         UUID var12 = var9 == NobilityLedger.Kind.SWAP && var10 != null ? var10.seat() : null;
         if (var11 == null) {
            return "需要现任王位。";
         } else {
            NobilityLedger.Offer var13 = new NobilityLedger.Offer(UUID.randomUUID(), var9, var3, var4, null, var11, var12, var7 + 24000L);
            if (!validTransfer(var0, var1, var2, var13, var7)) {
               return "领主资格、有效王位或战后停战条件不足。";
            } else if (!var1.open(var9, var3, var4, null, var11, var12, var7)) {
               return "已有相同提案或队列已满。";
            } else {
               courtResult(var0, var1, var2, var5, var4, name(var2, var3) + "递交王位流转提案，未确认前不生效。");
               return "已提交王位提案，等待对方确认。";
            }
         }
      } else {
         return "对方不是可用的第一层主体。";
      }
   }

   private static boolean validTransfer(MinecraftServer var0, NobilityLedger var1, LiveNobility.Facts var2, NobilityLedger.Offer var3, long var4) throws IOException {
      if (first(var0, var2, var3.from()) && first(var0, var2, var3.to()) && !LiveDiplomacy.foundingHostile(var0, var3.from(), var3.to())) {
         NobilityLedger.Crown var6 = crown(var0, var1, var2, var3.from());
         NobilityLedger.Crown var7 = crown(var0, var1, var2, var3.to());

         return switch (var3.kind()) {
            case TRANSFER -> var6 != null && var3.seat().equals(var6.seat()) && activeLord(var0, var1, var2, var3.to(), var4);
            case SWAP -> var6 != null && var7 != null && var3.other() != null && var3.seat().equals(var6.seat()) && var3.other().equals(var7.seat());
            case WAR -> var7 != null
               && var3.seat().equals(var7.seat())
               && activeLord(var0, var1, var2, var3.from(), var4)
               && var1.victory(var7.seat(), var4)
                  .filter(var1x -> var3.from().equals(var1x.victor()) && var3.to().equals(var1x.defeated()) && var1x.peace() >= var1x.won())
                  .isPresent();
            default -> false;
         };
      } else {
         return false;
      }
   }

   static void confirmWarPeace(MinecraftServer var0, UUID var1, UUID var2) {
      try {
         book(var0).peace(var1, var2, now(var0));
      } catch (RuntimeException | IOException var3) {
      }
   }

   private static boolean routed(MinecraftServer var0, UUID var1, long var2) {
      var var4 = ROUTED.get(var0);
      return var4 != null && var4.getOrDefault(var1, 0L) > var2;
   }

   private static String forwardDiplomacy(MinecraftServer var0, LiveNobility.Facts var1, NobilityLedger.Crown var2, UUID var3, long var4) throws IOException {
      if (var2 != null && active(var0, var2.king())) {
         DiplomacyLedger.Proposal var6 = LiveDiplomacy.foundingInbox(var0, var2.king())
            .stream()
            .filter(var1x -> var1x.id().equals(var3))
            .findFirst()
            .orElse(null);
         if (var6 != null && !routed(var0, var3, var4)) {
            var var7 = ROUTED.computeIfAbsent(var0, var0x -> new LinkedHashMap<>());
            var7.values().removeIf(var2x -> var2x <= var4);
            if (var7.getOrDefault(var2.king(), 0L) <= var4 && var7.size() < 4096) {
               var7.put(var3, var6.until());
               var7.put(var2.king(), var4 + 200L);
               LiveDiplomacy.deliverFoundingDigest(var0, var2.king(), name(var1, var6.from()) + " 的" + diplomaticKind(var6) + "已转呈；须由国王本人打开外交面板处理。");
               return "已转呈；首相未代为决定。";
            } else {
               return "请等外交转呈冷却结束。";
            }
         } else {
            return "外交提案已经转呈、失效或不属于你的国王。";
         }
      } else {
         return "只有在任首相能转呈给在线国王。";
      }
   }

   private static String diplomaticKind(DiplomacyLedger.Proposal var0) {
      return var0.action() == DiplomacyLedger.Action.TRUCE ? "停战申请" : "外交提案";
   }

   /** Submit through the existing qualification/consent path; never grant a title directly. */
   static boolean advanceCareer(ServerPlayerEntity bot) {
      if (!LightBuyerAccess.liveIndependent(bot) || !AdvancedPriorities.autonomous(bot)) return false;
      try {
         var server=bot.getServer(); var ledger=book(server); var facts=facts(server,ledger); var id=bot.getUuid(); var time=now(server);
         var rank=ledger.rank(id);
         if (rank==NobilityLedger.Rank.KING || !qualification(server,ledger,facts,id,time,false).qualifies()
               || ledger.pending(time).stream().anyMatch(offer -> offer.from().equals(id))) return false;
         int action=rank==NobilityLedger.Rank.FREE ? REQUEST_LORD : REQUEST_KING;
         if (action==REQUEST_KING && lords(server,ledger,facts,id,time)<settings.vassals) return false;
         UUID target=action==REQUEST_LORD ? ledger.crowns().stream().map(NobilityLedger.Crown::king)
            .filter(king -> first(server,facts,king)).findFirst().orElse(id) : id;
         apply(server,ledger,facts,id,false,action,target);
         return ledger.rank(id)!=rank || ledger.pending(time).stream().anyMatch(offer -> offer.from().equals(id));
      } catch (RuntimeException | IOException unavailable) { return false; }
   }

   private static void tick(MinecraftServer var0) {
      try {
         if (!ready(var0)) {
            return;
         }

         NobilityLedger var1 = book(var0);
         LiveNobility.Facts var2 = facts(var0, var1);
         clearInvalidOffices(var0,var1,var2);
         long var3 = now(var0);
         LinkedHashMap var5 = new LinkedHashMap();

         for (UUID var6 : var2.names.keySet()) {
            if (first(var0, var2, var6)) {
               LiveNobility.Census var8 = census(var0, var2, var6, var3);
               boolean var9 = active(var0, var6);
               var5.put(var6, new NobilityLedger.Observation(VillageSettlements.lordResidence(var0, var6), var8.arrears, var9));
            }
         }

         var1.observeBatch(var5, var3);

         for (NobilityLedger.Offer var12 : var1.pending(var3)) {
            if (var12.kind() == NobilityLedger.Kind.LORD && var12.via() != null && var2.formal.contains(var12.via()) && active(var0, var12.via())) {
               apply(var0, var1, var2, var12.via(), false, 11, var12.id());
               break;
            }
         }

         for (NobilityLedger.Offer var13 : var1.pending(var3)) {
            if (var13.kind() != NobilityLedger.Kind.KING && var13.via() == null && var13.to() != null && var2.formal.contains(var13.to())) {
               ServerPlayerEntity var20 = player(var0, var13.to());
               ResidentAuthority.Stamp var23 = SocietyBotsMod.ordinaryStamp(var20);
               Set var10 = DECIDING.computeIfAbsent(var0, var0x -> new HashSet<>());
               if (var23 != null && var10.add(var13.id())) {
                  if (!SocietyBotsMod.requestDiplomaticConsent(var13.to(), description(var13), name(var2, var13.from()), var6x -> var0.execute(() -> {
                     var10.remove(var13.id());
                     if (BOOKS.get(var0) == var1 && var23.equals(SocietyBotsMod.ordinaryStamp(var20))) {
                        try {
                           apply(var0, var1, facts(var0, var1), var13.to(), false, "accept".equals(var6x) ? 7 : 8, var13.id());
                        } catch (RuntimeException | IOException var7) {
                        }
                     }
                  }))) {
                     var10.remove(var13.id());
                  }
                  break;
               }
            }
         }

         for (NobilityLedger.Crown var14 : var1.crowns()) {
            UUID var21 = var14.chancellor();
            if (var21 != null && var2.formal.contains(var21) && active(var0, var21) && office(var0, var1, var2, var21) != null) {
               DiplomacyLedger.Proposal var24 = LiveDiplomacy.foundingInbox(var0, var14.king())
                  .stream()
                  .filter(var3x -> !routed(var0, var3x.id(), var3))
                  .findFirst()
                  .orElse(null);
               if (var24 != null) {
                  forwardDiplomacy(var0, var2, var14, var24.id(), var3);
               }
            }
         }

         for (UUID var15 : var2.formal) {
            if (active(var0, var15) && first(var0, var2, var15) && var1.rank(var15) != NobilityLedger.Rank.KING) {
               NobilityLedger.Rank var22 = var1.rank(var15);
               if (!var1.pending(var3)
                     .stream()
                     .anyMatch(
                        var2x -> var2x.from().equals(var15)
                           && var2x.kind() == (var22 == NobilityLedger.Rank.FREE ? NobilityLedger.Kind.LORD : NobilityLedger.Kind.KING)
                     )
                  && qualification(var0, var1, var2, var15, var3, false).qualifies()) {
                  if (var22 == NobilityLedger.Rank.FREE) {
                     UUID var25 = var1.crowns().stream().map(NobilityLedger.Crown::king).filter(var2x -> first(var0, var2, var2x)).findFirst().orElse(var15);
                     apply(var0, var1, var2, var15, false, 1, var25);
                  } else if (lords(var0, var1, var2, var15, var3) >= settings.vassals) {
                     apply(var0, var1, var2, var15, false, 3, var15);
                  }
                  break;
               }
            }
         }
      } catch (RuntimeException | IOException var11) {
      }
   }

   private static String description(NobilityLedger.Offer var0) {
      return switch (var0.kind()) {
         case LORD -> "授爵申请";
         case KING -> "称王审批";
         case TRANSFER -> "和平让渡王位";
         case SWAP -> "交换王位";
         case WAR -> "战后议定转移王位";
      };
   }

   static LiveNobility.View view(ServerPlayerEntity var0) {
      if (!LiveHiring.human(var0)) {
         return new LiveNobility.View("不可用", "", "无爵位查看权限。", 0, List.of(), List.of());
      } else {
         MinecraftServer var1 = var0.getServer();
         UUID var2 = var0.getUuid();

         try {
            NobilityLedger var3 = book(var1);
            LiveNobility.Facts var4 = facts(var1, var3);
            clearInvalidOffices(var1,var3,var4);
            long var5 = now(var1);
            boolean var7 = var0.hasPermissionLevel(2);
            NobilityLedger.Crown var8 = crown(var1, var3, var4, var2);
            NobilityLedger.Crown var9 = office(var1, var3, var4, var2);
            LiveNobility.Qualification var10 = qualification(var1, var3, var4, var2, var5, true);
            NobilityLedger.Rank var11 = first(var1, var4, var2) ? var3.rank(var2) : NobilityLedger.Rank.FREE;
            int var12 = 0;
            if (var10.qualifies()
               && var11 == NobilityLedger.Rank.LORD
               && LiveDiplomacy.foundingLiege(var1, var2).isEmpty()
               && lords(var1, var3, var4, var2, var5) >= settings.vassals) {
               var12 |= bit(3);
            }

            if (var10.qualifies() && var11 == NobilityLedger.Rank.FREE && !hasKings(var1, var3, var4)) {
               var12 |= bit(1);
            }

            if (var8 != null && var8.chancellor() != null) {
               var12 |= bit(10);
            }

            ArrayList var13 = new ArrayList();

            for (UUID var14 : var4.names.keySet().stream().sorted(Comparator.comparing(var1x -> name(var4, var1x))).limit(256L).toList()) {
               if (!var14.equals(var2)) {
                  boolean var16 = first(var1, var4, var14);
                  NobilityLedger.Crown var17 = crown(var1, var3, var4, var14);
                  NobilityLedger.Crown var18 = office(var1, var3, var4, var14);
                  boolean var19 = var8 != null && officeEligible(var1, var3, var4, var2, var14);
                  if (var16 || var19 || var18 != null || var8 != null && var14.equals(var8.chancellor())) {
                     int var20 = 0;
                     if (var11 == NobilityLedger.Rank.FREE && var10.free() && (var17 != null || var18 != null)) {
                        var20 |= bit(1);
                     }

                     if (var16 && var3.rank(var14) == NobilityLedger.Rank.FREE && (var8 != null || var7 && !hasKings(var1, var3, var4))) {
                        var20 |= bit(2);
                     }

                     if (var8 != null && var16 && var3.rank(var14) == NobilityLedger.Rank.LORD) {
                        var20 |= bit(5);
                     }

                     if (var8 != null && var17 != null) {
                        var20 |= bit(6);
                     }

                     if (var19) {
                        var20 |= bit(9);
                     }

                     if (var8 != null && var14.equals(var8.chancellor())) {
                        var20 |= bit(10);
                     }

                     if (var17 != null
                        && var3.victory(var17.seat(), var5).filter(var1x -> var1x.victor().equals(var2) && var1x.peace() >= var1x.won()).isPresent()) {
                        var20 |= bit(12);
                     }

                     String var21 = var16 ? var3.rank(var14).label() : "受雇";
                     String var22 = var18 != null ? "首相 · " + name(var4, var18.king()) : (var17 == null ? "" : name(var4, var17.chancellor()));
                     var13.add(new LiveNobility.Subject(var14, name(var4, var14), var21, var22, var20));
                  }
               }
            }

            ArrayList var24 = new ArrayList();

            for (NobilityLedger.Offer var25 : var3.pending(var5)) {
               if (var24.size() >= 64) {
                  break;
               }

               int var30 = 0;
               if (var25.kind() == NobilityLedger.Kind.KING && var7) {
                  var30 = bit(4) | bit(8);
               } else if (var25.kind() == NobilityLedger.Kind.LORD && var25.to() == null && var7 && !hasKings(var1, var3, var4)) {
                  var30 = bit(7) | bit(8);
               } else if (var2.equals(var25.to()) && var25.via() == null) {
                  var30 = bit(7) | bit(8);
               } else if (var9 != null && var2.equals(var25.via()) && var9.king().equals(var25.to())) {
                  var30 = bit(11);
               }

               if (var30 != 0) {
                  String var31 = description(var25);
                  if (var25.kind() == NobilityLedger.Kind.LORD) {
                     var31 = var31 + "：" + qualification(var1, var3, var4, var25.from(), var5, false).summary();
                  }

                  if (var25.kind() == NobilityLedger.Kind.KING) {
                     var31 = var31 + "：有效直属领主 " + lords(var1, var3, var4, var25.from(), var5) + "/" + settings.vassals;
                  }

                  var24.add(new LiveNobility.Application(var25.id(), name(var4, var25.from()), var31, var30));
               }
            }

            if (var9 != null) {
               for (DiplomacyLedger.Proposal var26 : LiveDiplomacy.foundingInbox(var1, var9.king())) {
                  if (var24.size() >= 64) {
                     break;
                  }

                  if (!routed(var1, var26.id(), var5)) {
                     var24.add(new LiveNobility.Application(var26.id(), name(var4, var26.from()), diplomaticKind(var26) + "（可代为转呈）", bit(11)));
                  }
               }
            }

            String var27 = var9 != null ? var11.label() + " · 首相" : var11.label();
            return new LiveNobility.View(
               var27,
               var8 == null ? (var9 == null ? "" : name(var4, var9.king())) : name(var4, var8.chancellor()),
               var10.summary(),
               var12,
               List.copyOf(var13),
               List.copyOf(var24)
            );
         } catch (RuntimeException | IOException var23) {
            return new LiveNobility.View("不可用", "", "爵位账本或资格证据不可用。", 0, List.of(), List.of());
         }
      }
   }

   record Application(UUID id, String from, String description, int actions) {
   }

   private record Census(int dependents, boolean arrears) {
   }

   private record Facts(PayrollJournal payroll, Map<UUID, String> names, Set<UUID> formal) {
   }

   public record Qualification(boolean free, boolean money, int dependents, boolean residence, boolean noRecentArrears) {
      public boolean qualifies() {
         return this.free && this.money && this.dependents >= 3 && this.residence && this.noRecentArrears;
      }

      public String summary() {
         return "自由身："
            + flag(this.free)
            + "；储蓄与工资留底："
            + flag(this.money)
            + "；存活下属："
            + this.dependents
            + "/3；合法稳定 T1/T2 居所："
            + flag(this.residence)
            + "；近期无欠薪："
            + flag(this.noRecentArrears)
            + "。";
      }

      private static String flag(boolean var0) {
         return var0 ? "达标" : "未证实";
      }
   }

   private record Settings(long minimum, int stable, int arrears, int vassals) {
      private static final LiveNobility.Settings DEFAULT = new LiveNobility.Settings(500L, 1200, 24000, 3);
   }

   record Subject(UUID id, String name, String title, String primeMinister, int actions) {
   }

   record View(
      String selfTitle,
      String primeMinisterName,
      String criteriaHint,
      int selfActions,
      List<LiveNobility.Subject> subjects,
      List<LiveNobility.Application> applications
   ) {
   }
}
