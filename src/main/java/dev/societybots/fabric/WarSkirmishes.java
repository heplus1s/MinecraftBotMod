package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.SkirmishTracker;
import dev.societybots.militia.LightUnitEconomy;
import dev.societybots.militia.LightUnitEntity;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

public final class WarSkirmishes {
   private static final int MAX = 8;
   private static final int RADIUS = 12;
   private static final int EMPTY_GRACE = 120;
   private static final int IDLE = 600;
   private static final Map<MinecraftServer, Map<UUID, WarSkirmishes.Order>> ORDERS = new WeakHashMap<>();
   private static final Map<MinecraftServer, Map<UUID, WarSkirmishes.Snapshot>> LAST = new WeakHashMap<>();

   private WarSkirmishes() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         Map<UUID, WarSkirmishes.Order> var1 = ORDERS.remove(var0);
         if (var1 != null) {
            var1.values().forEach(WarSkirmishes.Order::stop);
         }

         LAST.remove(var0);
      });
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         Map<UUID, WarSkirmishes.Order> var1 = ORDERS.get(var0);
         if (var1 != null) {
            Iterator var2 = var1.values().iterator();

            while (var2.hasNext()) {
               WarSkirmishes.Order var3 = (WarSkirmishes.Order)var2.next();
               String var4 = tick(var3, (WarSkirmishes.Order)var1.get(var3.enemy));
               if (var4 != null) {
                  finish(var0, var3, var4);
                  var2.remove();
                  ServerPlayerEntity var5 = var0.getPlayerManager().getPlayer(var3.owner);
                  if (var5 != null) {
                     var5.sendMessage(Text.literal("【战事】" + var4 + "，参战者结束战斗，恢复原职责。"), false);
                  }
               }
            }
         }
      });
   }

   static String start(ServerPlayerEntity var0, UUID var1, BlockPos var2, List<String> var3, List<UUID> var4) {
      MinecraftServer var5 = var0.getServer();
      ServerWorld var6 = var0.getServerWorld();
      UUID var7 = var0.getUuid();
      if (var5 != null && var5.isOnThread() && LiveHiring.human(var0) && LiveWars.hostile(var5, var7, var1)) {
         if (var2 != null
            && var0.getBlockPos().isWithinDistance(var2, 32.0)
            && safe(var6, var7, var2)
            && var3 != null
            && var4 != null
            && var3.size() + var4.size() >= 1
            && var3.size() + var4.size() <= 8) {
            Map<UUID, WarSkirmishes.Order> var8 = ORDERS.computeIfAbsent(var5, var0x -> new HashMap<>());
            if (var8.containsKey(var7)) {
               return "已有战斗工单，请先撤回。";
            } else {
               StaffEconomy.Snapshot var9 = StaffEconomy.read(var0);
               if (!var3.isEmpty() && !var9.ready()) {
                  return "正式军籍不可用。";
               } else {
                  ArrayList<WarSkirmishes.Fighter> var10 = new ArrayList<>();
                  HashSet var11 = new HashSet();

                  for (String var12 : var3) {
                     ServerPlayerEntity var14 = var5.getPlayerManager().getPlayer(var12);
                     ResidentAuthority.Stamp var15 = SocietyBotsMod.ordinaryStamp(var14);
                     if (var15 == null) {
                        return "点名的正式 Bot 未在线：" + var12;
                     }

                     StaffEconomy.SignedWorker var16 = var9.signed().get(var14.getUuid());
                     if (var16 == null
                        || !military(var7, var16.role())
                        || !var11.add(var14.getUuid())
                        || !available(var5, var14.getUuid())
                        || !deployable(var6, var7, var2, var14)) {
                        return "未参战：军籍、武器、安全地形或现有任务不符：" + var12;
                     }

                     var10.add(new WarSkirmishes.Fighter(var14, var16.contract(), var15));
                  }

                  for (UUID var17 : var4) {
                     if (!(
                        (var17 == null ? null : var6.getEntity(var17)) instanceof LightUnitEntity var22
                           && var11.add(var17)
                           && deployable(var6, var7, var2, var22)
                     )) {
                        return "未参战：轻量守卫不是可用的已武装自家士兵。";
                     }

                     UUID var23 = var22.warContract(var7);
                     if (var23 == null) {
                        return "未参战：轻量守卫不是可用的已武装自家士兵。";
                     }

                     var10.add(new WarSkirmishes.Fighter(var22, var23, null));
                  }

                  for (WarSkirmishes.Fighter var18 : var10) {
                     if (var18.stamp != null) {
                        ResidentBreaks.interrupt(var5, var18.actor.getUuid());
                     }
                  }

                  var8.put(var7, new WarSkirmishes.Order(var7, var1, var6, var2, new ArrayList<>(var10)));
                  return "已登记 " + var10.size() + " 名已武装参战者，仅交战于宣战敌方已入战的军队。";
               }
            }
         } else {
            return "战点必须可安全抵达，且须点名 1–8 名已有武器的参战者。";
         }
      } else {
         return "双方未处于有效宣战状态。";
      }
   }

   static void relayFromQuickOrder(ServerPlayerEntity var0, ServerPlayerEntity var1, LightUnitEntity var2) {
      MinecraftServer var3 = var0.getServer();
      if (var3 != null && LiveHiring.human(var0) && var3.isOnThread()) {
         Map<UUID, WarSkirmishes.Order> var4 = ORDERS.get(var3);
         WarSkirmishes.Order var5 = var4 == null ? null : (WarSkirmishes.Order)var4.get(var0.getUuid());
         if (var5 != null
            && LiveWars.hostile(var3, var5.owner, var5.enemy)
            && var5.fighters.size() < 8
            && !engaged(var3, var2.unitId())
            && deployable(var5.world, var5.owner, var5.anchor, var2)) {
            WarSkirmishes.Fighter var6 = var5.fighters
               .stream()
               .filter(var2x -> var2x.actor == var1 && !var2x.retired && !var2x.casualty && valid(var5, var2x))
               .findFirst()
               .orElse(null);
            if (var6 != null && officerRole(var5, var6)) {
               UUID var7 = var2.warContract(var1.getUuid());
               if (var7 != null && var1.getBlockPos().isWithinDistance(var2.getPos(), 20.0)) {
                  if (var5.battle == null || var5.battle.reinforce(var1.getUuid(), var2.unitId(), true)) {
                     WarSkirmishes.Fighter var8 = new WarSkirmishes.Fighter(var2, var7, null);
                     var8.relay = var6;
                     var5.fighters.add(var8);
                  }
               }
            }
         }
      }
   }

   static void leaveForQuickOrder(MinecraftServer var0, UUID var1) {
      Map<UUID, WarSkirmishes.Order> var2 = ORDERS.get(var0);
      if (var2 != null) {
         for (WarSkirmishes.Order var3 : var2.values()) {
            for (WarSkirmishes.Fighter var5 : var3.fighters) {
               if (var5.actor.getUuid().equals(var1) || var5.relay != null && var5.relay.actor.getUuid().equals(var1)) {
                  var5.retired = true;
                  var5.stop();
               }
            }
         }
      }
   }

   static boolean ownsInteractions(ServerPlayerInteractionManager var0) {
      for (Map<UUID, WarSkirmishes.Order> var1 : ORDERS.values()) {
         for (WarSkirmishes.Order var3 : var1.values()) {
            for (WarSkirmishes.Fighter var5 : var3.fighters) {
               if (!var5.retired && !var5.casualty && var5.actor instanceof ServerPlayerEntity var7 && var7.interactionManager == var0) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   static void withdraw(MinecraftServer var0, UUID var1) {
      Map<UUID, WarSkirmishes.Order> var2 = ORDERS.get(var0);
      WarSkirmishes.Order var3 = var2 == null ? null : (WarSkirmishes.Order)var2.remove(var1);
      if (var3 != null) {
         finish(var0, var3, "主动撤回");
      }
   }

   static WarSkirmishes.Snapshot status(MinecraftServer var0, UUID var1) {
      Map<UUID, WarSkirmishes.Order> var2 = ORDERS.get(var0);
      WarSkirmishes.Order var3 = var2 == null ? null : (WarSkirmishes.Order)var2.get(var1);
      return var3 != null ? snapshot(var3, "参战", false) : LAST.getOrDefault(var0, Map.of()).get(var1);
   }

   private static void finish(MinecraftServer var0, WarSkirmishes.Order var1, String var2) {
      var1.stop();
      Map var3 = LAST.computeIfAbsent(var0, var0x -> new LinkedHashMap<>());
      var3.remove(var1.owner);
      var3.put(var1.owner, snapshot(var1, var2, true));
      if (var3.size() > 32) {
         var3.remove(var3.keySet().iterator().next());
      }
   }

   private static WarSkirmishes.Snapshot snapshot(WarSkirmishes.Order var0, String var1, boolean var2) {
      HashSet var3 = new HashSet();
      HashSet var4 = new HashSet();
      HashSet var5 = new HashSet();

      for (WarSkirmishes.Fighter var6 : var0.fighters) {
         UUID var8 = var6.actor.getUuid();
         if (var6.casualty || var6.actor.isDead()) {
            var4.add(var8);
         } else if (!var2 && !var6.retired) {
            var3.add(var8);
         } else {
            var5.add(var8);
         }
      }

      return new WarSkirmishes.Snapshot(Set.copyOf(var3), Set.copyOf(var4), Set.copyOf(var5), var1);
   }

   static boolean confirmedDefeat(MinecraftServer var0, UUID var1) {
      WarSkirmishes.Snapshot var2 = status(var0, var1);
      if (var2 != null && var2.participating().isEmpty() && var2.returned().isEmpty() && !var2.casualties().isEmpty()) {
         try {
            if (LightUnitEconomy.hasOwnedMilitary(var0, var1)) {
               return false;
            } else {
               PayrollJournal var3 = LiveHiring.read(var0);
               return var3.entries()
                  .stream()
                  .filter(var1x -> var1.equals(var1x.agreement().employer()))
                  .allMatch(var1x -> var2.casualties().contains(var1x.agreement().bot()));
            }
         } catch (RuntimeException | IOException var4) {
            return false;
         }
      } else {
         return false;
      }
   }

   static int defenders(ServerWorld var0, UUID var1, BlockPos var2, int var3) {
      MinecraftServer var4 = var0.getServer();
      Map<UUID, WarSkirmishes.Order> var5 = ORDERS.get(var4);
      WarSkirmishes.Order var6 = var5 == null ? null : (WarSkirmishes.Order)var5.get(var1);
      if (var2 != null && var3 >= 0) {
         ServerPlayerEntity var7 = var0.getServer().getPlayerManager().getPlayer(var1);
         int var8 = LiveHiring.human(var7)
               && var7.getServerWorld() == var0
               && !var7.isSpectator()
               && !var7.isCreative()
               && WorkWalk.loaded(var0, var7.getBlockPos())
               && var7.getBlockPos().isWithinDistance(var2, var3)
               && CombatArms.ready(var7, var7.getMainHandStack())
            ? 1
            : 0;
         HashSet var9 = new HashSet();
         if (var7 != null
            && SocietyBotsMod.isRegisteredOrdinary(var7)
            && var7.isAlive()
            && var7.getServerWorld() == var0
            && var2.isWithinDistance(var7.getPos(), var3)
            && LiveNobility.mayLead(var0.getServer(), var1)) {
            var9.add(var1);
         }

         if (var6 != null && var6.world == var0 && LiveWars.hostile(var0.getServer(), var6.owner, var6.enemy)) {
            var6.fighters
               .stream()
               .filter(
                  var4x -> !var4x.retired
                     && !var4x.casualty
                     && !QuickWarOrders.withdraws(var4, var4x.actor.getUuid())
                     && valid(var6, var4x)
                     && var2.isWithinDistance(var4x.actor.getPos(), var3)
               )
               .forEach(var1x -> var9.add(var1x.actor.getUuid()));
         }

         WarSkirmishes.Snapshot var10 = status(var0.getServer(), var1);

         for (LightUnitEntity var11 : var0.getEntitiesByClass(
            LightUnitEntity.class,
            new Box(var2).expand(var3),
            var4x -> var4x.warContract(var1) != null && !QuickWarOrders.withdraws(var4, var4x.unitId()) && var2.isWithinDistance(var4x.getPos(), var3)
         )) {
            if (var10 == null || !var10.returned().contains(var11.unitId())) {
               var9.add(var11.unitId());
            }
         }

         return var8 + var9.size();
      } else {
         return 0;
      }
   }

   static boolean canCommand(MinecraftServer var0, UUID var1, UUID var2) {
      Map<UUID, WarSkirmishes.Order> var3 = ORDERS.get(var0);
      WarSkirmishes.Order var4 = var3 == null ? null : (WarSkirmishes.Order)var3.get(var1);
      return var4 != null
         && LiveWars.hostile(var0, var4.owner, var4.enemy)
         && var4.fighters.stream().anyMatch(var2x -> !var2x.retired && !var2x.casualty && var2x.actor.getUuid().equals(var2) && valid(var4, var2x));
   }

   static boolean engaged(MinecraftServer var0, UUID var1) {
      Map<UUID, WarSkirmishes.Order> var2 = ORDERS.get(var0);
      return var2 != null
         && var2.values()
            .stream()
            .flatMap(var0x -> var0x.fighters.stream())
            .anyMatch(var1x -> !var1x.retired && !var1x.casualty && var1x.actor.getUuid().equals(var1));
   }

   public static boolean controlsLight(ServerWorld var0, UUID var1) {
      return engaged(var0.getServer(), var1);
   }

   private static String tick(WarSkirmishes.Order var0, WarSkirmishes.Order var1) {
      ServerWorld var2 = var0.world;
      MinecraftServer var3 = var2.getServer();
      long var4 = var2.getTime();
      if (LiveWars.hostile(var3, var0.owner, var0.enemy) && safe(var2, var0.owner, var0.anchor)) {
         if (var1 != null && var1.world == var2 && var1.enemy.equals(var0.owner) && var0.battle == null && var1.battle == null) {
            var0.battle = var1.battle = new SkirmishTracker(cohort(var0), cohort(var1), var4, false);
         }

         for (WarSkirmishes.Fighter var6 : var0.fighters) {
            if (!var6.casualty && !var6.retired) {
               if (var6.actor.isDead()) {
                  var6.casualty = true;
                  var6.stop();
                  var0.activity = var4;
                  if (var0.battle != null) {
                     var0.battle.casualty(var6.actor.getUuid(), var4);
                  }
               } else if (!valid(var0, var6)) {
                  var6.retired = true;
                  var6.stop();
               }
            }
         }

         if (var0.battle != null && var0.battle.tick(var4, true) != SkirmishTracker.Result.ACTIVE) {
            return "战斗已结束";
         } else {
            long var20 = var0.fighters.stream().filter(var0x -> var0x.casualty).count();
            if (var20 * 5L >= var0.fighters.size() * 3) {
               return "实际伤亡达到六成";
            } else if (var0.fighters.stream().noneMatch(var0x -> !var0x.retired && !var0x.casualty)) {
               return "无可参战成员";
            } else {
               List<WarSkirmishes.Fighter> var8 = var1 != null && var1.world == var2 && var1.enemy.equals(var0.owner)
                  ? var1.fighters
                     .stream()
                     .filter(
                        var3x -> !var3x.retired
                           && !var3x.casualty
                           && !QuickWarOrders.withdraws(var3, var3x.actor.getUuid())
                           && valid(var1, var3x)
                           && var3x.actor.getBlockPos().isWithinDistance(var0.anchor, 12.0)
                     )
                     .toList()
                  : List.of();
               ServerPlayerEntity var9 = var3.getPlayerManager().getPlayer(var0.enemy);
               if (!armedEnemy(var0, var9)) {
                  var9 = null;
               }

               if (var8.isEmpty() && var9 == null && var4 - var0.lastEnemy >= 120L) {
                  return "未发现可交战敌军";
               } else {
                  if (!var8.isEmpty() || var9 != null) {
                     var0.lastEnemy = var4;
                  }

                  if (var4 - var0.activity >= 600L) {
                     return "600 刻无战斗进展";
                  } else {
                     for (WarSkirmishes.Fighter var10 : var0.fighters) {
                        if (!var10.casualty && !var10.retired) {
                           if (!QuickWarOrders.permitsEngagement(var3, var10.actor.getUuid())) {
                              var10.stopRoute();
                           } else {
                              WarSkirmishes.Fighter var12 = var8.stream()
                                 .filter(var1x -> valid(var1, var1x))
                                 .min(Comparator.comparingDouble(var1x -> var1x.actor.squaredDistanceTo(var10.actor)))
                                 .orElse(null);
                              if (var12 != null && strike(var0, var10, var1, var12, var4)) {
                                 var0.activity = var4;
                                 var1.activity = var4;
                                 if (var0.battle != null) {
                                    var0.battle.contact(var4);
                                 }
                              }

                              if (var12 == null && var9 != null) {
                                 strikeHuman(var0, var10, var9, var4);
                              }

                              if (var10.actor instanceof ServerPlayerEntity var13) {
                                 if (QuickWarOrders.chasingAllowed(var3, var10.actor.getUuid())
                                    && var12 != null
                                    && !canReach(var10.actor, var12.actor, CombatArms.reach(var10.actor, 8.0))) {
                                    if (var10.route != null && var10.route.tick() != WorkWalk.Result.MOVING) {
                                       var10.stop();
                                    }

                                    if (var4 % 10L == 0L && var10.route == null) {
                                       for (int var14 = 0; var14 < 4; var14++) {
                                          Direction var15 = Direction.fromHorizontal(var10.approach++ & 3);
                                          BlockPos var16 = var12.actor.getBlockPos().offset(var15);
                                          if (var16.isWithinDistance(var0.anchor, 12.0) && safe(var2, var0.owner, var16)) {
                                             Entity var19;
                                             HorseEntity var10000;
                                             if ((var19 = var13.getVehicle()) instanceof HorseEntity) {
                                                HorseEntity var18 = (HorseEntity)var19;
                                                var10000 = var18;
                                             } else {
                                                var10000 = null;
                                             }

                                             HorseEntity var17 = var10000;
                                             var10.route = WorkWalk.combatPoint(
                                                   var13,
                                                   var17,
                                                   var16,
                                                   var0.owner,
                                                   var2x -> var2x.isWithinDistance(var0.anchor, 12.0) && safe(var2, var0.owner, var2x)
                                                )
                                                .orElse(null);
                                             if (var10.route != null) {
                                                break;
                                             }
                                          }
                                       }
                                    }
                                 } else {
                                    var10.stopRoute();
                                 }
                              }
                           }
                        }
                     }

                     return null;
                  }
               }
            }
         }
      } else {
         return "停战或战点已不可用";
      }
   }

   private static SkirmishTracker.Cohort cohort(WarSkirmishes.Order var0) {
      HashSet var1 = new HashSet();
      HashSet var2 = new HashSet();

      for (WarSkirmishes.Fighter var3 : var0.fighters) {
         var1.add(var3.actor.getUuid());
         if (var3.stamp == null) {
            var2.add(var3.actor.getUuid());
         }
      }

      return new SkirmishTracker.Cohort(var1, var2);
   }

   private static boolean canReach(LivingEntity var0, LivingEntity var1, double var2) {
      return var0.squaredDistanceTo(var1) <= var2 && var0.canSee(var1);
   }

   private static boolean strike(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1, WarSkirmishes.Order var2, WarSkirmishes.Fighter var3, long var4) {
      if (var2 != null
         && !exhausted(var0, var4)
         && !exhausted(var2, var4)
         && LiveWars.hostile(var0.world.getServer(), var0.owner, var2.owner)
         && valid(var0, var1)
         && valid(var2, var3)
         && safe(var0.world, var0.owner, var3.actor.getBlockPos())
         && safe(var0.world, var2.owner, var1.actor.getBlockPos())
         && canReach(var1.actor, var3.actor, CombatArms.reach(var1.actor, var1.stamp == null ? 4 : 8))
         && warCorridor(var0.world, var0.owner, var1.actor.getBlockPos(), var3.actor.getBlockPos())) {
         ItemStack var6 = var1.actor.getMainHandStack();
         if (CombatArms.ranged(var6)) {
            if (var4 < var1.nextRanged) {
               return false;
            } else {
               var1.nextRanged = var4 + CombatArms.interval(var6);
               Predicate var11 = eligibleRemote(var0, var1, var2);
               if (var11 == null) {
                  return false;
               } else {
                  boolean var13 = CombatArms.fire(var1.actor, var3.actor, var11);

                  for (WarSkirmishes.Fighter var14 : var2.fighters) {
                     if (var14.actor.isDead() && !var14.casualty) {
                        score(var0, var2, var14);
                     }
                  }

                  return var13 && var2.fighters.stream().anyMatch(var2x -> var2x.lastImpact == var4);
               }
            }
         } else if (!(var1.actor instanceof LightUnitEntity var7)) {
            ServerPlayerEntity var12 = (ServerPlayerEntity)var1.actor;
            if (var12.getAttackCooldownProgress(0.0F) < 0.92F) {
               return false;
            } else {
               var12.resetLastAttackedTicks();
               boolean var9 = CombatArms.meleeHit(var12, var3.actor, (float)var12.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE));
               if (var9) {
                  LiveWars.recordContact(var0.world, var0.owner, var2.owner);
                  if (var3.actor.isDead()) {
                     score(var0, var2, var3);
                  }
               }

               return var9;
            }
         } else {
            boolean var8 = var4 % 20L == 0L && var7.warHit(var3.actor);
            if (var8) {
               LiveWars.recordContact(var0.world, var0.owner, var2.owner);
               if (var3.actor.isDead()) {
                  score(var0, var2, var3);
               }
            }

            return var8;
         }
      } else {
         return false;
      }
   }

   private static boolean armedEnemy(WarSkirmishes.Order var0, ServerPlayerEntity var1) {
      return var1 != null
         && var1.getUuid().equals(var0.enemy)
         && var0.world.getServer().isPvpEnabled()
         && LiveHiring.human(var1)
         && var1.isAlive()
         && var1.getServerWorld() == var0.world
         && !var1.isCreative()
         && !var1.isSpectator()
         && CombatArms.weapon(var1.getMainHandStack())
         && var1.getBlockPos().isWithinDistance(var0.anchor, 12.0)
         && safe(var0.world, var0.owner, var1.getBlockPos());
   }

   private static boolean mayFireAtHuman(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1, LivingEntity var2) {
      return var2 instanceof ServerPlayerEntity var3
         && armedEnemy(var0, var3)
         && LiveWars.hostile(var0.world.getServer(), var0.owner, var0.enemy)
         && warCorridor(var0.world, var0.owner, var1.actor.getBlockPos(), var3.getBlockPos());
   }

   private static void strikeHuman(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1, ServerPlayerEntity var2, long var3) {
      ItemStack var5 = var1.actor.getMainHandStack();
      if (var3 >= var1.nextRanged
         && CombatArms.ranged(var5)
         && valid(var0, var1)
         && mayFireAtHuman(var0, var1, var2)
         && canReach(var1.actor, var2, CombatArms.reach(var1.actor, 0.0))) {
         var1.nextRanged = var3 + CombatArms.interval(var5);
         float var6 = var2.getHealth();
         if (CombatArms.fire(var1.actor, var2, var2x -> mayFireAtHuman(var0, var1, var2x)) && var2.getHealth() < var6) {
            var0.activity = var3;
            LiveWars.recordContact(var0.world, var0.owner, var0.enemy);
            if (var2.isDead()) {
               LiveWars.scoreCasualty(var0.world, var0.owner, var0.enemy, var2.getUuid(), false);
            }
         }
      }
   }

   private static Predicate<LivingEntity> eligibleRemote(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1, WarSkirmishes.Order var2) {
      return !valid(var0, var1)
         ? null
         : var3 -> var2.fighters
               .stream()
               .anyMatch(
                  var3x -> var3x.actor == var3
                     && !var3x.retired
                     && !var3x.casualty
                     && !QuickWarOrders.withdraws(var0.world.getServer(), var3.getUuid())
                     && valid(var2, var3x)
               )
            && LiveWars.hostile(var0.world.getServer(), var0.owner, var2.owner)
            && safe(var0.world, var0.owner, var3.getBlockPos())
            && safe(var0.world, var2.owner, var1.actor.getBlockPos())
            && warCorridor(var0.world, var0.owner, var1.actor.getBlockPos(), var3.getBlockPos());
   }

   static void actualImpact(ServerWorld var0, LivingEntity var1, Entity var2) {
      if (var2 != null) {
         Map<UUID, WarSkirmishes.Order> var3 = ORDERS.get(var0.getServer());
         if (var3 != null) {
            for (WarSkirmishes.Order var4 : var3.values()) {
               WarSkirmishes.Order var6 = (WarSkirmishes.Order)var3.get(var4.enemy);
               if (var4.world == var0
                  && var6 != null
                  && var6.world == var0
                  && LiveWars.hostile(var0.getServer(), var4.owner, var6.owner)
                  && !var4.fighters.stream().noneMatch(var1x -> var1x.actor == var2 && !var1x.retired && !var1x.casualty)) {
                  for (WarSkirmishes.Fighter var7 : var6.fighters) {
                     if (var7.actor == var1) {
                        var7.lastImpact = var4.activity = var6.activity = var0.getTime();
                        if (var4.battle != null) {
                           var4.battle.contact(var7.lastImpact);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static void score(WarSkirmishes.Order var0, WarSkirmishes.Order var1, WarSkirmishes.Fighter var2) {
      if (!var2.casualty && var2.actor.isDead()) {
         var2.casualty = true;
         var2.stop();
         var1.activity = var1.world.getTime();
         if (var1.battle != null) {
            var1.battle.casualty(var2.actor.getUuid(), var1.activity);
         }

         // Light units have already been evaluated at onDeath using their
         // pre-death equipment. Roster combatants retain their prior route.
         if (var2.actor instanceof ServerPlayerEntity) {
            LiveWars.scoreCohortCasualty(var0.world, var0.owner, var1.owner, var2.actor.getUuid(), false);
         }
      }
   }

   public static boolean mayLightStrike(LightUnitEntity var0, LivingEntity var1) {
      World var3;
      if ((var3 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var2 = (ServerWorld)var3;
         if (var1 != var0
            && var1.getWorld() == var2
            && QuickWarOrders.permitsEngagement(var2.getServer(), var0.unitId())
            && !QuickWarOrders.withdraws(var2.getServer(), var1.getUuid())) {
            Map<UUID, WarSkirmishes.Order> var4 = ORDERS.get(var2.getServer());
            if (var4 == null) {
               return false;
            }

            for (WarSkirmishes.Order var5 : var4.values()) {
               WarSkirmishes.Order var7 = (WarSkirmishes.Order)var4.get(var5.enemy);
               if (var5.world == var2
                  && var7 != null
                  && var7.world == var2
                  && var7.enemy.equals(var5.owner)
                  && LiveWars.hostile(var2.getServer(), var5.owner, var7.owner)) {
                  WarSkirmishes.Fighter var8 = var5.fighters
                     .stream()
                     .filter(var1x -> var1x.actor == var0 && !var1x.retired && !var1x.casualty)
                     .findFirst()
                     .orElse(null);
                  WarSkirmishes.Fighter var9 = var7.fighters
                     .stream()
                     .filter(var1x -> var1x.actor == var1 && !var1x.retired && !var1x.casualty)
                     .findFirst()
                     .orElse(null);
                  if (var8 != null
                     && var9 != null
                     && valid(var5, var8)
                     && valid(var7, var9)
                     && safe(var2, var5.owner, var1.getBlockPos())
                     && safe(var2, var7.owner, var0.getBlockPos())
                     && warCorridor(var2, var5.owner, var0.getBlockPos(), var1.getBlockPos())) {
                     return true;
                  }
               }
            }

            return false;
         }
      }

      return false;
   }

   private static boolean valid(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1) {
      if (!deployable(var0.world, var0.owner, var0.anchor, var1.actor)) {
         return false;
      } else {
         MinecraftServer var2 = var0.world.getServer();
         if (var1.actor instanceof LightUnitEntity var3) {
            return var1.relay == null
               ? var1.contract.equals(var3.warContract(var0.owner))
               : !var1.relay.retired
                  && !var1.relay.casualty
                  && officerRole(var0, var1.relay)
                  && var1.contract.equals(var3.warContract(var1.relay.actor.getUuid()));
         } else if (var1.actor instanceof ServerPlayerEntity var4 && var1.stamp.equals(SocietyBotsMod.ordinaryStamp(var4))) {
            try {
               Payroll.State var5 = LiveHiring.read(var2)
                  .entries()
                  .stream()
                  .filter(var1x -> var1x.agreement().bot().equals(var4.getUuid()))
                  .findFirst()
                  .orElse(null);
               return var5 != null
                  && var1.contract.equals(var5.agreement().contractId())
                  && var0.owner.equals(var5.agreement().employer())
                  && var5.signedJob() != null
                  && var5.signedJob().military();
            } catch (IOException var6) {
               return false;
            }
         } else {
            return false;
         }
      }
   }

   private static boolean officerRole(WarSkirmishes.Order var0, WarSkirmishes.Fighter var1) {
      if (var1.actor instanceof ServerPlayerEntity var2
         && var1.stamp != null
         && var1.stamp.equals(SocietyBotsMod.ordinaryStamp(var2))
         && deployable(var0.world, var0.owner, var0.anchor, var2)) {
         try {
            return LiveHiring.read(var0.world.getServer())
               .entries()
               .stream()
               .anyMatch(
                  var3x -> var2.getUuid().equals(var3x.agreement().bot())
                     && var0.owner.equals(var3x.agreement().employer())
                     && var1.contract.equals(var3x.agreement().contractId())
                     && var3x.agreement().scheme() == Employment.Scheme.WAGED
                     && var3x.signedJob() == BotOccupation.Profession.OFFICER
               );
         } catch (IOException var3) {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean military(UUID var0, BotOccupation var1) {
      return var1.profession().military() && var0.equals(var1.controller());
   }

   private static boolean available(MinecraftServer var0, UUID var1) {
      return !MilitaryWork.busy(var0, var1)
         && !ConstructionWork.busy(var0, var1)
         && !WorkAssignments.busy(var0, var1)
         && !LiveWork.busy(var0, var1)
         && !LiveRedemption.locked(var0, var1);
   }

   private static boolean deployable(ServerWorld var0, UUID var1, BlockPos var2, LivingEntity var3) {
      return var3.isAlive()
         && var3.getWorld() == var0
         && var3.getBlockPos().isWithinDistance(var2, 12.0)
         && CombatArms.weapon(var3.getMainHandStack())
         && safe(var0, var1, var3.getBlockPos());
   }

   private static boolean exhausted(WarSkirmishes.Order var0, long var1) {
      return var0.fighters.stream().filter(var0x -> var0x.casualty).count() * 5L >= var0.fighters.size() * 3
         || var0.battle != null && var0.battle.tick(var1, true) != SkirmishTracker.Result.ACTIVE;
   }

   private static boolean warCorridor(ServerWorld var0, UUID var1, BlockPos var2, BlockPos var3) {
      if (!CombatBoundary.corridor(var0, var1, var2, var3)) {
         return false;
      } else {
         int var4 = var3.getX() - var2.getX();
         int var5 = var3.getY() - var2.getY();
         int var6 = var3.getZ() - var2.getZ();
         int var7 = 2 * Math.max(Math.abs(var4), Math.max(Math.abs(var5), Math.abs(var6)));

         for (int var8 = 1; var8 < var7; var8++) {
            double var9 = (double)var8 / var7;
            if (!safe(var0, var1, var2.add((int)Math.round(var9 * var4), (int)Math.round(var9 * var5), (int)Math.round(var9 * var6)))) {
               return false;
            }
         }

         return true;
      }
   }

   private static boolean safe(ServerWorld var0, UUID var1, BlockPos var2) {
      return WorkWalk.loaded(var0, var2) && LiveWars.safeWarGround(var0, var1, var2) && CombatBoundary.safe(var0, var1, var2);
   }

   private static final class Fighter {
      final LivingEntity actor;
      final UUID contract;
      final ResidentAuthority.Stamp stamp;
      WarSkirmishes.Fighter relay;
      WorkWalk route;
      boolean casualty;
      boolean retired;
      long lastImpact = Long.MIN_VALUE;
      int approach;
      long nextRanged;

      Fighter(LivingEntity var1, UUID var2, ResidentAuthority.Stamp var3) {
         this.actor = var1;
         this.contract = var2;
         this.stamp = var3;
      }

      void stopRoute() {
         if (this.route != null) {
            this.route.stop();
            this.route = null;
         }
      }

      void stop() {
         this.stopRoute();
         LivingEntity var2 = this.actor;
         if (this.actor instanceof LightUnitEntity) {
            LightUnitEntity var1 = (LightUnitEntity)var2;
            var1.warStop();
         }
      }
   }

   private static final class Order {
      final UUID owner;
      final UUID enemy;
      final ServerWorld world;
      final BlockPos anchor;
      final List<WarSkirmishes.Fighter> fighters;
      long activity;
      long lastEnemy;
      SkirmishTracker battle;

      Order(UUID var1, UUID var2, ServerWorld var3, BlockPos var4, List<WarSkirmishes.Fighter> var5) {
         this.owner = var1;
         this.enemy = var2;
         this.world = var3;
         this.anchor = var4.toImmutable();
         this.fighters = var5;
         this.activity = this.lastEnemy = var3.getTime();
      }

      void stop() {
         this.fighters.forEach(WarSkirmishes.Fighter::stop);
      }
   }

   record Snapshot(Set<UUID> participating, Set<UUID> casualties, Set<UUID> returned, String outcome) {
   }
}
