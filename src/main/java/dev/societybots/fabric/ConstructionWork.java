package dev.societybots.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.ResidentAuthority;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

final class ConstructionWork {
   private static final Map<String, Item> BASIC = Map.of(
      "stone",
      Items.STONE,
      "cobblestone",
      Items.COBBLESTONE,
      "stone_bricks",
      Items.STONE_BRICKS,
      "bricks",
      Items.BRICKS,
      "oak_planks",
      Items.OAK_PLANKS,
      "spruce_planks",
      Items.SPRUCE_PLANKS,
      "glass",
      Items.GLASS
   );
   private static final Map<MinecraftServer, Map<UUID, ConstructionWork.Build>> ACTIVE = new WeakHashMap<>();

   private ConstructionWork() {
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      return CommandManager.literal("place")
         .then(
            CommandManager.literal("cancel")
               .then(
                  CommandManager.argument("worker", StringArgumentType.word())
                     .executes(var0 -> cancel(var0.getSource(), StringArgumentType.getString(var0, "worker")))
               )
         )
         .then(
            CommandManager.argument("bot", StringArgumentType.word())
               .then(
                  CommandManager.argument("block", StringArgumentType.word())
                     .suggests((var0, var1) -> {
                        BASIC.keySet().stream().sorted().forEach(var1::suggest);
                        return var1.buildFuture();
                     })
                     .executes(var0 -> start(var0.getSource(), StringArgumentType.getString(var0, "bot"), StringArgumentType.getString(var0, "block"), 0, 0))
                     .then(
                        CommandManager.literal("floor")
                           .then(
                              CommandManager.argument("width", IntegerArgumentType.integer(1, 4))
                                 .then(
                                    CommandManager.argument("depth", IntegerArgumentType.integer(1, 4))
                                       .executes(
                                          var0 -> start(
                                             var0.getSource(),
                                             StringArgumentType.getString(var0, "bot"),
                                             StringArgumentType.getString(var0, "block"),
                                             IntegerArgumentType.getInteger(var0, "width"),
                                             IntegerArgumentType.getInteger(var0, "depth")
                                          )
                                       )
                                 )
                           )
                     )
               )
         );
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         ConstructionChatOrders.clear(var0);
         Map<UUID, ConstructionWork.Build> var1 = ACTIVE.remove(var0);
         if (var1 != null) {
            var1.values().forEach(ConstructionWork::stop);
         }
      });
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         Map<UUID, ConstructionWork.Build> var1 = ACTIVE.get(var0);
         if (var1 != null) {
            Iterator var2 = var1.values().iterator();

            while (var2.hasNext()) {
               ConstructionWork.Build var3 = (ConstructionWork.Build)var2.next();
               if (!tick(var3)) {
                  stop(var3);
                  var2.remove();
               }
            }
         }
      });
   }

   static boolean busy(MinecraftServer var0, UUID var1) {
      Map<UUID, ConstructionWork.Build> var2 = ACTIVE.get(var0);
      return var2 != null && var2.containsKey(var1);
   }

   static List<String> summaries(ServerPlayerEntity var0) {
      if (!LiveHiring.human(var0)) {
         return List.of();
      } else {
         Map<UUID, ConstructionWork.Build> var1 = ACTIVE.get(var0.getServer());
         return var1 == null
            ? List.of()
            : var1.values()
               .stream()
               .filter(var1x -> var1x.owner == var0 && !var1x.done && var1x.cursor < var1x.cells.size())
               .sorted(Comparator.comparing(var0x -> var0x.bot.getGameProfile().getName(), String.CASE_INSENSITIVE_ORDER))
               .limit(32L)
               .map(
                  var0x -> (var0x.code == null ? "" : "[" + var0x.code + "] ")
                     + var0x.bot.getGameProfile().getName()
                     + " · "
                     + (var0x.project ? "铺地板" : "放置")
                     + " · "
                     + var0x.cursor
                     + "/"
                     + var0x.cells.size()
                     + " · "
                     + (var0x.resting ? "休息暂停" : (var0x.walk != null ? "前往下一格" : (var0x.asked ? "等待动作模型" : "准备下一格")))
               )
               .toList();
      }
   }

   private static int cancel(ServerCommandSource var0, String var1) {
      ServerPlayerEntity var2 = var0.getPlayer();
      if (!LiveHiring.human(var2)) {
         return 0;
      } else {
         ServerPlayerEntity var3 = var0.getServer().getPlayerManager().getPlayer(var1);
         Map<UUID, ConstructionWork.Build> var4 = ACTIVE.get(var0.getServer());
         ConstructionWork.Build var5 = var4 != null && var3 != null ? (ConstructionWork.Build)var4.get(var3.getUuid()) : null;
         if (var5 != null && var5.owner == var2 && !var5.done) {
            finish(var5, "已取消，保留实际已放置的方块。");
            return 1;
         } else {
            return say(var2, "没有属于你的执行中放置任务。");
         }
      }
   }

   static boolean stopEmployee(ServerPlayerEntity owner, UUID id) {
      var live = ACTIVE.get(owner.getServer()); var build = live == null ? null : live.get(id);
      if (build == null || build.owner != owner || build.done) return false;
      finish(build, "已取消，保留实际已放置的方块。"); return true;
   }

   static boolean cancel(ServerPlayerEntity var0, String var1) {
      Map<UUID, ConstructionWork.Build> var2 = ACTIVE.get(var0.getServer());
      if (var2 == null) {
         return false;
      } else {
         ConstructionWork.Build var3 = var2.values()
            .stream()
            .filter(var2x -> !var2x.done && var2x.owner == var0 && var1.equals(var2x.code))
            .findFirst()
            .orElse(null);
         if (var3 == null) {
            return false;
         } else {
            finish(var3, "已取消，保留实际已放置的方块。");
            return true;
         }
      }
   }

   static UUID draftContract(ServerPlayerEntity var0, ServerPlayerEntity var1) {
      StaffEconomy.SignedWorker var2 = staff(var0, var1);
      return var2 == null ? null : var2.contract();
   }

   static UUID foremanContract(ServerPlayerEntity var0, ServerPlayerEntity var1) {
      if (SocietyBotsMod.isRegisteredOrdinary(var1) && var0.getServerWorld() == var1.getServerWorld()) {
         StaffEconomy.SignedWorker var2 = staff(var0, var1);
         return var2 != null && var2.role().profession() == BotOccupation.Profession.BUILDER ? var2.contract() : null;
      } else {
         return null;
      }
   }

   static boolean availableMaterial(String var0) {
      return BASIC.containsKey(var0);
   }

   private static int start(ServerCommandSource var0, String var1, String var2, int var3, int var4) {
      ServerPlayerEntity var5 = var0.getPlayer();
      if (!LiveHiring.human(var5)) {
         return 0;
      } else {
         ServerWorld var6 = var5.getServerWorld();
         HitResult var8;
         if ((var8 = var5.raycast(5.0, 1.0F, false)) instanceof BlockHitResult) {
            BlockHitResult var7 = (BlockHitResult)var8;
            if (var7.getType() == Type.BLOCK && WorkWalk.loaded(var6, var7.getBlockPos())) {
               ServerPlayerEntity var9 = var0.getServer().getPlayerManager().getPlayer(var1);
               return start(var5, var9, var2, var3, var4, var5.getHorizontalFacing(), var7, null, null, null);
            }
         }

         return say(var5, "请瞄准已加载的支撑方块。");
      }
   }

   static int startFloor(
      ServerPlayerEntity var0, UUID var1, String var2, int var3, int var4, Direction var5, BlockPos var6, WorkSites.Pin var7, String var8, UUID var9
   ) {
      if (!LiveHiring.human(var0)) {
         return 0;
      } else if (!WorkWalk.loaded(var0.getServerWorld(), var6)) {
         return say(var0, "起点方块未加载，未派工。");
      } else {
         BlockHitResult var10 = new BlockHitResult(Vec3d.ofCenter(var6).add(0.0, 0.5, 0.0), Direction.UP, var6, false);
         ServerPlayerEntity var11 = var0.getServer().getPlayerManager().getPlayer(var1);
         return start(var0, var11, var2, var3, var4, var5, var10, var7, var8, var9);
      }
   }

   private static int start(
      ServerPlayerEntity var0,
      ServerPlayerEntity var1,
      String var2,
      int var3,
      int var4,
      Direction var5,
      BlockHitResult var6,
      WorkSites.Pin var7,
      String var8,
      UUID var9
   ) {
      MinecraftServer var10 = var0.getServer();
      ResidentAuthority.Stamp var11 = SocietyBotsMod.ordinaryStamp(var1);
      Item var12 = BASIC.get(var2);
      if (var11 != null && var12 != null && var1.getServerWorld() == var0.getServerWorld()) {
         StaffEconomy.SignedWorker var13 = staff(var0, var1);
         if (var13 != null && (var9 == null || var9.equals(var13.contract()))) {
            if (var3 == 0 || var3 >= 1 && var3 <= 4 && var4 >= 1 && var4 <= 4 && !var5.getAxis().isVertical()) {
               UUID var14 = var1.getUuid();
               ProfessionActions.yieldRoutine(var0, var14);
               if (!busy(var10, var14)
                  && !WorkAssignments.busy(var10, var14)
                  && !MilitaryWork.busy(var10, var14)
                  && !LiveWork.busy(var10, var14)
                  && !LiveBuyout.locked(var10, var14)
                  && !LiveRedemption.locked(var10, var14)) {
                  ServerWorld var15 = var1.getServerWorld();
                  ArrayList<ConstructionWork.Cell> var16 = new ArrayList<>();
                  if (var3 == 0) {
                     var16.add(ConstructionWork.Cell.at(var15, var6));
                  } else {
                     if (var6.getSide() != Direction.UP) {
                        return say(var0, "地面方案须瞄准起点方块顶面；向你面朝的方向铺深，向右铺宽。");
                     }

                     Direction var17 = var5.rotateYClockwise();

                     for (int var18 = 0; var18 < var4; var18++) {
                        for (int var19 = 0; var19 < var3; var19++) {
                           int var20 = var18 % 2 == 0 ? var19 : var3 - 1 - var19;
                           BlockPos var21 = var6.getBlockPos().offset(var5, var18).offset(var17, var20);
                           if (var7 != null && (!var7.in(var15) || !var7.covers(var21.up()))) {
                              return say(var0, "方案超出登记工区，未派工。");
                           }

                           if (!WorkWalk.loaded(var15, var21) || !WorkWalk.loaded(var15, var21.up())) {
                              return say(var0, "方案跨越未加载或不可用的方块，未派工。");
                           }

                           BlockHitResult var22 = new BlockHitResult(Vec3d.ofCenter(var21).add(0.0, 0.5, 0.0), Direction.UP, var21, false);
                           var16.add(ConstructionWork.Cell.at(var15, var22));
                        }
                     }
                  }

                  if (var3 != 0) {
                     BlockPos var23 = var1.getBlockPos();
                     BlockPos var25 = var6.getBlockPos();
                     Direction var27 = var5.rotateYClockwise();
                     var16.sort(
                        Comparator.<ConstructionWork.Cell>comparingInt(var5x -> edgeDepth(var5x.output(), var25, var5, var27, var3, var4))
                           .reversed()
                           .thenComparing(Comparator.<ConstructionWork.Cell>comparingDouble(var1x -> var23.getSquaredDistance(var1x.output())).reversed())
                     );
                  }

                  ConstructionWork.Build var24 = new ConstructionWork.Build(
                     var0, var1, var11, var16, var12, var13.role().contract() == Employment.Scheme.WAGED, var3 != 0, var8, var13.contract()
                  );
                  if (!var16.stream().anyMatch(var1x -> !allowed(var24, var1x)) && stock(var24) >= var16.size()) {
                     Map<UUID, ConstructionWork.Build> var26 = ACTIVE.computeIfAbsent(var10, var0x -> new HashMap<>());
                     HashSet<BlockPos> var28 = new HashSet<>();
                     var16.forEach(var1x -> var28.add(var1x.output()));
                     if (var26.values()
                        .stream()
                        .anyMatch(
                           var2x -> !var2x.done
                              && var2x.world == var15
                              && var2x.cells.subList(var2x.cursor, var2x.cells.size()).stream().anyMatch(var1xx -> var28.contains(var1xx.output()))
                        )) {
                        return say(var0, "方案和另一份正在执行的放置任务重叠，未派工。");
                     } else {
                        ResidentBreaks.interrupt(var10, var14);
                        IndependentAutonomy.playerOrder(var1);
                        var26.put(var14, var24);
                        var0.sendMessage(
                           Text.literal(
                              "【放置】已指定起点 "
                                 + var6.getBlockPos().offset(var6.getSide()).toShortString()
                                 + "，共 "
                                 + var16.size()
                                 + " 格，等待 Bot 决策。"
                                 + (var8 == null ? "" : " 编号 " + var8 + "。")
                           ),
                           false
                        );
                        return 1;
                     }
                  } else {
                     return say(var0, "至少一格支撑、权限、空位不可用，或 Bot 背包材料不足；未派工。");
                  }
               } else {
                  return say(var0, "该 Bot 正在执行其他任务。");
               }
            } else {
               return say(var0, "铺设地面的宽、深各 1–4 格。");
            }
         } else {
            return say(var0, "需要有权接受民用派工的直属 Bot；如已换合同，请重新下单。");
         }
      } else {
         return say(var0, "需要同维度的直属工人，以及支持的普通方块。");
      }
   }

   private static int edgeDepth(BlockPos var0, BlockPos var1, Direction var2, Direction var3, int var4, int var5) {
      int var6 = var0.getX() - var1.getX();
      int var7 = var0.getZ() - var1.getZ();
      int var8 = var6 * var2.getOffsetX() + var7 * var2.getOffsetZ();
      int var9 = var6 * var3.getOffsetX() + var7 * var3.getOffsetZ();
      return Math.min(Math.min(var8, var5 - 1 - var8), Math.min(var9, var4 - 1 - var9));
   }

   private static boolean offShift(ConstructionWork.Build var0) {
      return var0.project && var0.waged && Math.floorMod(var0.world.getTimeOfDay(), 24000L) >= 13000L;
   }

   private static boolean tick(ConstructionWork.Build var0) {
      if (var0.done) {
         return false;
      } else {
         long var1 = var0.world.getTime();
         if (var1 < var0.expires && connected(var0)) {
            boolean var3 = AdvancedPriorities.survival(var0.bot) || ResidentSurvival.busy(var0.world.getServer(), var0.bot.getUuid());
            if (!var3 && !offShift(var0)) {
               if (var0.resting) {
                  var0.resting = false;
                  ResidentBreaks.interrupt(var0.world.getServer(), var0.bot.getUuid());
               }

               if (var0.cursor >= var0.cells.size()) {
                  if (!authorized(var0)) { finish(var0, "人员权限已变化，未报告完成。"); return false; }
                  ProfessionTrace.step(var0.bot, dev.societybots.core.BotOccupation.Profession.BUILDER, "VERIFY");
                  boolean verified = var0.cells.stream().allMatch(cell -> WorkWalk.loaded(var0.world, cell.output())
                        && var0.world.getBlockState(cell.output()).isOf(((BlockItem)var0.material).getBlock()));
                  finish(var0, verified ? "放置完成，已复核全部方块。" : "复核失败：已放置方块发生变化。");
                  return false;
               }
               ConstructionWork.Cell var4 = var0.cell();
               if (!allowed(var0, var4)) {
                  finish(var0, "权限、支撑方块或目标位置变化，已停止。");
                  return false;
               } else {
                  if (var0.walk != null) {
                     WorkWalk.Result var5 = var0.walk.tick();
                     if (var5 == WorkWalk.Result.MOVING) {
                        return true;
                     }

                     var0.walk.stop();
                     var0.walk = null;
                     if (var5 == WorkWalk.Result.BLOCKED) {
                        finish(var0, "找不到可走的短路。");
                        return false;
                     }
                  }

                  if (!var0.asked && var1 >= var0.next) {
                     boolean var9 = visibleFace(var0, var4) != null;
                     if (!var9 && var0.offeredMotion) {
                        finish(var0, "已走到附近，但仍看不到指定的放置面。");
                        return false;
                     } else if (slot(var0) < 0) {
                        finish(var0, "Bot 没有剩余所需方块。");
                        return false;
                     } else if (!authorized(var0)) {
                        finish(var0, "人员权限已变化。");
                        return false;
                     } else {
                        Map var6 = var9 ? Map.of("place", "用自己携带的这一种方块，放在玩家已确认的面") : Map.of("approach", "走到所指定的支撑方块附近");
                        long var7 = ++var0.revision;
                        if (SocietyBotsMod.requestConfirmedWorkStep(
                           var0.bot.getUuid(),
                           var7,
                           "实际已放置 "
                              + var0.cursor
                              + "/"
                              + var0.cells.size()
                              + " 格；下一格 "
                              + var4.output().toShortString()
                              + "；材料 "
                              + var0.material.getTranslationKey(),
                           var6,
                           var4x -> var0.world.getServer().execute(() -> {
                              if (!var0.done && var0.asked && var0.revision == var7 && var0.cell() == var4) {
                                 var0.asked = false;
                                 if (!connected(var0) || !allowed(var0, var4) || !authorized(var0)) {
                                    finish(var0, "权限已变化。");
                                 } else if (!offShift(var0) && !AdvancedPriorities.survival(var0.bot)) {
                                    String var5x;
                                    switch ((var5x = var4x.orElse("")).hashCode()) {
                                       case 106748167:
                                          if (var5x.equals("place")) {
                                             place(var0, var4);
                                             return;
                                          }
                                          break;
                                       case 1185224616:
                                          if (var5x.equals("approach")) {
                                             var0.offeredMotion = true;
                                             BlockPos var6x = var4.face().getBlockPos();
                                             var0.walk = WorkWalk.toFaceInteraction(var0.bot, var6x, var4.face().getPos(), var4.face().getSide()).orElse(null);
                                             if (var0.walk == null) {
                                                finish(var0, "当前不能走到这格。");
                                             }

                                             return;
                                          }
                                    }

                                    if (++var0.invalidChoices >= 3) {
                                       finish(var0, "Bot 未选择执行。");
                                    } else {
                                       var0.next = var0.world.getTime() + 30L;
                                    }
                                 }
                              }
                           })
                        )) {
                           var0.asked = true;
                        } else {
                           var0.next = var1 + 20L;
                        }

                        return true;
                     }
                  } else {
                     return true;
                  }
               }
            } else {
               if (!var0.resting) {
                  var0.resting = true;
                  var0.asked = false;
                  var0.revision++;
                  var0.offeredMotion = false;
                  if (var0.walk != null) {
                     var0.walk.stop();
                     var0.walk = null;
                  }

                  say(var0.owner, var3 ? "生存优先，安全后继续地面工单。" : "受雇 Bot 当前休息；天亮后恢复地面工单。");
               }

               return true;
            }
         } else {
            finish(var0, "工单过期或玩家离线。");
            return false;
         }
      }
   }

   private static BlockHitResult visibleFace(ConstructionWork.Build var0, ConstructionWork.Cell var1) {
      BlockPos var2 = var1.face().getBlockPos();
      return WorkWalk.visibleFace(var0.bot, var2, var1.face().getPos(), var1.face().getSide());
   }

   private static void place(ConstructionWork.Build var0, ConstructionWork.Cell var1) {
      ServerPlayerEntity var2 = var0.bot;
      int var3 = slot(var0);
      BlockHitResult var4 = visibleFace(var0, var1);
      if (var3 >= 0 && var4 != null && allowed(var0, var1)) {
         LiveWork.equip(var2, var3);
         ItemStack var5 = var2.getMainHandStack();
         ActionResult var6 = var2.interactionManager.interactBlock(var2, var0.world, var5, Hand.MAIN_HAND, var4);
         if (var6.isAccepted() && var0.world.getBlockState(var1.output()).isOf(((BlockItem)var0.material).getBlock())) {
            var2.swingHand(Hand.MAIN_HAND, true);
            var0.cursor++;
            ProfessionTrace.step(var2, dev.societybots.core.BotOccupation.Profession.BUILDER, "PLACE");
            var0.invalidChoices = 0;
            var0.offeredMotion = false;
            if (var0.cursor >= var0.cells.size()) {
               var0.next = var0.world.getTime() + 10L; // Verify on the next authorized tick.
            } else {
               LiveWork.assignmentFact(var0.owner, var0.bot, "已实际放置 " + var0.cursor + "/" + var0.cells.size() + " 格。");
               var0.next = var0.world.getTime() + 10L;
            }
         } else {
            finish(var0, "实际方块未放置，游戏交互未通过。");
         }
      } else {
         finish(var0, "实际材料或交互距离不符，未放置。");
      }
   }

   private static int slot(ConstructionWork.Build var0) {
      for (int var1 = 0; var1 < 36; var1++) {
         if (var0.bot.getInventory().getStack(var1).isOf(var0.material)) {
            return var1;
         }
      }

      return -1;
   }

   private static int stock(ConstructionWork.Build var0) {
      int var1 = 0;

      for (int var2 = 0; var2 < 36; var2++) {
         ItemStack var3 = var0.bot.getInventory().getStack(var2);
         if (var3.isOf(var0.material)) {
            var1 += var3.getCount();
         }
      }

      return var1;
   }

   private static StaffEconomy.SignedWorker staff(ServerPlayerEntity var0, ServerPlayerEntity var1) {
      return StaffEconomy.read(var0).civilianWork(var1.getUuid());
   }

   private static boolean authorized(ConstructionWork.Build var0) {
      StaffEconomy.SignedWorker var1 = staff(var0.owner, var0.bot);
      if (var1 != null && var0.contract.equals(var1.contract())) {
         var0.waged = var1.role().contract() == Employment.Scheme.WAGED;
         return true;
      } else {
         return false;
      }
   }

   static boolean controlsMotion(MinecraftServer var0, UUID var1) {
      Map<UUID, ConstructionWork.Build> var2 = ACTIVE.get(var0);
      ConstructionWork.Build var3 = var2 == null ? null : (ConstructionWork.Build)var2.get(var1);
      return var3 != null && !var3.resting && !var3.done;
   }

   private static boolean connected(ConstructionWork.Build var0) {
      return LiveHiring.human(var0.owner)
         && var0.stamp.equals(SocietyBotsMod.ordinaryStamp(var0.bot))
         && var0.bot.getServerWorld() == var0.world
         && var0.owner.getServerWorld() == var0.world
         && var0.world.getServer().getPlayerManager().getPlayer(var0.owner.getUuid()) == var0.owner;
   }

   private static boolean allowed(ConstructionWork.Build var0, ConstructionWork.Cell var1) {
      BlockPos var2 = var1.face().getBlockPos();
      BlockPos var3 = var1.output();
      return !CombatBoundary.militaryActive(var0.bot)
         && WorkWalk.loaded(var0.world, var2)
         && WorkWalk.loaded(var0.world, var3)
         && !var1.originalSupport().isAir()
         && var0.world.getBlockState(var2).equals(var1.originalSupport())
         && var0.world.getBlockState(var3).isAir()
         && !var1.originalSupport().hasBlockEntity()
         && var0.world.canPlayerModifyAt(var0.bot, var3)
         && var0.world.canPlayerModifyAt(var0.owner, var3)
         && LandAuthority.mayDoExplicitWork(var0.world, var0.owner.getUuid(), var2)
         && LandAuthority.mayDoExplicitWork(var0.world, var0.owner.getUuid(), var3);
   }

   private static void stop(ConstructionWork.Build var0) {
      var0.done = true;
      if (var0.walk != null) {
         var0.walk.stop();
      }
   }

   private static int say(ServerPlayerEntity var0, String var1) {
      var0.sendMessage(Text.literal("【放置】" + var1), false);
      return 0;
   }

   private static void finish(ConstructionWork.Build var0, String var1) {
      ProfessionTrace.step(var0.bot, dev.societybots.core.BotOccupation.Profession.BUILDER, "REPORT");
      stop(var0);
      String var2 = (var0.code == null ? "" : "工单 " + var0.code + "：") + var1 + " 实际已放置 " + var0.cursor + "/" + var0.cells.size() + " 格。";
      LiveWork.assignmentFact(var0.owner, var0.bot, var2);
      if (LiveHiring.human(var0.owner)) {
         say(var0.owner, var2);
      }
   }

   private static final class Build {
      final ServerPlayerEntity owner;
      final ServerPlayerEntity bot;
      final ResidentAuthority.Stamp stamp;
      final ServerWorld world;
      final List<ConstructionWork.Cell> cells;
      final Item material;
      final long expires;
      final boolean project;
      final String code;
      final UUID contract;
      WorkWalk walk;
      int cursor;
      int invalidChoices;
      long revision;
      long next;
      boolean asked;
      boolean done;
      boolean offeredMotion;
      boolean waged;
      boolean resting;

      Build(
         ServerPlayerEntity var1,
         ServerPlayerEntity var2,
         ResidentAuthority.Stamp var3,
         List<ConstructionWork.Cell> var4,
         Item var5,
         boolean var6,
         boolean var7,
         String var8,
         UUID var9
      ) {
         this.owner = var1;
         this.bot = var2;
         this.stamp = var3;
         this.waged = var6;
         this.project = var7;
         this.code = var8;
         this.contract = var9;
         this.world = var2.getServerWorld();
         this.cells = List.copyOf(var4);
         this.material = var5;
         this.expires = this.world.getTime() + (var7 ? '뮀' : 1200);
      }

      ConstructionWork.Cell cell() {
         return this.cells.get(this.cursor);
      }
   }

   private record Cell(BlockHitResult face, BlockPos output, BlockState originalSupport) {
      static ConstructionWork.Cell at(ServerWorld var0, BlockHitResult var1) {
         return new ConstructionWork.Cell(var1, var1.getBlockPos().offset(var1.getSide()), var0.getBlockState(var1.getBlockPos()));
      }
   }
}
