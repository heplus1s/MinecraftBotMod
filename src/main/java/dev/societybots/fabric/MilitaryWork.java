package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.ChatWorkOrder;
import dev.societybots.core.Employment;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.StaffTables;
import dev.societybots.militia.LightUnitEconomy;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

final class MilitaryWork {
   private static final Map<MinecraftServer, Map<UUID, MilitaryWork.Patrol>> LIVE = new WeakHashMap<>();

   private MilitaryWork() {
   }

   static void install() {
      ServerEntityEvents.ENTITY_LOAD.register((var0, var1) -> {
         if (var0 instanceof ProjectileEntity var2 && CombatBoundary.blockedProjectile(var2)) {
            var2.discard();
         }
      });
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         Map<UUID, MilitaryWork.Patrol> var1 = LIVE.remove(var0);
         if (var1 != null) {
            var1.values().forEach(MilitaryWork.Patrol::stop);
         }
      });
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         Map<UUID, MilitaryWork.Patrol> var1 = LIVE.get(var0);
         if (var1 != null) {
            Iterator var2 = var1.values().iterator();

            while (var2.hasNext()) {
               MilitaryWork.Patrol var3 = (MilitaryWork.Patrol)var2.next();
               if (!tick(var3)) {
                  var3.stop();
                  var2.remove();
               }
            }
         }
      });
   }

   static boolean bindLightSquad(ServerPlayerEntity var0, UUID var1) {
      if (SocietyBotsMod.ordinaryStamp(var0) != null && var1 != null) {
         Map<UUID, MilitaryWork.Patrol> var2 = LIVE.get(var0.getServer());
         MilitaryWork.Patrol var3 = var2 == null ? null : (MilitaryWork.Patrol)var2.get(var0.getUuid());
         if (var3 == null || !var3.commander.equals(var0.getUuid()) || var3.lightSquad.size() >= 8 || !connected(var3) || !authority(var3)) {
            return false;
         } else {
            return !LightUnitEconomy.ownedBy(var0.getServer(), var1, var3.owner.getUuid()) && !LightUnitEconomy.ownedBy(var0.getServer(), var1, var0.getUuid())
               ? false
               : var3.lightSquad.add(var1);
         }
      } else {
         return false;
      }
   }

   static MilitaryWork.LightOrder lightOrder(ServerWorld var0, UUID var1, UUID var2, BlockPos var3) {
      Map<UUID, MilitaryWork.Patrol> var4 = LIVE.get(var0.getServer());
      if (var4 != null && var2 != null) {
         for (MilitaryWork.Patrol var5 : var4.values()) {
            if (var5.world == var0
               && var5.commander.equals(var5.officer.getUuid())
               && (var2.equals(var5.commander) || var2.equals(var5.owner.getUuid()) && var5.lightSquad.contains(var1))) {
               BlockPos var7 = var5.officer.getBlockPos();
               if (var3.isWithinDistance(var7, 24.0)) {
                  if (!var5.stopped
                     && !var5.survivalPaused
                     && !var5.nightPaused
                     && !var5.blocked
                     && !var5.targetBlocked
                     && var5.marchChosen
                     && connected(var5)
                     && WorkWalk.loaded(var0, var7)
                     && CombatBoundary.corridor(var0, var1, var3, var7)) {
                     if (var5.authorityAt <= var0.getTime() && !authority(var5)) {
                        return new MilitaryWork.LightOrder(null, true);
                     }

                     return new MilitaryWork.LightOrder(var7, false);
                  }

                  return new MilitaryWork.LightOrder(null, true);
               }
            }
         }

         return null;
      } else {
         return null;
      }
   }

   static boolean busy(MinecraftServer var0, UUID var1) {
      Map<UUID, MilitaryWork.Patrol> var2 = LIVE.get(var0);
      return WarSkirmishes.engaged(var0, var1) || var2 != null && var2.containsKey(var1);
   }

   static boolean controlsMotion(MinecraftServer var0, UUID var1) {
      Map<UUID, MilitaryWork.Patrol> var2 = LIVE.get(var0);
      MilitaryWork.Patrol var3 = var2 == null ? null : (MilitaryWork.Patrol)var2.get(var1);
      return WarSkirmishes.engaged(var0, var1) || var3 != null && !var3.stopped && !var3.survivalPaused && !var3.nightPaused;
   }

   static List<String> summaries(ServerPlayerEntity var0) {
      Map<UUID, MilitaryWork.Patrol> var1 = LIVE.get(var0.getServer());
      return var1 == null
         ? List.of()
         : var1.values()
            .stream()
            .filter(var1x -> var1x.owner == var0 && !var1x.stopped)
            .map(var0x -> "[" + var0x.code + "] " + var0x.officer.getName().getString() + " · " + var0x.name + " · " + var0x.result)
            .limit(24L)
            .toList();
   }

   static boolean stopEmployee(ServerPlayerEntity owner, UUID id) {
      var live = LIVE.get(owner.getServer()); var patrol = live == null ? null : live.get(id);
      if (patrol == null || patrol.owner != owner) return false;
      patrol.record("发起人取消了这份任务。"); patrol.stop(); live.remove(id, patrol); return true;
   }

   static boolean cancel(ServerPlayerEntity var0, String var1) {
      Map<UUID, MilitaryWork.Patrol> var2 = LIVE.get(var0.getServer());
      if (var2 == null) {
         return false;
      } else {
         List<MilitaryWork.Patrol> var3 = var2.values().stream().filter(var2x -> var2x.owner == var0 && var2x.code.equals(var1)).toList();
         var3.forEach(var0x -> {
            var0x.record("发起人取消了这份任务。");
            var0x.stop();
         });
         return !var3.isEmpty();
      }
   }

   static String start(ServerPlayerEntity var0, ChatWorkOrder.Draft var1, WorkSites.Pin var2, String var3, String var4) {
      MinecraftServer var5 = var0.getServer();
      if (!ChatOrderIntake.canAsk(var0, var1)) {
         return "军官或指派权限已经变化。";
      } else {
         UUID var6 = var1.workers().get(0);
         ServerPlayerEntity var7 = var5.getPlayerManager().getPlayer(var6);
         ResidentAuthority.Stamp var8 = SocietyBotsMod.ordinaryStamp(var7);
         if (var8 != null
            && !busy(var5, var6)
            && !ConstructionWork.busy(var5, var6)
            && !WorkAssignments.busy(var5, var6)
            && !LiveWork.busy(var5, var6)
            && var2.in(var7.getServerWorld())
            && WorkWalk.loaded(var7.getServerWorld(), var2.position())) {
            MilitaryWork.Patrol var9 = new MilitaryWork.Patrol(var0, var7, var8, var1, var2, var3, var4, new MilitaryWork.Report());
            ResidentBreaks.interrupt(var5, var6);
            IndependentAutonomy.playerOrder(var7);
            LIVE.computeIfAbsent(var5, var0x -> new HashMap<>()).put(var6, var9);
            var9.record("已接任务：" + var3 + "，尚未到据点。");
            return "军官已收到 " + var3 + " 的工单，将自行决定骑乘、徒步或暂缓；到达前不报告结果。";
         } else {
            return "军官、据点或工作状态不可用，未派工。";
         }
      }
   }

   static void managedMuster(ServerPlayerEntity owner, ServerPlayerEntity officer, String site, WorkSites.Pin pin) {
      var actorRole = ManagedEmployees.leader(owner, officer.getUuid());
      if (actorRole == null || actorRole.profession() != BotOccupation.Profession.OFFICER
            || !dev.societybots.core.ManagedMode.available(AdvancedPriorities.level(officer))) return;
      var order = new ChatWorkOrder.Draft(List.of(officer.getUuid()), ChatWorkOrder.Kind.SCOUT, site, null, null,
            ChatWorkOrder.SiteKind.HOSTILE_SITE, ChatWorkOrder.Bearing.N);
      if (!ChatOrderIntake.canAsk(owner, order)) return;
      ProfessionTrace.step(officer, BotOccupation.Profession.OFFICER, "MUSTER");
      int offered = 0;
      for (var row : StaffEconomy.read(owner).tables().military()) {
         if (row.seat() != StaffTables.Seat.MEMBER || row.member() == null || !row.member().role().profession().enlisted()) continue;
         var target = owner.getServer().getPlayerManager().getPlayer(row.member().id());
         if (target == null || !ManagedEmployees.mayDirect(owner, officer, target, actorRole, row.member().role(), BotOccupation.Delegation.MILITARY_DUTY)) continue;
         var stamp = SocietyBotsMod.ordinaryStamp(target);
         var contract = StaffEconomy.read(owner).signed().get(target.getUuid()).contract();
         if (SocietyBotsMod.requestMilitaryDuty(target.getUuid(), site, response -> owner.getServer().execute(() -> {
            var current = StaffEconomy.read(owner).signed().get(target.getUuid());
            var currentLeader = ManagedEmployees.leader(owner, officer.getUuid());
            if (!ManagedEmployees.configuredSite(owner, officer.getUuid(), site, pin)
                  || !"accept".equals(response) || current == null || !contract.equals(current.contract()) || currentLeader == null
                  || !stamp.equals(SocietyBotsMod.ordinaryStamp(target))
                  || !ManagedEmployees.mayDirect(owner, officer, target, currentLeader, current.role(), BotOccupation.Delegation.MILITARY_DUTY)) return;
            try {
               if (!pin.equals(WorkSites.get(owner, WorkSites.Kind.HOSTILE_SITE, site))) return;
            } catch (java.io.IOException unavailable) { return; }
            var patrol = new Patrol(owner, target, stamp, order, pin, site, UUID.randomUUID().toString().substring(0, 8), new Report());
            if (!authority(patrol)) return;
            if (patrol.cavalry) {
               patrol.mount = CavalryStable.mountForDuty(target);
               if (patrol.mount == null) return;
               ProfessionTrace.step(target, BotOccupation.Profession.CAVALRY, "MOUNT");
            }
            patrol.marchChosen = true;
            ResidentBreaks.interrupt(owner.getServer(), target.getUuid());
            IndependentAutonomy.playerOrder(target);
            LIVE.computeIfAbsent(owner.getServer(), s -> new HashMap<>()).put(target.getUuid(), patrol);
            patrol.record("已接受托管军官召集，前往登记据点观察并驻守。");
            ManagedEmployees.log(officer, "GUARD_ASSIGNED", 1);
         }))) offered++;
      }
      ManagedEmployees.log(officer, "MUSTER", offered);
   }

   private static List<StaffTables.Row> squadCandidates(MilitaryWork.Patrol var0) {
      if (var0.order.kind() != ChatWorkOrder.Kind.CLEAR) {
         return List.of();
      } else {
         StaffEconomy.Snapshot var1 = StaffEconomy.read(var0.owner);
         return !var1.ready()
            ? List.of()
            : var1.tables()
               .military()
               .stream()
               .filter(
                  var1x -> var1x.seat() == StaffTables.Seat.MEMBER
                     && var1x.member() != null
                     && var1x.member().role().profession().enlisted()
                     && available(var0, var1x.member().id())
               )
               .toList();
      }
   }

   private static boolean available(MilitaryWork.Patrol var0, UUID var1) {
      MinecraftServer var2 = var0.world.getServer();
      ServerPlayerEntity var3 = var2.getPlayerManager().getPlayer(var1);
      return SocietyBotsMod.ordinaryStamp(var3) != null
         && var3.getServerWorld() == var0.world
         && !busy(var2, var1)
         && !ConstructionWork.busy(var2, var1)
         && !WorkAssignments.busy(var2, var1)
         && !LiveWork.busy(var2, var1)
         && !LiveRedemption.locked(var2, var1);
   }

   private static MilitaryWork.SquadSeat squadSeat(MilitaryWork.Patrol var0, UUID var1, boolean var2) {
      StaffEconomy.Snapshot var3 = StaffEconomy.read(var0.owner);
      if (!var3.ready()) {
         return null;
      } else {
         StaffEconomy.SignedWorker var4 = var3.signed().get(var0.commander);
         StaffEconomy.SignedWorker var5 = var3.signed().get(var1);
         if (var4 != null && var5 != null && var0.owner.getUuid().equals(var4.role().controller()) && var0.owner.getUuid().equals(var5.role().controller())) {
            boolean var6 = var3.tables()
               .military()
               .stream()
               .anyMatch(var1x -> var1x.seat() == StaffTables.Seat.OFFICER && var1x.member() != null && var1x.member().id().equals(var0.commander));
            boolean var7 = var3.tables()
               .military()
               .stream()
               .anyMatch(
                  var2x -> var2x.seat() == StaffTables.Seat.MEMBER
                     && var2x.member() != null
                     && var2x.member().id().equals(var1)
                     && var2x.member().role().profession().enlisted()
                     && var2 == (var2x.member().role().profession() == BotOccupation.Profession.CAVALRY)
               );
            return var6 && var7 ? new MilitaryWork.SquadSeat(var4.contract(), var5.contract()) : null;
         } else {
            return null;
         }
      }
   }

   private static boolean squadLine(MilitaryWork.Patrol var0, ServerPlayerEntity var1, String var2) {
      MinecraftServer var3 = var0.world.getServer();
      if (var3.getPlayerManager().getPlayer(var0.owner.getUuid()) == var0.owner && !SocietyBotsMod.isRegisteredOrdinary(var0.owner)) {
         StaffEconomy.Snapshot var4 = StaffEconomy.read(var0.owner);
         if (!var4.ready()) {
            return false;
         } else {
            MutableText var5 = Text.literal("【小队 " + var0.code + "】" + var1.getGameProfile().getName() + "：" + var2);
            var0.owner.sendMessage(var5, false);

            for (StaffTables.Row var6 : var4.tables().military()) {
               if (var6.member() != null) {
                  ServerPlayerEntity var8 = var3.getPlayerManager().getPlayer(var6.member().id());
                  if (SocietyBotsMod.ordinaryStamp(var8) != null && var8 != var0.owner) {
                     var8.sendMessage(var5, false);
                  }
               }
            }

            return true;
         }
      } else {
         return false;
      }
   }

   private static void offerSquad(MilitaryWork.Patrol var0, boolean var1) {
      MinecraftServer var2 = var0.world.getServer();

      for (StaffTables.Row var3 : squadCandidates(var0)) {
         if (var1 == (var3.member().role().profession() == BotOccupation.Profession.CAVALRY)) {
            UUID var5 = var3.member().id();
            ServerPlayerEntity var6 = var2.getPlayerManager().getPlayer(var5);
            ResidentAuthority.Stamp var7 = SocietyBotsMod.ordinaryStamp(var6);
            MilitaryWork.SquadSeat var8 = squadSeat(var0, var5, var1);
            if (var7 != null && var8 != null && squadLine(var0, var0.officer, var3.member().name() + "，请前往「" + var0.name + "」执行已确认的据点任务。")) {
               if (SocietyBotsMod.requestMilitaryDuty(
                  var5,
                  var0.name,
                  var7x -> var2.execute(
                     () -> {
                        var0.pendingMuster--;
                        Map<UUID, MilitaryWork.Patrol> var8x = LIVE.get(var2);
                        if (var8x != null
                           && var8x.get(var0.commander) == var0
                           && !var0.stopped
                           && connected(var0)
                           && var0.world.getTime() < var0.musterDeadline
                           && var7.equals(SocietyBotsMod.ordinaryStamp(var6))
                           && available(var0, var5)
                           && var8.equals(squadSeat(var0, var5, var1))) {
                           String var10000;
                           label45: {
                              switch (var7x.hashCode()) {
                                 case -1423461112:
                                    if (var7x.equals("accept")) {
                                       var10000 = "收到，我接受这个任务。";
                                       break label45;
                                    }
                                    break;
                                 case 1542349558:
                                    if (var7x.equals("decline")) {
                                       var10000 = "我不接受这个任务。";
                                       break label45;
                                    }
                              }

                              var10000 = "我暂时不能接这个任务。";
                           }

                           String var9 = var10000;
                           if (squadLine(var0, var6, var9) && "accept".equals(var7x)) {
                              MilitaryWork.Patrol var11 = new MilitaryWork.Patrol(
                                 var0.owner, var6, var7, var0.order, var0.site, var0.name, var0.code, var0.report
                              );
                              if (authority(var11) && var1 == var11.cavalry) {
                                 if (var11.cavalry) {
                                    var11.mount = CavalryStable.mountForDuty(var6);
                                    if (var11.mount == null) {
                                       squadLine(var0, var6, "未找到就近可骑的已登记战马；本次未出动。");
                                       return;
                                    }
                                 }

                                 if (var11.cavalry) ProfessionTrace.step(var6, BotOccupation.Profession.CAVALRY, "MOUNT");
                                 var11.marchChosen = true;
                                 ResidentBreaks.interrupt(var2, var5);
                                 IndependentAutonomy.playerOrder(var6);
                                 var8x.put(var5, var11);
                                 var0.report.combined = true;
                                 var11.record("已接受军官命令，前往确认过的据点。");
                              }
                           }
                        }
                     }
                  )
               )) {
                  var0.pendingMuster++;
               } else {
                  squadLine(var0, var6, "暂时无法取得我的决定，本次不出动。");
               }
            }
         }
      }
   }

   private static boolean chooseMarch(MilitaryWork.Patrol var0, long var1) {
      if (var0.waiting || var1 < var0.next) {
         return true;
      } else if (var0.declines >= 3) {
         return end(var0, "未取得军官的有效出动决定，未派队。");
      } else {
         List<StaffTables.Row> var3 = squadCandidates(var0);
         long var4 = var3.stream().filter(var0x -> var0x.member().role().profession() == BotOccupation.Profession.CAVALRY).count();
         long var6 = var3.size() - var4;
         HorseEntity var8 = CavalryStable.officerHorse(var0.officer, var0.owner.getUuid());
         LinkedHashMap var9 = new LinkedHashMap();
         if (var8 != null && (var4 > 0L || var6 == 0L)) {
            var9.put("mounted", var4 > 0L ? "骑马并邀请同队骑兵；不派步兵" : "骑马独自出动");
         }

         var9.put("foot", var6 > 0L ? "徒步并邀请同队步兵；不派骑兵" : "徒步独自出动；不派骑兵");
         var0.waiting = true;
         long var10 = ++var0.revision;
         if (!SocietyBotsMod.requestMarchChoice(
            var0.officer.getUuid(),
            var10,
            "已确认据点：" + var0.name + "；当前允许出动，军官未触发生存暂停。“没有随队人员”并不阻止独自出动。在线可邀步兵：" + var6 + "；骑兵：" + var4 + "；可用装鞍马：" + (var8 != null),
            var9,
            var7 -> var0.world.getServer().execute(() -> {
               if (!var0.stopped && var10 == var0.revision && var0.waiting) {
                  var0.waiting = false;
                  if (!connected(var0) || !authority(var0)) {
                     var0.stop();
                  } else if (!waitForNightPay(var0, var0.world.getTime()) && !AdvancedPriorities.survival(var0.officer)) {
                     String var8x = var7.orElse("");
                     if (var8x.equals("wait")) {
                        var0.next = var0.world.getTime() + 300L;
                        if (!var0.deferredMarch) {
                           var0.deferredMarch = true;
                           String var13 = "军官暂缓出动；工单保留，稍后重新判断。";
                           var0.record(var13);
                           var0.owner.sendMessage(Text.literal("【工单 " + var0.code + "】" + var13), false);
                        }
                     } else if (!var9.containsKey(var8x)) {
                        var0.declines++;
                        var0.next = var0.world.getTime() + 20L;
                     } else {
                        boolean var9x = var8x.equals("mounted");
                        if (var9x) {
                           var0.mount = CavalryStable.mountOfficer(var0.officer, var0.owner.getUuid());
                           if (var0.mount == null) {
                              var0.declines++;
                              var0.record("合适的马已离开或被占用，重新决定出动方式。");
                              return;
                           }

                           var0.borrowedHorse = var0.owner.getUuid().equals(var0.mount.getOwnerUuid());
                        } else {
                           Entity var11;
                           if ((var11 = var0.officer.getVehicle()) instanceof HorseEntity) {
                              HorseEntity var10x = (HorseEntity)var11;
                              if (CavalryStable.officerMountValid(var0.officer, var0.owner.getUuid(), var10x)) {
                                 var0.officer.stopRiding();
                              }
                           }
                        }

                        var0.marchChosen = true;
                        var0.deferredMarch = false;
                        var0.declines = 0;
                        String var12 = var9x ? "军官决定骑马出动。" : (var4 > 0L && var8 == null ? "没有可用的装鞍马。军官决定徒步，本次不派骑兵。" : "军官决定徒步出动。");
                        var0.record(var12);
                        var0.owner.sendMessage(Text.literal("【工单 " + var0.code + "】" + var12), false);
                        var0.musterDeadline = var0.world.getTime() + 220L;
                        ProfessionTrace.step(var0.officer, profession(var0), "MUSTER");
                        offerSquad(var0, var9x);
                     }
                  }
               }
            })
         )) {
            var0.waiting = false;
            var0.next = var1 + 30L;
         }

         return true;
      }
   }

   static NightDuty.Scope nightScope(ServerPlayerEntity var0, ServerPlayerEntity var1, String var2) {
      Map<UUID, MilitaryWork.Patrol> var3 = LIVE.get(var0.getServer());
      MilitaryWork.Patrol var4 = var3 == null ? null : (MilitaryWork.Patrol)var3.get(var1.getUuid());
      return var4 != null
            && var4.owner == var0
            && var4.officer == var1
            && !var4.stopped
            && var4.code.equalsIgnoreCase(var2)
            && connected(var4)
            && authority(var4)
         ? var4.extra
         : null;
   }

   private static boolean waitForNightPay(MilitaryWork.Patrol var0, long var1) {
      if (var0.extra != null && NightDuty.night(var0.officer)) {
         if (var1 >= var0.payCheckAt) {
            var0.paidNight = NightDuty.permission(var0.world.getServer(), var0.extra, false);
            var0.payCheckAt = var1 + 20L;
         }

         return !var0.paidNight;
      } else {
         return false;
      }
   }

   private static boolean tick(MilitaryWork.Patrol var0) {
      if (var0.stopped) {
         return false;
      } else {
         long var1 = var0.world.getTime();
         if (var1 < var0.until && connected(var0) && (var1 < var0.authorityAt || authority(var0))) {
            if (QuickWarOrders.hasOrder(var0.world.getServer(), var0.officer.getUuid())) {
               if (var0.walk != null) {
                  var0.walk.stop();
                  var0.walk = null;
               }

               if (var0.waiting) {
                  var0.waiting = false;
                  var0.revision++;
               }

               return true;
            } else if (!AdvancedPriorities.survival(var0.officer) && !ResidentSurvival.busy(var0.world.getServer(), var0.officer.getUuid())) {
               if (var0.survivalPaused) {
                  var0.survivalPaused = false;
                  var0.record("生存条件恢复，重新检查据点任务。");
               }

               if (waitForNightPay(var0, var1)) {
                  if (!var0.nightPaused) {
                     var0.nightPaused = true;
                     var0.waiting = false;
                     var0.revision++;
                     if (var0.walk != null) {
                        var0.walk.stop();
                     }

                     var0.walk = null;
                     var0.record("待本夜加班费到账，不执行夜间命令。");
                     var0.owner
                        .sendMessage(
                           Text.literal(
                              "【工单 "
                                 + var0.code
                                 + "】如需夜间出动 "
                                 + var0.officer.getGameProfile().getName()
                                 + "，户主可用 /botmod night-pay "
                                 + var0.code
                                 + " "
                                 + var0.officer.getGameProfile().getName()
                                 + " 央行券数额。"
                           ),
                           false
                        );
                  }

                  return true;
               } else {
                  if (var0.nightPaused) {
                     var0.nightPaused = false;
                     var0.record("恢复执行据点任务。");
                  }

                  if (!var0.marchChosen) {
                     return chooseMarch(var0, var1);
                  } else if (var0.pendingMuster > 0 && var1 < var0.musterDeadline) {
                     return true;
                  } else if (var0.walk != null) {
                     WorkWalk.Result var11 = var0.walk.tick();
                     if (var11 == WorkWalk.Result.MOVING) {
                        return true;
                     } else {
                        var0.walk.stop();
                        var0.walk = null;
                        if (var11 == WorkWalk.Result.BLOCKED) {
                           if (var0.arrived) {
                              var0.targetBlocked = true;
                           } else {
                              var0.blocked = true;
                           }

                           var0.record("当前短路线受阻。");
                        } else {
                           if (var0.site.covers(location(var0))) {
                              var0.arrived = true;
                           }

                           var0.targetBlocked = false;
                           var0.record("走到指定位置。");
                        }

                        return true;
                     }
                  } else if (!var0.waiting && var1 >= var0.next) {
                     if (!CombatBoundary.safe(var0.world, var0.officer.getUuid(), location(var0))) {
                        return end(var0, "战斗路线进入他人领地或敏感设施，已停手。");
                     } else if (var0.declines < 3 && !var0.blocked) {
                        var0.arrived = var0.site.covers(location(var0)) && location(var0).isWithinDistance(var0.site.position(), 6.0);
                        if (var0.arrived && !var0.observedSite) {
                           var0.observedSite = true;
                           ProfessionTrace.step(var0.officer, profession(var0), "OBSERVE_OR_FIGHT");
                        }
                        List<HostileEntity> var3 = var0.arrived ? hostiles(var0) : List.of();
                        List<HostileEntity> var4 = var3.stream()
                           .filter(var1x -> allowed(var0, var1x) && var0.officer.canSee(var1x))
                           .sorted(Comparator.comparingDouble(var0.officer::squaredDistanceTo))
                           .toList();
                        if (var0.arrived && var0.order.kind() == ChatWorkOrder.Kind.SCOUT) {
                           return guardThenReport(var0, "已抵达 " + var0.name + "。当前视线内记录到 " + var4.size() + " 个游戏敌对生物；未交战。");
                        } else {
                           boolean var6 = var0.order.kind() == ChatWorkOrder.Kind.CLEAR;
                           if (var0.arrived && var6 && var3.isEmpty() && allLoaded(var0)) {
                              if (var0.guardUntil == 0 && var0.report.defeated && var0.report.combined && ChatOrderIntake.canAsk(var0.owner, var0.order)) {
                                 LiveLeadership.confirmed(var0.world.getServer(), var0.commander, StaffTables.Seat.OFFICER, var0.report.id.toString());
                              }

                              return guardThenReport(var0, var0.report.defeated ? "已清理 " + var0.name + "；复核标记范围，未发现剩余敌对生物。" : "已抵达 " + var0.name + "；标记范围内当前未发现敌对生物。");
                           } else {
                              LinkedHashMap var7 = new LinkedHashMap();
                              if (!var0.arrived) {
                                 var7.put("move_site", var0.mount == null ? "步行到任务地图标记" : "骑马到任务地图标记");
                              }

                              HostileEntity var8 = var4.isEmpty() ? null : (HostileEntity)var4.get(0);
                              if (var6 && var8 != null) {
                                 int var9 = weaponSlot(var0);
                                 if (var9 < 0) {
                                    return end(var0, "没有合适的实物武器，未执行清理。");
                                 }

                                 if (!CombatArms.ready(var0.officer, var0.officer.getMainHandStack())) {
                                    var7.put("equip_weapon", "装备自己背包里的合适武器");
                                 } else if (withinAttackReach(var0, var8)) {
                                    if (var0.officer.getAttackCooldownProgress(0.0F) < 0.92) {
                                       var0.next = var1 + 2L;
                                       return true;
                                    }

                                    var7.put("attack_mob", "对眼前已核验的 Minecraft 敌对生物执行受控攻击（远程需实物弹药）");
                                 } else if (!var0.targetBlocked) {
                                    var7.put("move_mob", var0.mount == null ? "走向已看见的 Minecraft 敌对生物" : "骑马接近已看见的 Minecraft 敌对生物");
                                 }
                              }

                              if (var7.isEmpty()) {
                                 return end(var0, "范围未完全可见、短路线受阻或动作条件不足；未宣布清理完成。");
                              } else {
                                 var0.waiting = true;
                                 long var12 = ++var0.revision;
                                 if (!SocietyBotsMod.requestConfirmedWorkStep(
                                    var0.officer.getUuid(),
                                    var12,
                                    "已确认标记任务；是否到达=" + var0.arrived + "；看见的敌对生物=" + var4.size() + "；上一步=" + var0.result,
                                    var7,
                                    var4x -> var0.world
                                       .getServer()
                                       .execute(
                                          () -> {
                                             if (!var0.stopped
                                                && var12 == var0.revision
                                                && var0.waiting
                                                && !QuickWarOrders.hasOrder(var0.world.getServer(), var0.officer.getUuid())) {
                                                var0.waiting = false;
                                                if (!connected(var0) || !authority(var0)) {
                                                   var0.stop();
                                                } else if (!waitForNightPay(var0, var0.world.getTime()) && !AdvancedPriorities.survival(var0.officer)) {
                                                   String var5;
                                                   switch ((var5 = var4x.orElse("")).hashCode()) {
                                                      case -1961140087:
                                                         if (var5.equals("attack_mob")) {
                                                            if (var8 != null && canHit(var0, var8)) {
                                                               var0.officer.swingHand(Hand.MAIN_HAND, true);
                                                               var0.officer.attack(var8);
                                                               if (!var8.isAlive()) {
                                                                  var0.report.defeated = true;
                                                               }

                                                               var0.declines = 0;
                                                               var0.record("完成一次实际玩家攻击动作。");
                                                            } else {
                                                               var0.record("目标距离、弹药或权限不满足，未攻击。");
                                                            }

                                                            return;
                                                         }
                                                         break;
                                                      case -104087150:
                                                         if (var5.equals("move_mob")) {
                                                            if (var8 != null && allowed(var0, var8) && var0.officer.canSee(var8)) {
                                                               move(var0, var8.getBlockPos(), true);
                                                            } else {
                                                               var0.record("目标已移开或已消失。");
                                                            }

                                                            return;
                                                         }
                                                         break;
                                                      case 476889355:
                                                         if (var5.equals("equip_weapon")) {
                                                            int var6x = weaponSlot(var0);
                                                            if (var6x < 0) {
                                                               var0.declines++;
                                                               var0.record("已经没有可用武器。");
                                                            } else {
                                                               LiveWork.equip(var0.officer, var6x);
                                                               var0.declines = 0;
                                                               var0.record("已装备实际武器。");
                                                            }

                                                            return;
                                                         }
                                                         break;
                                                      case 1068439285:
                                                         if (var5.equals("move_site")) {
                                                            move(var0, var0.site.position(), false);
                                                            return;
                                                         }
                                                   }

                                                   var0.declines++;
                                                   var0.record("动作模型未给出有效步骤。");
                                                }
                                             }
                                          }
                                       )
                                 )) {
                                    var0.waiting = false;
                                    var0.next = var1 + 30L;
                                 }

                                 return true;
                              }
                           }
                        }
                     } else {
                        return end(var0, "未能到达或没有可执行动作；未宣布清理完成。");
                     }
                  } else {
                     return true;
                  }
               }
            } else {
               if (!var0.survivalPaused) {
                  var0.survivalPaused = true;
                  var0.waiting = false;
                  var0.revision++;
                  if (var0.walk != null) {
                     var0.walk.stop();
                  }

                  var0.walk = null;
                  var0.record("生存优先：补给或避险后继续。");
               }

               return true;
            }
         } else {
            return end(var0, "任务过期或指挥权限变化。");
         }
      }
   }

   private static void move(MilitaryWork.Patrol var0, BlockPos var1, boolean var2) {
      ProfessionTrace.step(var0.officer, profession(var0), "MARCH");
      var0.walk = WorkWalk.combatPoint(var0.officer, var0.mount, var1, var0.officer.getUuid()).orElse(null);
      if (var0.walk == null) {
         if (var2) {
            var0.targetBlocked = true;
         } else {
            var0.blocked = true;
         }

         var0.record("地形或目标超过可达短路线。");
      } else {
         var0.declines = 0;
         var0.record(var0.mount == null ? "开始步行。" : "开始骑行。");
      }
   }

   static boolean mayAttackSubject(ServerPlayerEntity var0, Entity var1) {
      return CombatBoundary.target(var0, var1, false);
   }

   static boolean ownsActiveInteractions(ServerPlayerInteractionManager var0) {
      for (Map<UUID, MilitaryWork.Patrol> var1 : LIVE.values()) {
         for (MilitaryWork.Patrol var3 : var1.values()) {
            if (var3.officer.interactionManager == var0 && !var3.stopped && !var3.nightPaused && !var3.survivalPaused) {
               return true;
            }
         }
      }

      return false;
   }

   static boolean permitsStrike(ServerPlayerEntity var0, Entity var1) {
      Map<UUID, MilitaryWork.Patrol> var2 = LIVE.get(var0.getServer());
      MilitaryWork.Patrol var3 = var2 == null ? null : (MilitaryWork.Patrol)var2.get(var0.getUuid());
      return var3 != null
         && var3.order.kind() == ChatWorkOrder.Kind.CLEAR
         && var3.arrived
         && connected(var3)
         && authority(var3)
         && var1 instanceof HostileEntity var4
         && allowed(var3, var4);
   }

   private static List<HostileEntity> hostiles(MilitaryWork.Patrol var0) {
      BlockPos var1 = var0.site.position();
      int var2 = var0.site.radius();
      return var0.world
         .getEntitiesByClass(
            HostileEntity.class, new Box(var1).expand(var2, Math.min(var2, 4), var2), var1x -> var1x.isAlive() && var0.site.covers(var1x.getBlockPos())
         );
   }

   private static BlockPos location(MilitaryWork.Patrol var0) {
      return var0.mount == null ? var0.officer.getBlockPos() : var0.mount.getBlockPos();
   }

   private static boolean allowed(MilitaryWork.Patrol var0, HostileEntity var1) {
      return var1.isAlive()
         && var1.getWorld() == var0.world
         && var0.site.covers(location(var0))
         && var0.site.covers(var1.getBlockPos())
         && mayAttackSubject(var0.officer, var1)
         && CombatBoundary.corridor(var0.world, var0.officer.getUuid(), location(var0), var1.getBlockPos());
   }

   private static boolean withinAttackReach(MilitaryWork.Patrol var0, HostileEntity var1) {
      return allowed(var0, var1) && var0.officer.squaredDistanceTo(var1) <= CombatArms.reach(var0.officer, 8.0) && var0.officer.canSee(var1);
   }

   private static boolean canHit(MilitaryWork.Patrol var0, HostileEntity var1) {
      return CombatArms.ready(var0.officer, var0.officer.getMainHandStack())
         && withinAttackReach(var0, var1)
         && var0.officer.getAttackCooldownProgress(0.0F) >= 0.92;
   }

   private static int weaponSlot(MilitaryWork.Patrol var0) {
      PlayerInventory var1 = var0.officer.getInventory();
      if (CombatArms.ready(var0.officer, var0.officer.getMainHandStack())) {
         return var1.selectedSlot;
      } else {
         for (int var2 = 0; var2 < 36; var2++) {
            if (CombatArms.ready(var0.officer, var1.getStack(var2))) {
               return var2;
            }
         }

         return -1;
      }
   }

   private static boolean allLoaded(MilitaryWork.Patrol var0) {
      BlockPos var1 = var0.site.position();
      int var2 = var0.site.radius();

      for (int var3 = var1.getX() - var2 >> 4; var3 <= var1.getX() + var2 >> 4; var3++) {
         for (int var4 = var1.getZ() - var2 >> 4; var4 <= var1.getZ() + var2 >> 4; var4++) {
            if (!var0.world.getChunkManager().isChunkLoaded(var3, var4)) {
               return false;
            }
         }
      }

      return true;
   }

   private static boolean connected(MilitaryWork.Patrol var0) {
      return var0.owner.isAlive()
         && var0.world.getServer().getPlayerManager().getPlayer(var0.owner.getUuid()) == var0.owner
         && var0.stamp.equals(SocietyBotsMod.ordinaryStamp(var0.officer))
         && var0.officer.getServerWorld() == var0.world
         && (!var0.cavalry || var0.mount != null)
         && (
            var0.mount == null
               || var0.officer.getVehicle() == var0.mount
                  && var0.mount.isAlive()
                  && var0.mount.isSaddled()
                  && (!var0.commander.equals(var0.officer.getUuid()) || CavalryStable.officerMountValid(var0.officer, var0.owner.getUuid(), var0.mount))
         );
   }

   private static boolean authority(MilitaryWork.Patrol var0) {
      var0.authorityAt = var0.world.getTime() + 20L;
      if (!ChatOrderIntake.canAsk(var0.owner, var0.order)) {
         return false;
      } else {
         boolean var1 = var0.commander.equals(var0.officer.getUuid());
         StaffEconomy.Snapshot var2 = StaffEconomy.read(var0.owner);
         if (!var2.ready()) {
            return false;
         } else {
            StaffTables.Entry var3 = var2.tables()
               .military()
               .stream()
               .filter(var1x -> var1x.seat() == (var1 ? StaffTables.Seat.OFFICER : StaffTables.Seat.MEMBER))
               .map(StaffTables.Row::member)
               .filter(Objects::nonNull)
               .filter(var2x -> var2x.id().equals(var0.officer.getUuid()) && (var1 || var2x.role().profession().enlisted()))
               .findFirst()
               .orElse(null);
            if (var3 == null) {
               return false;
            } else {
               var0.cavalry = !var1 && var3.role().profession() == BotOccupation.Profession.CAVALRY;
               if (var3.role().contract() == Employment.Scheme.WAGED) {
                  try {
                     UUID var4 = var0.officer.getUuid();
                     Employment var5 = LiveHiring.employment(LiveHiring.read(var0.world.getServer()), var4);
                     if (var5.scheme() != Employment.Scheme.WAGED || !var0.owner.getUuid().equals(var5.employer())) {
                        return false;
                     }

                     BlockPos var6 = var0.site.position();
                     var0.extra = new NightDuty.Scope(
                        var0.owner.getUuid(),
                        var4,
                        var5.contractId(),
                        var0.commander,
                        var0.site.kind()
                           + ":"
                           + var0.site.dimension()
                           + ":"
                           + var6.getX()
                           + ","
                           + var6.getY()
                           + ","
                           + var6.getZ()
                           + ","
                           + var0.site.radius()
                           + ":"
                           + var0.code
                     );
                  } catch (IOException var7) {
                     return false;
                  }
               } else {
                  var0.extra = null;
               }

               return true;
            }
         }
      }
   }

   private static BotOccupation.Profession profession(MilitaryWork.Patrol patrol) {
      return patrol.commander.equals(patrol.officer.getUuid()) ? BotOccupation.Profession.OFFICER
            : patrol.cavalry ? BotOccupation.Profession.CAVALRY : BotOccupation.Profession.SOLDIER;
   }

   private static boolean guardThenReport(MilitaryWork.Patrol patrol, String report) {
      var job = profession(patrol);
      if (patrol.guardUntil == 0) {
         patrol.guardUntil = patrol.world.getTime() + 60;
         ProfessionTrace.step(patrol.officer, job, "GUARD");
      }
      // Re-evaluate the actual site and threats each tick; survival and authority gates remain above us.
      if (patrol.world.getTime() < patrol.guardUntil) return true;
      ProfessionTrace.step(patrol.officer, job, "REPORT");
      return end(patrol, report);
   }

   private static boolean end(MilitaryWork.Patrol var0, String var1) {
      var0.record(var1);
      if (var0.world.getServer().getPlayerManager().getPlayer(var0.owner.getUuid()) == var0.owner) {
         var0.owner.sendMessage(Text.literal("【工单 " + var0.code + "】" + var0.officer.getGameProfile().getName() + "：" + var1), false);
      }

      return false;
   }

   record LightOrder(BlockPos point, boolean stop) {
   }

   private static final class Patrol {
      final ServerPlayerEntity owner;
      final ServerPlayerEntity officer;
      final UUID commander;
      final ResidentAuthority.Stamp stamp;
      final ChatWorkOrder.Draft order;
      final WorkSites.Pin site;
      final String name;
      final String code;
      final ServerWorld world;
      final MilitaryWork.Report report;
      final Set<UUID> lightSquad = new HashSet<>();
      final long until;
      WorkWalk walk;
      long next;
      long authorityAt;
      long revision;
      long payCheckAt;
      long musterDeadline;
      long guardUntil;
      int declines;
      int pendingMuster;
      boolean deferredMarch;
      boolean waiting;
      boolean arrived;
      boolean observedSite;
      boolean blocked;
      boolean stopped;
      boolean targetBlocked;
      boolean cavalry;
      boolean paidNight;
      boolean nightPaused;
      boolean survivalPaused;
      boolean marchChosen;
      boolean borrowedHorse;
      NightDuty.Scope extra;
      HorseEntity mount;
      String result = "已收到任务。";

      Patrol(
         ServerPlayerEntity var1,
         ServerPlayerEntity var2,
         ResidentAuthority.Stamp var3,
         ChatWorkOrder.Draft var4,
         WorkSites.Pin var5,
         String var6,
         String var7,
         MilitaryWork.Report var8
      ) {
         this.owner = var1;
         this.officer = var2;
         this.commander = var4.workers().get(0);
         this.stamp = var3;
         this.order = var4;
         this.site = var5;
         this.name = var6;
         this.code = var7;
         this.report = var8;
         this.world = var2.getServerWorld();
         this.until = this.world.getTime() + 24000L;
      }

      void record(String var1) {
         this.result = var1;
         LiveWork.assignmentFact(this.owner, this.officer, var1);
         this.next = this.world.getTime() + 10L;
      }

      void stop() {
         this.stopped = true;
         if (this.walk != null) {
            this.walk.stop();
         }

         if (this.borrowedHorse && this.officer.getVehicle() == this.mount) {
            this.officer.stopRiding();
         }
      }
   }

   private static final class Report {
      final UUID id = UUID.randomUUID();
      boolean combined;
      boolean defeated;
   }

   private record SquadSeat(UUID officerContract, UUID memberContract) {
   }
}
