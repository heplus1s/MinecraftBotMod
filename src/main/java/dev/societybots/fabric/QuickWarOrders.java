package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.QuickWarOrder;
import dev.societybots.core.Roster;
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
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.pathing.EntityNavigation;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.ClickEvent.Action;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Direction.Type;

public final class QuickWarOrders {
   private static final Map<MinecraftServer, Map<UUID, QuickWarOrders.Assignment>> LIVE = new WeakHashMap<>();
   private static final int RADIUS = 20;
   private static final int LIMIT = 24;

   private QuickWarOrders() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         Map<UUID, QuickWarOrders.Assignment> var1 = LIVE.remove(var0);
         if (var1 != null) {
            var1.values().forEach(QuickWarOrders.Assignment::stop);
         }
      });
      ServerTickEvents.END_SERVER_TICK.register(var0 -> tick(var0));
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      return CommandManager.literal("order").requires(var0 -> {
         Entity var2;
         if ((var2 = var0.getEntity()) instanceof ServerPlayerEntity) {
            ServerPlayerEntity var1 = (ServerPlayerEntity)var2;
            if (LiveHiring.human(var1)) {
               return true;
            }
         }

         return false;
      }).executes(var0 -> {
         buttons(var0.getSource().getPlayer());
         return 1;
      }).then(CommandManager.argument("militaryOrder", StringArgumentType.greedyString()).executes(var0 -> {
         ServerPlayerEntity var1 = var0.getSource().getPlayer();
         Optional var2 = QuickWarOrder.parse(StringArgumentType.getString(var0, "militaryOrder"));
         if (var2.isPresent()) {
            dispatch(var1, (QuickWarOrder.Intent)var2.orElseThrow());
            return 1;
         } else {
            var1.sendMessage(Text.literal("【战团】用法：/order 全军跟随、/order 射手停火，或 /order 见按钮。"), false);
            return 0;
         }
      }));
   }

   static boolean handle(ServerPlayerEntity var0, String var1) {
      Optional var2 = QuickWarOrder.parse(var1);
      if (!var2.isEmpty() && LiveHiring.human(var0)) {
         QuickWarOrder.Intent var3 = (QuickWarOrder.Intent)var2.orElseThrow();
         if (var3.target() == QuickWarOrder.Target.OFFICER && !knownOfficer(var0, var3.officer())) {
            return false;
         } else {
            dispatch(var0, var3);
            return true;
         }
      } else {
         return false;
      }
   }

   private static boolean knownOfficer(ServerPlayerEntity var0, String var1) {
      MinecraftServer var2 = var0.getServer();
      if (!var2.isOnThread()) {
         return false;
      } else {
         Roster.Bot var3 = BotLifecycle.entries(var2).stream().filter(var1x -> var1x.name().equalsIgnoreCase(var1)).findFirst().orElse(null);
         if (var3 == null) {
            return false;
         } else {
            try {
               return LiveHiring.read(var2)
                  .entries()
                  .stream()
                  .anyMatch(
                     var2x -> var3.id().equals(var2x.agreement().bot())
                        && var0.getUuid().equals(var2x.agreement().employer())
                        && var2x.agreement().scheme() == Employment.Scheme.WAGED
                        && var2x.signedJob() == BotOccupation.Profession.OFFICER
                  );
            } catch (IllegalArgumentException | IOException var4) {
               return false;
            }
         }
      }
   }

   private static void buttons(ServerPlayerEntity var0) {
      MutableText var1 = Text.literal("【战团】 ");

      for (String var2 : List.of("全军跟随", "坚守此地", "全军冲锋", "停火", "撤退")) {
         String var4 = "/botmod order " + (var2.startsWith("全军") ? "" : "全军") + var2;
         var1.append(Text.literal("[" + var2 + "]").styled(var1x -> var1x.withColor(Formatting.AQUA).withClickEvent(new ClickEvent(Action.RUN_COMMAND, var4))))
            .append(" ");
      }

      var0.sendMessage(var1, false);
   }

   private static void dispatch(ServerPlayerEntity var0, QuickWarOrder.Intent var1) {
      MinecraftServer var2 = var0.getServer();
      ServerWorld var3 = var0.getServerWorld();
      UUID var4 = var0.getUuid();
      if (var2.isOnThread() && !var0.isSpectator() && !var0.isCreative()) {
         Map<UUID, QuickWarOrders.Assignment> var5 = LIVE.computeIfAbsent(var2, var0x -> new HashMap<>());
         StaffEconomy.Snapshot var6 = StaffEconomy.read(var0);
         LinkedHashMap<UUID, QuickWarOrders.Officer> var7 = new LinkedHashMap<>();
         if (var6.ready()) {
            for (Entry var8 : var6.signed().entrySet()) {
               ServerPlayerEntity var10 = var2.getPlayerManager().getPlayer((UUID)var8.getKey());
               if (SocietyBotsMod.ordinaryStamp(var10) != null
                  && var10.getServerWorld() == var3
                  && near(var0, var10)
                  && ((StaffEconomy.SignedWorker)var8.getValue()).role().profession() == BotOccupation.Profession.OFFICER
                  && var4.equals(((StaffEconomy.SignedWorker)var8.getValue()).role().controller())
                  && (var1.target() != QuickWarOrder.Target.OFFICER || var10.getGameProfile().getName().equalsIgnoreCase(var1.officer()))) {
                  QuickWarOrders.Officer var11 = new QuickWarOrders.Officer(var10, ((StaffEconomy.SignedWorker)var8.getValue()).contract());
                  if (officerValid(var2, var4, var11)) {
                     var7.put(var10.getUuid(), var11);
                  }
               }
            }
         }

         if (var1.target() == QuickWarOrder.Target.OFFICER && var7.size() != 1) {
            var0.sendMessage(Text.literal("【战团】未找到当前附近、受雇且直属于你的该军官。"), false);
         } else {
            ArrayList<QuickWarOrders.Assignment> var19 = new ArrayList<>();

            for (QuickWarOrders.Officer var20 : var7.values()) {
               if (matches(var1.target(), var20.actor)) {
                  var19.add(change(var0, var20.actor, var20.contract, null, var1.action(), var5));
               }
            }

            List<LightUnitEntity> var21 = var3.getEntitiesByClass(
               LightUnitEntity.class,
               new Box(var0.getBlockPos()).expand(20.0),
               var2x -> near(var0, var2x) && CombatArms.weapon(var2x.getMainHandStack()) && matches(var1.target(), var2x)
            );
            var21.sort(Comparator.comparing(Entity::getUuid));
            int var23 = 0;
            int var24 = 0;
            HashSet var12 = new HashSet();

            for (LightUnitEntity var13 : var21) {
               if (var19.size() >= 24) {
                  break;
               }

               if (var1.target() != QuickWarOrder.Target.OFFICER) {
                  UUID var15 = var13.warContract(var4);
                  if (var15 != null && QuickWarOrder.dispatch(var4, var4, var4, null, false)) {
                     var19.add(change(var0, var13, var15, null, var1.action(), var5));
                     var23++;
                     continue;
                  }
               }

               for (QuickWarOrders.Officer var27 : var7.values()) {
                  UUID var17 = var27.actor.getUuid();
                  boolean managed=ManagedEmployees.directsLight(var0,var17,var13.unitId());
                  UUID var18 = var13.warContract(managed?var4:var17);
                  if (var18 != null && near(var27.actor, var13) && officerValid(var2, var4, var27)
                        && (managed || QuickWarOrder.dispatch(var17, var4, var17, var17, true))) {
                     var19.add(change(var0, var13, var18, var27, var1.action(), var5));
                     var24++;
                     var12.add(var17);
                     break;
                  }
               }
            }

            int var25 = var19.size() - var23 - var24;

            for (QuickWarOrders.Assignment var26 : var19) {
               QuickWarOrders.Assignment var29 = (QuickWarOrders.Assignment)var5.get(var26.actor);
               if (var29 == null || var29.owner.equals(var4) || !valid(var2, var29)) {
                  if (var29 != null) {
                     var29.stop();
                  }

                  var5.put(var26.actor, var26);
                  if (var26.entity instanceof ServerPlayerEntity bot) IndependentAutonomy.playerOrder(bot);
                  if (var1.action() == QuickWarOrder.Action.WITHDRAW && valid(var2, var26)) {
                     WarSkirmishes.leaveForQuickOrder(var2, var26.actor);
                  }

                  if (var1.action() == QuickWarOrder.Action.CHARGE
                     && var26.relay != null
                     && var26.entity instanceof LightUnitEntity var30
                     && valid(var2, var26)) {
                     WarSkirmishes.relayFromQuickOrder(var0, var26.relay.actor, var30);
                  }

                  if (var26.entity instanceof ServerPlayerEntity && !WarSkirmishes.engaged(var2, var26.actor)) {
                     ResidentBreaks.interrupt(var2, var26.actor);
                  }
               }
            }

            var0.sendMessage(
               Text.literal("【战团】" + label(var1.action()) + "：直属守卫 " + var23 + "，军官 " + var25 + "，另由 " + var12.size() + " 名军官转达 " + var24 + " 名下属。"), false
            );
         }
      } else {
         var0.sendMessage(Text.literal("【战团】当前身份不可发军令。"), false);
      }
   }

   private static QuickWarOrders.Assignment change(
      ServerPlayerEntity var0, LivingEntity var1, UUID var2, QuickWarOrders.Officer var3, QuickWarOrder.Action var4, Map<UUID, QuickWarOrders.Assignment> var5
   ) {
      QuickWarOrders.Assignment var6 = (QuickWarOrders.Assignment)var5.get(var1.getUuid());
      boolean var7 = var6 != null && var6.owner.equals(var0.getUuid()) && var6.contract.equals(var2);
      if (var4 == QuickWarOrder.Action.CEASEFIRE && var7) {
         return new QuickWarOrders.Assignment(var0, var1, var2, var3, var6.hold, var6.state.apply(var4));
      } else {
         QuickWarOrder.State var8 = var7 ? var6.state : QuickWarOrder.State.DEFAULT;
         ServerPlayerEntity var9 = var3 == null ? var0 : var3.actor;
         return new QuickWarOrders.Assignment(var0, var1, var2, var3, var9.getBlockPos(), var8.apply(var4));
      }
   }

   private static String label(QuickWarOrder.Action var0) {
      return switch (var0) {
         case FOLLOW -> "跟随";
         case HOLD -> "坚守";
         case CHARGE -> "冲锋";
         case CEASEFIRE -> "停火";
         case WITHDRAW -> "撤退";
      };
   }

   private static boolean matches(QuickWarOrder.Target var0, LivingEntity var1) {
      boolean var2 = CombatArms.ranged(var1.getMainHandStack());
      return var0 != QuickWarOrder.Target.RANGED && var0 != QuickWarOrder.Target.MELEE
         || CombatArms.weapon(var1.getMainHandStack()) && var2 == (var0 == QuickWarOrder.Target.RANGED);
   }

   private static QuickWarOrders.Assignment active(MinecraftServer var0, UUID var1) {
      Map<UUID, QuickWarOrders.Assignment> var2 = LIVE.get(var0);
      return var2 == null ? null : (QuickWarOrders.Assignment)var2.get(var1);
   }

   private static boolean restrictingInteractions(QuickWarOrders.Assignment var0) {
      return var0 != null && (var0.state.posture() != QuickWarOrder.Action.WITHDRAW || !var0.withdrawalDone);
   }

   static boolean hasOrder(MinecraftServer var0, UUID var1) {
      return restrictingInteractions(active(var0, var1));
   }

   static boolean ownsInteractions(ServerPlayerInteractionManager var0) {
      for (Map<UUID, QuickWarOrders.Assignment> var1 : LIVE.values()) {
         for (QuickWarOrders.Assignment var3 : var1.values()) {
            if (restrictingInteractions(var3) && var3.entity instanceof ServerPlayerEntity var5 && var5.interactionManager == var0) {
               return true;
            }
         }
      }

      return false;
   }

   public static boolean fireAllowed(MinecraftServer var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0, var1);
      return var2 == null || var2.state.fire() && positionAllows(var2);
   }

   public static boolean permitsEngagement(MinecraftServer var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0, var1);
      return var2 == null || var2.state.attacks() && positionAllows(var2);
   }

   public static boolean chasingAllowed(MinecraftServer var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0, var1);
      return var2 == null || var2.state.advances() && !var2.state.ceasefire();
   }

   private static boolean positionAllows(QuickWarOrders.Assignment var0) {
      return var0.state.posture() != QuickWarOrder.Action.HOLD || var0.entity.getBlockPos().isWithinDistance(var0.hold, 2.0);
   }

   public static boolean withdraws(MinecraftServer var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0, var1);
      return var2 != null && var2.state.posture() == QuickWarOrder.Action.WITHDRAW;
   }

   public static boolean ownsMovement(MinecraftServer var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0, var1);
      return var2 != null
         && (
            var2.state.posture() == QuickWarOrder.Action.FOLLOW
               || var2.state.posture() == QuickWarOrder.Action.HOLD
               || var2.state.posture() == QuickWarOrder.Action.WITHDRAW && !var2.withdrawalDone
         );
   }

   private static boolean officerValid(MinecraftServer var0, UUID var1, QuickWarOrders.Officer var2) {
      if (SocietyBotsMod.ordinaryStamp(var2.actor) == null) {
         return false;
      } else {
         try {
            return LiveHiring.read(var0)
               .entries()
               .stream()
               .anyMatch(
                  var2x -> var2.actor.getUuid().equals(var2x.agreement().bot())
                     && var2.contract.equals(var2x.agreement().contractId())
                     && var1.equals(var2x.agreement().employer())
                     && var2x.agreement().scheme() == Employment.Scheme.WAGED
                     && var2x.signedJob() == BotOccupation.Profession.OFFICER
               );
         } catch (IllegalArgumentException | IOException var3) {
            return false;
         }
      }
   }

   public static boolean controlsLight(ServerWorld var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0.getServer(), var1);
      return var2 != null && var2.world == var0 && (var2.state.posture() != QuickWarOrder.Action.WITHDRAW || !var2.withdrawalDone);
   }

   public static boolean lightsHavePath(ServerWorld var0, UUID var1) {
      QuickWarOrders.Assignment var2 = active(var0.getServer(), var1);
      if (var2 != null && var2.world == var0 && var2.lightPath != null) {
         int var3 = var2.lightPath.getCurrentNodeIndex();
         return var2.entity instanceof LightUnitEntity var4
            && var4.getNavigation().getCurrentPath() == var2.lightPath
            && var3 < var2.lightPath.getLength()
            && safe(var2, var2.entity.getBlockPos())
            && safe(var2, var2.lightPath.getNodePos(var3));
      } else {
         return false;
      }
   }

   private static boolean valid(MinecraftServer var0, QuickWarOrders.Assignment var1) {
      if (!var1.entity.isAlive() || var1.entity.getWorld() != var1.world || var1.world.getEntity(var1.actor) != var1.entity) {
         return false;
      } else if (var1.entity instanceof ServerPlayerEntity var2) {
         return officerValid(var0, var1.owner, new QuickWarOrders.Officer(var2, var1.contract));
      } else if (var1.entity instanceof LightUnitEntity var3) {
         return var1.relay == null
            ? var1.contract.equals(var3.warContract(var1.owner))
            : var1.relay.actor.getWorld() == var1.world
               && officerValid(var0, var1.owner, var1.relay)
               && (var1.contract.equals(var3.warContract(var1.relay.actor.getUuid()))
                  || managedLightContract(var0,var1,var3));
      } else {
         return false;
      }
   }

   private static boolean managedLightContract(MinecraftServer server,Assignment assignment,LightUnitEntity light) {
      var owner=server.getPlayerManager().getPlayer(assignment.owner);
      return LiveHiring.human(owner) && ManagedEmployees.directsLight(owner,assignment.relay.actor.getUuid(),light.unitId())
         && assignment.contract.equals(light.warContract(assignment.owner));
   }

   private static void tick(MinecraftServer var0) {
      Map<UUID, QuickWarOrders.Assignment> var1 = LIVE.get(var0);
      if (var1 != null && !var1.isEmpty()) {
         Iterator var2 = var1.values().iterator();

         while (var2.hasNext()) {
            QuickWarOrders.Assignment var3 = (QuickWarOrders.Assignment)var2.next();
            ServerPlayerEntity var4 = var0.getPlayerManager().getPlayer(var3.owner);
            if (LiveHiring.human(var4)
               && !var4.isCreative()
               && !var4.isSpectator()
               && var4.getServerWorld() == var3.world
               && valid(var0, var3)
               && near(var4, var3.entity)) {
               if (!(var3.entity instanceof ServerPlayerEntity var5 && (ResidentSurvival.mustSuspend(var5) || ResidentSurvival.busy(var0, var3.actor)))) {
                  if (!var3.state.attacks() || WarSkirmishes.engaged(var0, var3.actor) || !fieldDefense(var3)) {
                     if (!ownsMovement(var0, var3.actor)) {
                        var3.stop();
                     } else {
                        ServerPlayerEntity var6 = var3.relay == null ? var4 : var3.relay.actor;
                        if (!near(var6, var3.entity)) {
                           var3.stop();
                        } else {
                           BlockPos var7 = var3.state.posture() == QuickWarOrder.Action.HOLD ? var3.hold : var6.getBlockPos();
                           if (var3.state.posture() == QuickWarOrder.Action.WITHDRAW
                              && (
                                 var3.entity.getBlockPos().isWithinDistance(var7, 2.0)
                                    || var3.world.getTime() - var3.createdAt >= 120L
                                    || !safe(var3, var3.entity.getBlockPos())
                                    || !safe(var3, var7)
                              )) {
                              var3.withdrawalDone = true;
                              var3.stop();
                           } else if (safe(var3, var3.entity.getBlockPos()) && safe(var3, var7)) {
                              walk(var3, var7);
                           } else {
                              var3.stop();
                           }
                        }
                     }
                  }
               } else {
                  var3.stop();
               }
            } else {
               var3.stop();
               var2.remove();
            }
         }
      }
   }

   private static boolean fieldDefense(QuickWarOrders.Assignment var0) {
      MinecraftServer var1 = var0.world.getServer();
      if (!(var0.entity instanceof ServerPlayerEntity)
         || !ConstructionWork.busy(var1, var0.actor)
            && !WorkAssignments.busy(var1, var0.actor)
            && !LiveWork.busy(var1, var0.actor)
            && !LiveRedemption.locked(var1, var0.actor)) {
         boolean var2 = var0.state.advances() && !var0.state.ceasefire();
         if (!positionAllows(var0)) {
            return false;
         } else {
            ItemStack var3 = var0.entity.getMainHandStack();
            if (!CombatArms.weapon(var3)) {
               return false;
            } else {
               boolean var4 = CombatArms.ranged(var3);
               if (var4 && !var0.state.fire()) {
                  return false;
               } else {
                  double var5 = CombatArms.reach(var0.entity, var0.entity instanceof LightUnitEntity ? 4 : 8);
                  long var7 = var0.world.getTime();
                  if (var7 >= var0.nextScan) {
                     var0.nextScan = var7 + 6L;
                     var0.foe = var0.world
                        .getEntitiesByClass(
                           HostileEntity.class,
                           new Box(var0.entity.getBlockPos()).expand(var2 ? 12.0 : Math.sqrt(var5)),
                           var4x -> CombatBoundary.hostileMob(var4x) && (var2 || var0.entity.squaredDistanceTo(var4x) <= var5 && var0.entity.canSee(var4x))
                        )
                        .stream()
                        .sorted(Comparator.<HostileEntity>comparingDouble(var0.entity::squaredDistanceTo).thenComparing(Entity::getUuid))
                        .limit(8L)
                        .filter(var1x -> mobTarget(var0, var1x))
                        .findFirst()
                        .orElse(null);
                  }

                  HostileEntity var10 = var0.foe;
                  if (var10 != null && mobTarget(var0, var10)) {
                     if (var0.entity.squaredDistanceTo(var10) <= var5 && var0.entity.canSee(var10)) {
                        var0.stop();
                        if (var7 >= var0.nextHit && CombatArms.ready(var0.entity, var3)) {
                           boolean var11;
                           if (var4) {
                              var11 = CombatArms.fire(var0.entity, var10, var1x -> mobTarget(var0, var1x));
                           } else {
                              if (var0.entity instanceof ServerPlayerEntity var12) {
                                 if (var12.getAttackCooldownProgress(0.0F) < 0.92F) {
                                    return true;
                                 }

                                 var12.resetLastAttackedTicks();
                              }

                              float var13 = var0.entity instanceof ServerPlayerEntity
                                 ? (float)var0.entity.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE)
                                 : 4.0F;
                              var11 = CombatArms.meleeHit(var0.entity, var10, var13);
                           }

                           var0.nextHit = var7 + (var11 ? CombatArms.interval(var3) : 10);
                        }
                     } else if (var2) {
                        walk(var0, var10.getBlockPos());
                     }

                     return true;
                  } else {
                     var0.foe = null;
                     return false;
                  }
               }
            }
         }
      } else {
         return false;
      }
   }

   private static boolean mobTarget(QuickWarOrders.Assignment var0, LivingEntity var1) {
      if (CombatBoundary.hostileMob(var1)
         && var1.isAlive()
         && var1.getWorld() == var0.world
         && safe(var0, var0.entity.getBlockPos())
         && safe(var0, var1.getBlockPos())
         && CombatBoundary.corridor(var0.world, var0.owner, var0.entity.getBlockPos(), var1.getBlockPos())) {
         BlockPos var2 = var0.entity.getBlockPos();
         BlockPos var3 = var1.getBlockPos();
         int var4 = var3.getX() - var2.getX();
         int var5 = var3.getY() - var2.getY();
         int var6 = var3.getZ() - var2.getZ();
         int var7 = 2 * Math.max(Math.abs(var4), Math.max(Math.abs(var5), Math.abs(var6)));

         for (int var8 = 1; var8 < var7; var8++) {
            double var9 = (double)var8 / var7;
            if (!safe(var0, var2.add((int)Math.round(var4 * var9), (int)Math.round(var5 * var9), (int)Math.round(var6 * var9)))) {
               return false;
            }
         }

         return true;
      } else {
         return false;
      }
   }

   private static void walk(QuickWarOrders.Assignment var0, BlockPos var1) {
      if (var0.entity.getBlockPos().isWithinDistance(var1, 2.0)) {
         var0.stop();
      } else {
         if (var0.goal != null && !var0.goal.isWithinDistance(var1, 2.0)) {
            var0.stop();
         }

         if (var0.walk != null) {
            if (var0.walk.tick() == WorkWalk.Result.MOVING) {
               return;
            }

            var0.stop();
         }

         if (var0.lightPath != null) {
            if (!var0.lightPath.isFinished()
               && var0.lightPath.getCurrentNodeIndex() < var0.lightPath.getLength()
               && safe(var0, var0.lightPath.getNodePos(var0.lightPath.getCurrentNodeIndex()))) {
               return;
            }

            var0.stop();
         }

         if (var0.world.getTime() % 10L == Math.floorMod(var0.actor.hashCode(), 10)) {
            for (Direction var2 : Type.HORIZONTAL) {
               BlockPos var4 = var1.offset(var2);
               if (safe(var0, var4) && CombatBoundary.corridor(var0.world, var0.owner, var0.entity.getBlockPos(), var4)) {
                  if (var0.entity instanceof ServerPlayerEntity var5) {
                     if (ConstructionWork.busy(var0.world.getServer(), var0.actor)
                        || WorkAssignments.busy(var0.world.getServer(), var0.actor)
                        || LiveWork.busy(var0.world.getServer(), var0.actor)
                        || LiveRedemption.locked(var0.world.getServer(), var0.actor)) {
                        return;
                     }

                     Entity var13;
                     HorseEntity var10000;
                     if ((var13 = var5.getVehicle()) instanceof HorseEntity) {
                        HorseEntity var12 = (HorseEntity)var13;
                        var10000 = var12;
                     } else {
                        var10000 = null;
                     }

                     HorseEntity var11 = var10000;
                     var0.walk = WorkWalk.combatPoint(var5, var11, var4, var0.owner, var1x -> safe(var0, var1x)).orElse(null);
                     if (var0.walk != null) {
                        var0.goal = var1;
                        return;
                     }
                  } else if (var0.entity instanceof LightUnitEntity var6) {
                     EntityNavigation var7 = var6.getNavigation();
                     Path var8 = var7.findPathTo(var4, 0);
                     if (var8 != null && var8.reachesTarget() && var8.getLength() <= 24) {
                        boolean var9 = true;
                        int var10 = 0;

                        while (true) {
                           if (var10 < var8.getLength()) {
                              if (safe(var0, var8.getNodePos(var10))) {
                                 var10++;
                                 continue;
                              }

                              var9 = false;
                           }

                           if (var9 && var7.startMovingAlong(var8, 0.8)) {
                              var0.goal = var1;
                              var0.lightPath = var8;
                              return;
                           }
                           break;
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean near(LivingEntity var0, LivingEntity var1) {
      return var0.getWorld() == var1.getWorld() && var0.squaredDistanceTo(var1) <= 400.0;
   }

   private static boolean safe(QuickWarOrders.Assignment var0, BlockPos var1) {
      return WorkWalk.loaded(var0.world, var1) && LiveWars.safeWarGround(var0.world, var0.owner, var1) && CombatBoundary.safe(var0.world, var0.owner, var1);
   }

   private static final class Assignment {
      final UUID owner;
      final UUID actor;
      final UUID contract;
      final QuickWarOrders.Officer relay;
      final LivingEntity entity;
      final ServerWorld world;
      final BlockPos hold;
      final QuickWarOrder.State state;
      final long createdAt;
      WorkWalk walk;
      Path lightPath;
      BlockPos goal;
      long nextHit;
      long nextScan;
      HostileEntity foe;
      boolean withdrawalDone;

      Assignment(ServerPlayerEntity var1, LivingEntity var2, UUID var3, QuickWarOrders.Officer var4, BlockPos var5, QuickWarOrder.State var6) {
         this.owner = var1.getUuid();
         this.actor = var2.getUuid();
         this.entity = var2;
         this.contract = var3;
         this.relay = var4;
         this.world = var1.getServerWorld();
         this.createdAt = this.world.getTime();
         this.hold = var5.toImmutable();
         this.state = var6;
      }

      void stop() {
         if (this.walk != null) {
            this.walk.stop();
            this.walk = null;
         }

         if (this.lightPath != null) {
            LivingEntity var2 = this.entity;
            if (this.entity instanceof LightUnitEntity) {
               LightUnitEntity var1 = (LightUnitEntity)var2;
               if (var1.getNavigation().getCurrentPath() == this.lightPath) {
                  var1.getNavigation().stop();
               }
            }
         }

         this.lightPath = null;
         this.goal = null;
      }
   }

   private record Officer(ServerPlayerEntity actor, UUID contract) {
   }
}
