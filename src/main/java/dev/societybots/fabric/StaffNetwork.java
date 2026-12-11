package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.LeadershipJournal;
import dev.societybots.core.LeadershipTraining;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollWindow;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.Roster;
import dev.societybots.core.SpawnPreset;
import dev.societybots.core.StaffCurrencies;
import dev.societybots.core.StaffTables;
import dev.societybots.core.WagePricing;
import dev.societybots.militia.LightAdminSpawn;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class StaffNetwork {
   static final Identifier VIEW = new Identifier("societybots", "staff_view_v6");
   static final Identifier CATALOG_VIEW = new Identifier("societybots", "staff_view_v7");
   static final Identifier FEE_VIEW = new Identifier("societybots", "staff_view_v9");
   static final Identifier QUOTED_FEE_VIEW = new Identifier("societybots", "staff_view_v10");
   static final Identifier FEE_DRAFT = new Identifier("societybots", "staff_fee_draft_v1");
   static final Identifier EXPANDED_VIEW = new Identifier("societybots", "staff_view_v8");
   static final Identifier STAFF_OPEN = new Identifier("societybots", "staff_request_v1");
   static final Identifier JOB_VIEW = new Identifier("societybots", "profession_view_v1");
   static final Identifier JOB_ACTION = new Identifier("societybots", "profession_action_v1");
   static final Identifier MANAGE = new Identifier("societybots", "staff_manage_v1");
   static final Identifier MANAGE_SPAWN_LIGHT = new Identifier("societybots", "staff_manage_spawn_light_v1");
   static final Identifier OPEN_ACCOUNT = new Identifier("societybots", "staff_open_family");
   static final Identifier FUND_ACCOUNT = new Identifier("societybots", "staff_fund_family");
   static final Identifier APPOINT = new Identifier("societybots", "staff_appoint_v3");
   static final Identifier FUND_CASH = new Identifier("societybots", "staff_fund_cash");
   static final Identifier PAY_DUE = new Identifier("societybots", "staff_pay_due");
   static final Identifier PAY_SCHEDULE = new Identifier("societybots", "staff_pay_schedule");
   static final Identifier TERMS = new Identifier("societybots", "staff_terms_v3");
   private static final Map<ServerPlayerEntity, StaffNetwork.Session> SESSIONS = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, StaffEconomy.Nomination> NOMINATIONS = new WeakHashMap<>();
   private static final int JOB_MAX = 128;
   private static final int JOB_LOG_MAX = 64;
   private static final int JOB_FIELD_MAX = 64;
   private static final Map<ServerPlayerEntity, StaffNetwork.JobSession> JOB_SESSIONS = new WeakHashMap<>();
   static final Identifier DIPLOMACY_VIEW = new Identifier("societybots", "diplomacy_view_v1");
   static final Identifier DIPLOMACY_ACTION = new Identifier("societybots", "diplomacy_action_v1");
   private static final Map<ServerPlayerEntity, StaffNetwork.JobSession> DIPLOMACY_SESSIONS = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, Long> DIPLOMACY_REQUESTS = new WeakHashMap<>();
   private static final UUID NO_TARGET = new UUID(0L, 0L);
   static final Identifier TITLE_VIEW = new Identifier("societybots", "title_view_v1");
   static final Identifier TITLE_ACTION = new Identifier("societybots", "title_action_v1");
   private static final Map<ServerPlayerEntity, StaffNetwork.JobSession> TITLE_SESSIONS = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, Long> TITLE_REQUESTS = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, Long> STAFF_REQUESTS = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, Long> JOB_REQUESTS = new WeakHashMap<>();

   private StaffNetwork() {
   }

   private static void installDiplomacy() {
      ServerPlayNetworking.registerGlobalReceiver(DIPLOMACY_ACTION, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 33) {
            UUID var5 = var3.readUuid();
            short var6 = var3.readUnsignedByte();
            UUID var7 = var3.readUuid();
            if (var6 <= DiplomacyLedger.Action.values().length && (var6 != 0 || NO_TARGET.equals(var7))) {
               var0.execute(() -> {
                  if (human(var1) && ServerPlayNetworking.canSend(var1, DIPLOMACY_VIEW)) {
                     if (var6 == 0) {
                        if (throttleRequest(DIPLOMACY_REQUESTS, var1)) {
                           sendDiplomacy(var1, "");
                        }
                     } else {
                        StaffNetwork.JobSession var4x = DIPLOMACY_SESSIONS.get(var1);
                        if (var4x != null && var4x.token().equals(var5)) {
                           DIPLOMACY_SESSIONS.remove(var1);
                           if (System.nanoTime() - var4x.expires() >= 0L) {
                              sendDiplomacy(var1, "操作已过期，请重试。");
                           } else {
                              sendDiplomacy(var1, LiveDiplomacy.action(var1, var6, var7));
                           }
                        }
                     }
                  }
               });
            }
         }
      });
   }

   static void refreshDiplomacy(ServerPlayerEntity var0) {
      StaffNetwork.JobSession var1 = DIPLOMACY_SESSIONS.get(var0);
      if (var1 != null && System.nanoTime() - var1.expires() < 0L && human(var0) && ServerPlayNetworking.canSend(var0, DIPLOMACY_VIEW)) {
         sendDiplomacy(var0, "外交状态有更新。");
      }
   }

   private static void sendDiplomacy(ServerPlayerEntity var0, String var1) {
      LiveDiplomacy.View var2 = LiveDiplomacy.view(var0, var1);
      UUID var3 = UUID.randomUUID();
      DIPLOMACY_SESSIONS.put(var0, new StaffNetwork.JobSession(var3, System.nanoTime() + TimeUnit.SECONDS.toNanos(120L)));
      PacketByteBuf var4 = PacketByteBufs.create();
      var4.writeUuid(var3);
      var4.writeString(limitDiplomacy(var2.home(), 384), 384);
      var4.writeString(limitDiplomacy(var2.notice(), 192), 192);
      var4.writeVarInt(var2.targets().size());

      for (LiveDiplomacy.Target var5 : var2.targets()) {
         var4.writeUuid(var5.id());
         var4.writeString(var5.name(), 32);
         var4.writeString(var5.relation(), 24);
         var4.writeByte(var5.actions());
      }

      var4.writeVarInt(var2.inbox().size());

      for (LiveDiplomacy.Inbox var7 : var2.inbox()) {
         var4.writeUuid(var7.id());
         var4.writeString(var7.name(), 32);
         var4.writeString(var7.description(), 24);
      }

      ServerPlayNetworking.send(var0, DIPLOMACY_VIEW, var4);
   }

   private static String limitDiplomacy(String var0, int var1) {
      return var0.length() <= var1 ? var0 : var0.substring(0, var1);
   }

   private static void installTitles() {
      ServerPlayNetworking.registerGlobalReceiver(TITLE_ACTION, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 33) {
            UUID var5 = var3.readUuid();
            short var6 = var3.readUnsignedByte();
            UUID var7 = var3.readUuid();
            if (var6 <= 12 && (var6 == 0 ? NO_TARGET.equals(var5) && NO_TARGET.equals(var7) : !NO_TARGET.equals(var7))) {
               var0.execute(() -> {
                  if (human(var1) && var0.getPlayerManager().getPlayer(var1.getUuid()) == var1 && ServerPlayNetworking.canSend(var1, TITLE_VIEW)) {
                     if (var6 == 0) {
                        if (throttleRequest(TITLE_REQUESTS, var1)) {
                           sendTitles(var1, "");
                        }
                     } else {
                        StaffNetwork.JobSession var5x = TITLE_SESSIONS.get(var1);
                        if (var5x != null && var5x.token().equals(var5)) {
                           TITLE_SESSIONS.remove(var1);
                           if (System.nanoTime() - var5x.expires() >= 0L) {
                              sendTitles(var1, "请求已过期，请重试。");
                           } else {
                              sendTitles(var1, LiveNobility.action(var1, var6, var7));
                           }
                        }
                     }
                  }
               });
            }
         }
      });
   }

   static void refreshTitles(ServerPlayerEntity var0) {
      if (var0 != null) {
         StaffNetwork.JobSession var1 = TITLE_SESSIONS.get(var0);
         if (var1 != null && System.nanoTime() - var1.expires() < 0L && human(var0) && ServerPlayNetworking.canSend(var0, TITLE_VIEW)) {
            sendTitles(var0, "爵位状态有更新。", var1);
         }
      }
   }

   private static void sendTitles(ServerPlayerEntity var0, String var1) {
      StaffNetwork.JobSession var2 = new StaffNetwork.JobSession(UUID.randomUUID(), System.nanoTime() + TimeUnit.SECONDS.toNanos(120L));
      TITLE_SESSIONS.put(var0, var2);
      sendTitles(var0, var1, var2);
   }

   private static void sendTitles(ServerPlayerEntity var0, String var1, StaffNetwork.JobSession var2) {
      LiveNobility.View var3 = LiveNobility.view(var0);
      UUID var4 = var2.token();
      PacketByteBuf var5 = PacketByteBufs.create();
      var5.writeUuid(var4);
      var5.writeString(limitDiplomacy(var3.selfTitle(), 16), 16);
      var5.writeString(limitDiplomacy(var3.primeMinisterName(), 32), 32);
      var5.writeString(limitDiplomacy(var3.criteriaHint(), 512), 512);
      var5.writeString(limitDiplomacy(var1, 192), 192);
      var5.writeShort(var3.selfActions() & 4095);
      List<LiveNobility.Subject> var6 = var3.subjects().stream().limit(256L).toList();
      var5.writeVarInt(var6.size());

      for (LiveNobility.Subject var7 : var6) {
         var5.writeUuid(var7.id());
         var5.writeString(limitDiplomacy(var7.name(), 32), 32);
         var5.writeString(limitDiplomacy(var7.title(), 16), 16);
         var5.writeString(limitDiplomacy(var7.primeMinister(), 32), 32);
         var5.writeShort(var7.actions() & 4095);
      }

      List<LiveNobility.Application> var10 = var3.applications().stream().limit(64L).toList();
      var5.writeVarInt(var10.size());

      for (LiveNobility.Application var11 : var10) {
         var5.writeUuid(var11.id());
         var5.writeString(limitDiplomacy(var11.from(), 32), 32);
         var5.writeString(limitDiplomacy(var11.description(), 160), 160);
         var5.writeShort(var11.actions() & 4095);
      }

      ServerPlayNetworking.send(var0, TITLE_VIEW, var5);
   }

   static void install() {
      installJobs();
      EmployeeNetwork.install();
      StaffDetailsNetwork.install();
      installDiplomacy();
      installTitles();
      ServerPlayNetworking.registerGlobalReceiver(MANAGE_SPAWN_LIGHT, (server, player, handler, packet, responder) -> {
         try {
            if (packet.readableBytes() < 19 || packet.readableBytes() > 67) return;
            UUID token = packet.readUuid();
            int kind = packet.readUnsignedByte(), count = packet.readUnsignedByte();
            String owner = packet.readString(16);
            if (packet.isReadable() || kind != 0 || count < 1 || count > LightAdminSpawn.MAX_BATCH
                || !owner.isEmpty()) return;
            server.execute(() -> {
               if (!human(player) || !ResidentActors.canConfigure(player.getCommandSource())) return;
               if (!consume(player, token)) {
                  player.sendMessage(Text.literal("管理操作已失效，请重新打开界面。"), false);
                  send(player);
                  return;
               }
               LightAdminSpawn.request(player.getCommandSource(), kind, count, owner, null);
               send(player);
            });
         } catch (RuntimeException malformed) {
            // Malformed packets do not mutate world state.
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(MANAGE, (var0, var1, var2, var3, var4) -> {
         try {
            if (var3.readableBytes() < 18 || var3.readableBytes() > 36) {
               return;
            }

            UUID var5 = var3.readUuid();
            short var6 = var3.readUnsignedByte();
            SpawnPreset var7 = var6 == 0 ? SpawnPreset.checked(var3.readUnsignedByte()) : null;
            String var8 = var6 == 1 ? var3.readString(16) : null;
            if (var6 > 1 || var3.isReadable() || var6 == 1 && !Roster.validName(var8)) {
               return;
            }

            var0.execute(() -> {
               if (human(var1) && ResidentActors.canConfigure(var1.getCommandSource()) && consume(var1, var5)) {
                  boolean[] var6x = new boolean[1];
                  Runnable var7x = () -> {
                     if (!var6x[0]) {
                        var6x[0] = true;
                        if (human(var1) && ResidentActors.canConfigure(var1.getCommandSource())) {
                           send(var1);
                        }
                     }
                  };
                  ServerCommandSource var8x = var1.getCommandSource();
                  int var9x = var6 == 0 ? BotLifecycle.create(var8x, null, var7, var7x) : BotLifecycle.load(var8x, var8, var7x);
                  if (var9x == 0 || var6 == 1 && var0.getPlayerManager().getPlayer(var8) != null) {
                     var7x.run();
                  }
               }
            });
         } catch (RuntimeException var9) {
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(PAY_SCHEDULE, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 17) {
            UUID var5 = var3.readUuid();
            byte var6 = var3.readByte();
            if (PayrollWindow.valid(var6)) {
               var0.execute(() -> {
                  if (consume(var1, var5)) {
                     var1.sendMessage(Text.literal(StaffEconomy.paySchedule(var1, var6) ? "自动发薪设置已保存。" : "设置未保存，未发起扣款。"), false);
                     send(var1);
                  }
               });
            }
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(FUND_CASH, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 16) {
            UUID var5 = var3.readUuid();
            var0.execute(() -> {
               if (consume(var1, var5)) {
                  var1.sendMessage(Text.literal(HouseholdCash.deposit(var1) ? "一张央行券已入家庭现金库。" : "未确认本次入库。请手持标准面额的央行券，并检查家庭账户。"), false);
                  send(var1);
               }
            });
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(PAY_DUE, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 16) {
            UUID var5 = var3.readUuid();
            var0.execute(() -> {
               StaffNetwork.Session var2x = SESSIONS.get(var1);
               if (consume(var1, var5)) {
                  var1.sendMessage(Text.literal(BankPayroll.manual(var1, var2x.dueWages())), false);
                  send(var1);
               }
            });
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(
         APPOINT,
         (var0, var1, var2, var3, var4) -> {
            if (var3.readableBytes() == 34) {
               UUID var5 = var3.readUuid();
               UUID var6 = var3.readUuid();
               boolean var7 = var3.readBoolean();
               boolean var8 = var3.readBoolean();
               var0.execute(
                  () -> {
                     if (consume(var1, var5)) {
                        if (var8) {
                           var1.sendMessage(Text.literal(StaffEconomy.appoint(var1, var6, var7, true) ? "已卸任。" : "不能卸任：岗位已变化。"), false);
                           send(var1);
                        } else {
                           StaffEconomy.Nomination var6x = StaffEconomy.nomination(var1, var6, var7).orElse(null);
                           ServerPlayerEntity var7x = var0.getPlayerManager().getPlayer(var6);
                           ResidentAuthority.Stamp var8x = SocietyBotsMod.ordinaryStamp(var7x);
                           if (var6x != null && var8x != null && !NOMINATIONS.containsKey(var1)) {
                              NOMINATIONS.put(var1, var6x);
                              if (!SocietyBotsMod.requestPromotionDecision(
                                 var6,
                                 var7,
                                 var7xx -> var0.execute(
                                    () -> {
                                       if (NOMINATIONS.remove(var1, var6x) && human(var1)) {
                                          boolean var7xxx = "accept".equals(var7xx)
                                             && var8x.equals(SocietyBotsMod.ordinaryStamp(var7x))
                                             && StaffEconomy.nomination(var1, var6, var7).filter(var6x::equals).isPresent()
                                             && StaffEconomy.appoint(var1, var6, var7, false);
                                          var1.sendMessage(Text.literal(var7xxx ? "Bot 接受晋升；工资、技能保持不变。" : "Bot 暂未接受，或岗位和合同已变化；没有晋升。"), false);
                                       }
                                    }
                                 )
                              )) {
                                 NOMINATIONS.remove(var1, var6x);
                                 var1.sendMessage(Text.literal("模型未就绪，未提交提名。"), false);
                              } else {
                                 var1.sendMessage(Text.literal("已提名，等待 Bot 自己回应。"), false);
                              }

                              send(var1);
                           } else {
                              var1.sendMessage(Text.literal("不能提名：需要合格、在线的受雇 Bot，且没有其他待回复的提名。"), false);
                              send(var1);
                           }
                        }
                     }
                  }
               );
            }
         }
      );
      ServerPlayNetworking.registerGlobalReceiver(FEE_DRAFT, (var0, var1, var2, var3, var4) -> {
         try {
            if (var3.readableBytes() < 35 || var3.readableBytes() > 130) {
               return;
            }

            UUID var5 = var3.readUuid();
            UUID var6 = var3.readUuid();
            String var7 = var3.readString(48);
            String var8 = var3.readString(17);
            if (var3.isReadable() || !validCurrency(var7) || !validFee(var8)) {
               return;
            }

            var0.execute(() -> {
               if (consume(var1, var5)) {
                  boolean var5x = StaffEconomy.proposeFee(var1, var6, new BigDecimal(var8), var7);
                  var1.sendMessage(Text.literal(var5x ? "费用草案已保存；现有合同和本期待发未改变。" : "草案未保存：金额精度、银行报价或人员归属已变化。"), false);
                  send(var1);
               }
            });
         } catch (RuntimeException var9) {
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(TERMS, (var0, var1, var2, var3, var4) -> {
         try {
            if (var3.readableBytes() < 18 || var3.readableBytes() > 100) {
               return;
            }

            UUID var5 = var3.readUuid();
            boolean var6 = var3.readBoolean();
            UUID var7 = var6 ? null : var3.readUuid();
            String var8 = var3.readString(48);
            if (var3.isReadable()) {
               return;
            }

            if (var6 ? !var8.matches("[a-z][a-z0-9_]{0,39}|personal:[0-9a-f-]{36}") : !var8.matches("[0-9]{1,12}(\\.[0-9]{1,4})?")) {
               return;
            }

            var0.execute(() -> {
               StaffNetwork.Session var5x = SESSIONS.get(var1);
               if (consume(var1, var5)) {
                  boolean var6x = var6 ? StaffEconomy.currency(var1, var8) : StaffEconomy.propose(var1, var7, new BigDecimal(var8), var5x.currency());
                  var1.sendMessage(Text.literal(var6x ? (var6 ? "统一计价币种已更新。" : "工资建议已保存，未修改现有合同。") : "无法保存：计价币种、报价、金额精度或人员归属已失效；请检查刷新后的页面。"), false);
                  send(var1);
               }
            });
         } catch (RuntimeException var9) {
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(OPEN_ACCOUNT, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 16) {
            UUID var5 = var3.readUuid();
            var0.execute(() -> {
               if (consume(var1, var5)) {
                  var1.sendMessage(Text.literal(openFamily(var1) ? "银行家庭账户已开立；没有扣款。" : "银行未能开立家庭账户。"), false);
                  send(var1);
               }
            });
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(FUND_ACCOUNT, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 20) {
            UUID var5 = var3.readUuid();
            int var6 = var3.readInt();
            if (var6 >= 1 && var6 <= 1000000000) {
               var0.execute(() -> {
                  if (consume(var1, var5)) {
                     var1.sendMessage(Text.literal(fundFamily(var1, var5, var6) ? "央行券已划入家庭银行账户。" : "未确认拨款成功；请核对余额，不要重发同一笔。"), false);
                     send(var1);
                  }
               });
            }
         }
      });
   }

   private static boolean throttleRequest(Map<ServerPlayerEntity, Long> var0, ServerPlayerEntity var1) {
      long var2 = System.nanoTime();
      Long var4 = (Long)var0.get(var1);
      if (var4 != null && var2 - var4 < 200000000L) {
         return false;
      } else {
         var0.put(var1, var2);
         return true;
      }
   }

   private static boolean validCurrency(String var0) {
      return var0.matches("[a-z][a-z0-9_]{0,39}|personal:[0-9a-f-]{36}");
   }

   private static boolean validFee(String var0) {
      return var0.matches("[0-9]{1,12}([.][0-9]{1,4})?") && new BigDecimal(var0).signum() > 0;
   }

   private static void installJobs() {
      ServerPlayNetworking.registerGlobalReceiver(STAFF_OPEN, (var0, var1, var2, var3, var4) -> {
         if (!var3.isReadable()) {
            var0.execute(() -> {
               if (human(var1) && throttleRequest(STAFF_REQUESTS, var1)) {
                  send(var1);
               }
            });
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(
         JOB_ACTION,
         (var0, var1, var2, var3, var4) -> {
            try {
               if (var3.readableBytes() < 17 || var3.readableBytes() > 520) {
                  return;
               }

               UUID var5 = var3.readUuid();
               short var6 = var3.readUnsignedByte();
               String var7 = var6 != 5 && var6 != 7 && var6 != 9 ? "" : var3.readString(16);
               String var8 = var6 == 4 ? var3.readString(24) : "";
               int var9 = var6 == 4 ? var3.readVarInt() : 0;
               String var10 = var6 == 7 && var3.isReadable() ? var3.readString(64) : "";
               String var11 = var6 != 3 && var6 != 6 && var6 != 8 && var6 != 10 ? "" : var3.readString(8);
               short var12 = var6 == 4 ? var3.readUnsignedByte() : 0;
               if (var6 > 10
                  || var6 == 1
                  || var6 == 2
                  || var3.isReadable()
                  || !var7.isEmpty() && !Roster.validName(var7)
                  || var6 == 4
                     && (
                        var12 >= WorkSites.Kind.values().length
                           || !WorkSites.validLabel(var8)
                           || (WorkSites.Kind.values()[var12] == WorkSites.Kind.DEPOT ? var9 != 0 : var9 < 1 || var9 > 16)
                     )
                  || (var6 == 5 || var6 == 7 || var6 == 9) && var7.isEmpty()
                  || (var6 == 3 || var6 == 6 || var6 == 8 || var6 == 10) && !var11.matches("[a-f0-9]{8}")) {
                  return;
               }

               var0.execute(() -> {
                  if (human(var1) && ServerPlayNetworking.canSend(var1, JOB_VIEW)) {
                     if (var6 == 0) {
                        if (!throttleRequest(JOB_REQUESTS, var1)) {
                           return;
                        }
                     } else {
                        StaffNetwork.JobSession var9x = JOB_SESSIONS.get(var1);
                        if (var9x == null || !var9x.token().equals(var5)) {
                           sendJobs(var1, "列表已过期。请从当前列表重新查看条款。", 0);
                           return;
                        }

                        JOB_SESSIONS.remove(var1);
                        if (System.nanoTime() - var9x.expires() >= 0L) {
                           sendJobs(var1, "界面已更新，请重新提交。", 0);
                           return;
                        }
                     }
                     String var10x = switch (var6) {
                        case 3 -> ProfessionActions.cancel(var1, var11);
                        case 4 -> WorkSites.register(var1, WorkSites.Kind.values()[var12], var9, var8) > 0 ? "作业位置已登记。" : "未登记，请检查名称、准星和现场权限。";
                        case 5 -> LiveDismissal.preview(var1, var7);
                        case 6 -> LiveDismissal.confirm(var1, var11, () -> send(var1));
                        case 7 -> LiveHiring.uiPreview(var1, var7, var10);
                        case 8 -> LiveHiring.uiConfirm(var1, var11);
                        case 9 -> LiveBuyout.uiPreview(var1, var7);
                        case 10 -> LiveBuyout.uiConfirm(var1, var11);
                        default -> "";
                     };
                     sendJobs(var1, var10x, var6 != 5 && var6 != 7 && var6 != 9 ? 0 : var6);
                  }
               });
            } catch (RuntimeException var13) {
            }
         }
      );
   }

   private static void sendJobs(ServerPlayerEntity var0, String var1, int var2) {
      UUID var3 = UUID.randomUUID();
      JOB_SESSIONS.put(var0, new StaffNetwork.JobSession(var3, System.nanoTime() + Duration.ofMinutes(4L).toNanos()));
      PacketByteBuf var4 = PacketByteBufs.create();
      var4.writeUuid(var3);
      var4.writeString(shortField(var1, 768), 768);
      var4.writeByte(var2);
      List<ProfessionActions.UiJob> var5 = ProfessionActions.uiJobs(var0);
      int var6 = Math.min(var5.size(), 128);
      var4.writeVarInt(var6);

      for (ProfessionActions.UiJob var7 : var5.subList(0, var6)) {
         var4.writeString(var7.bot(), 16);
         var4.writeString(shortField(var7.profession(), 48), 48);
         var4.writeBoolean(var7.needsDepot());
         jobStrings(var4, var7.variants(), 32, 64);
         jobStrings(var4, var7.sites(), 32, 24);
         jobStrings(var4, var7.depots(), 32, 24);
      }

      jobStrings(var4, ProfessionActions.summaries(var0), 64, 256);
      jobStrings(var4, List.copyOf(ProfessionActions.uiActiveCodes(var0)), 64, 8);
      jobStrings(var4, LiveHiring.uiListings(var0), 128, 16);
      jobStrings(var4, LiveHiring.uiProfessions(var0.getServer()), 32, 48);
      jobStrings(var4, LiveBuyout.uiListings(var0), 128, 16);
      ServerPlayNetworking.send(var0, JOB_VIEW, var4);
   }

   private static void jobStrings(PacketByteBuf var0, List<String> var1, int var2, int var3) {
      int var4 = Math.min(var1.size(), var2);
      var0.writeVarInt(var4);

      for (String var5 : var1.subList(0, var4)) {
         var0.writeString(shortField(var5, var3), var3);
      }
   }

   private static String shortField(String var0, int var1) {
      if (var0 == null) {
         return "";
      } else {
         return var0.length() <= var1 ? var0 : var0.substring(0, Character.isHighSurrogate(var0.charAt(var1 - 1)) ? var1 - 1 : var1);
      }
   }

   private static boolean consume(ServerPlayerEntity var0, UUID var1) {
      if (!human(var0)) {
         return false;
      } else {
         StaffNetwork.Session var2 = SESSIONS.get(var0);
         if (var2 != null && var2.token().equals(var1) && System.nanoTime() - var2.expires() < 0L) {
            SESSIONS.remove(var0);
            return true;
         } else {
            var0.sendMessage(Text.literal("页面已刷新，刚才的操作没有提交；请从新页面再操作。"), false);
            send(var0);
            return false;
         }
      }
   }

   static int open(ServerCommandSource var0) {
      ServerPlayerEntity var1 = var0.getPlayer();
      if (human(var1)
         && (
            ServerPlayNetworking.canSend(var1, QUOTED_FEE_VIEW)
               || ServerPlayNetworking.canSend(var1, FEE_VIEW)
               || ServerPlayNetworking.canSend(var1, EXPANDED_VIEW)
               || ServerPlayNetworking.canSend(var1, CATALOG_VIEW)
               || ServerPlayNetworking.canSend(var1, VIEW)
         )) {
         send(var1);
         return 1;
      } else {
         var0.sendError(Text.literal("需要真人玩家和支持人员管理的客户端。"));
         return 0;
      }
   }

   private static boolean human(ServerPlayerEntity var0) {
      return var0 != null
         && var0.isAlive()
         && !ResidentActors.fake(var0)
         && var0.getServer() != null
         && var0.getServer().getPlayerManager().getPlayer(var0.getUuid()) == var0;
   }

   private static void send(ServerPlayerEntity var0) {
      boolean var1 = ServerPlayNetworking.canSend(var0, QUOTED_FEE_VIEW);
      boolean var2 = var1 || ServerPlayNetworking.canSend(var0, FEE_VIEW);
      boolean var3 = var2 || ServerPlayNetworking.canSend(var0, EXPANDED_VIEW);
      boolean var4 = var3 || ServerPlayNetworking.canSend(var0, CATALOG_VIEW);
      if (var4 || ServerPlayNetworking.canSend(var0, VIEW)) {
         UUID var5 = UUID.randomUUID();
         StaffEconomy.Snapshot var6 = StaffEconomy.read(var0);
         SESSIONS.put(
            var0,
            new StaffNetwork.Session(
               var5,
               System.nanoTime() + Duration.ofMinutes(2L).toNanos(),
               var6.tables().displayCurrency(),
               var6.ready() ? BankPayroll.visibleDue(var0) : Set.of()
            )
         );
         PacketByteBuf var7 = PacketByteBufs.create();
         var7.writeUuid(var5);
         WagePricing.ServerMonth var8 = WagePricing.serverMonth(Math.max(0L, var0.getServer().getOverworld().getTime()));
         var7.writeLong(var8.number());
         var7.writeVarInt(var8.day());
         Class var9 = bankType();
         var7.writeBoolean(var9 != null);
         var7.writeString(balance(var0, var9), 64);
         var7.writeInt(HouseholdCash.balance(var0));
         var7.writeBoolean(var6.ready());
         var7.writeString(var6.tables().displayCurrency(), 48);
         BankPayroll.Overview var10 = BankPayroll.overview(var0);
         var7.writeByte(StaffEconomy.paySchedule(var6.settings(), var0.getUuid()));
         var7.writeVarInt(var10.early());
         var7.writeVarInt(var10.due());
         var7.writeVarInt(var10.overdue());
         HashMap var11 = new HashMap();
         if (var2 && var6.ready()) {
            try {
               for (Payroll.State var12 : LiveHiring.read(var0.getServer()).entries()) {
                  if (var0.getUuid().equals(var12.agreement().employer())) {
                     var11.put(var12.agreement().bot(), var12);
                  }
               }
            } catch (IllegalArgumentException | IOException var18) {
            }
         }

         sendRows(var7, var6.tables().household(), var0, var2, var1, var6.settings(), var11);
         sendRows(var7, var6.tables().military(), var0, var2, var1, var6.settings(), var11);
         if (var4) {
            List<StaffCurrencies.Choice> var19 = var6.ready() ? StaffEconomy.bankCurrencies(var6.tables().displayCurrency()) : List.of();
            var7.writeVarInt(var19.size());

            for (StaffCurrencies.Choice var20 : var19) {
               var7.writeString(var20.id(), 48);
               var7.writeString(var20.name(), 64);
               if (var1) {
                  WagePricing.Quote var15 = StaffEconomy.quote(var20.id()).orElse(null);
                  var7.writeString(var15 == null ? "" : var15.unitsPerDiamond().toPlainString(), 32);
                  if (var15 != null) {
                     var7.writeByte(var15.scale());
                  }
               }
            }

            boolean var21 = ResidentActors.canConfigure(var0.getCommandSource());
            var7.writeBoolean(var21);
            if (var21) {
               List<Roster.Bot> var22 = BotLifecycle.entries(var0.getServer());
               var7.writeVarInt(var22.size());

               for (Roster.Bot var23 : var22) {
                  var7.writeString(var23.name(), 16);
                  int var17 = SpawnPreset.forProfession(var23.profession()).ordinal();
                  var7.writeByte(!var3 && var17 >= 9 ? 0 : var17);
                  var7.writeBoolean(ResidentActors.ordinary(var0.getServer().getPlayerManager().getPlayer(var23.id()), true));
               }
            }
         }

         ServerPlayNetworking.send(var0, var1 ? QUOTED_FEE_VIEW : (var2 ? FEE_VIEW : (var3 ? EXPANDED_VIEW : (var4 ? CATALOG_VIEW : VIEW))), var7);
      }
   }

   private static void sendRows(
      PacketByteBuf var0, List<StaffTables.Row> var1, ServerPlayerEntity var2, boolean var3, boolean var4, Properties var5, Map<UUID, Payroll.State> var6
   ) {
      MinecraftServer var7 = var2.getServer();
      LeadershipJournal var8 = null;

      try {
         var8 = LiveLeadership.read(var7);
      } catch (IOException var18) {
      }

      var0.writeVarInt(var1.size());

      for (StaffTables.Row var9 : var1) {
         StaffTables.Entry var11 = var9.member();
         var0.writeBoolean(var11 != null);
         if (var11 != null) {
            var0.writeUuid(var11.id());
            var0.writeString(var11.name(), 16);
            var0.writeString(var11.role().contract().name(), 16);
            WagePricing.ContractPrice var12 = var11.current();
            var0.writeString(var12 == null ? "" : var12.wage().stripTrailingZeros().toPlainString() + " " + var12.currency(), 80);
            var0.writeString(var9.recommended() == null ? "" : var9.recommended().stripTrailingZeros().toPlainString(), 48);
            var0.writeLong(var11.due() == null ? Long.MIN_VALUE : var11.due() - var7.getOverworld().getTime());
            String var13 = "";
            if (var9.seat() != StaffTables.Seat.MEMBER && var8 != null) {
               LeadershipTraining.Practice var14 = var8.practice(var11.id(), var9.seat());
               boolean var15 = var9.seat() == StaffTables.Seat.OFFICER
                  ? var11.officerTrained()
                  : var11.skills().specialty() == BotOccupation.Profession.HOUSEHOLD_STEWARD;
               var13 = var14.specialist(var15) ? "专职" : "兼任 " + var14.receipts().size() + "/12";
            }

            var0.writeString(var13, 24);
            if (var3) {
               String var19 = var5.getProperty(var2.getUuid() + ".proposal." + var11.id(), "");
               String[] var20 = var19.split(" ", -1);
               if (var20.length != 2 || !validCurrency(var20[0]) || !validFee(var20[1])) {
                  var19 = "";
               }

               var0.writeString(var19, 80);
               Payroll.State var16 = (Payroll.State)var6.get(var11.id());
               if (var16 == null) {
                  var0.writeByte(0);
               } else if (var16.pending() != null) {
                  var0.writeByte(2);
               } else if (Payroll.windowWage(var16, var7.getOverworld().getTime()).isPresent()) {
                  var0.writeByte(1);
               } else {
                  var0.writeByte(3);
               }

               if (var4) {
                  int var17 = StaffTables.suggestedDiamonds(var9.seat(), var11).movePointRight(2).intValueExact();
                  var0.writeShort(var17);
               }
            }
         }
      }
   }

   static Class<?> bankType() {
      if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
         return null;
      } else {
         try {
            Class var0 = Class.forName("dev.jdguo.bank.api.ModuleAccounts");
            var0.getMethod("open", ServerPlayerEntity.class, String.class, String.class, UUID.class);
            var0.getMethod("centralBalance", ServerPlayerEntity.class, String.class, String.class, UUID.class);
            return var0;
         } catch (LinkageError | ReflectiveOperationException var1) {
            return null;
         }
      }
   }

   static String balance(ServerPlayerEntity var0, Class<?> var1) {
      if (var1 == null) {
         return "";
      } else {
         try {
            Method var2 = var1.getMethod("centralBalance", ServerPlayerEntity.class, String.class, String.class, UUID.class);
            Object var6;
            if (var2.invoke(null, var0, "societybots", "household", var0.getUuid()) instanceof Optional var4 && (var6 = var4.orElse(null)) instanceof String) {
               String var5 = (String)var6;
               if (var5.matches("[0-9]{1,45}(\\.[0-9]{1,4})?")) {
                  return var5;
               }
            }

            return "";
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var7) {
            return "";
         }
      }
   }

   private static boolean fundFamily(ServerPlayerEntity var0, UUID var1, int var2) {
      try {
         Object result = fundFamilyResult(var0, var1, var2);
         return result != null && Boolean.TRUE.equals(result.getClass().getMethod("success").invoke(result));
      } catch (RuntimeException | LinkageError | ReflectiveOperationException unavailable) {
         return false;
      }
   }

   private static boolean openFamily(ServerPlayerEntity var0) {
      try {
         Object result = openFamilyResult(var0);
         return result != null && Boolean.TRUE.equals(result.getClass().getMethod("success").invoke(result));
      } catch (RuntimeException | LinkageError | ReflectiveOperationException unavailable) {
         return false;
      }
   }

   static Object openFamilyResult(ServerPlayerEntity player) throws ReflectiveOperationException {
      Class<?> api = bankType();
      if (api == null) throw new IllegalStateException("BankMod 未加载或家庭账户接口不兼容");
      return api.getMethod("open", ServerPlayerEntity.class, String.class, String.class, UUID.class)
            .invoke(null, player, "societybots", "household", player.getUuid());
   }

   static Object fundFamilyResult(ServerPlayerEntity player, UUID operation, int amount) throws ReflectiveOperationException {
      Class<?> api = bankType();
      if (api == null) throw new IllegalStateException("BankMod 未加载或家庭账户接口不兼容");
      return api.getMethod("fund", ServerPlayerEntity.class, String.class, String.class, UUID.class, BigInteger.class, UUID.class)
            .invoke(null, player, "societybots", "household", player.getUuid(), BigInteger.valueOf(amount), operation);
   }

   private record JobSession(UUID token, long expires) {
   }

   private record Session(UUID token, long expires, String currency, Set<String> dueWages) {
   }
}
