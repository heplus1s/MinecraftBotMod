package dev.societybots.militia;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.BlockPos;

public final class WorkerNetwork {
   public static final Identifier PANEL = new Identifier("societybots", "workers_panel_v3");
   public static final Identifier VIEW = new Identifier("societybots", "workers_view_v3");
   public static final Identifier ACTION = new Identifier("societybots", "workers_action_v3");
   private static final Map<ServerPlayerEntity, WorkerNetwork.Selection> SELECTED = new WeakHashMap<>();
   private static final Map<ServerPlayerEntity, WorkerNetwork.Session> SESSIONS = new WeakHashMap<>();

   private WorkerNetwork() {
   }

   static LightUnitEntity chatSelected(ServerPlayerEntity owner) {
      return liveSelected(owner, SELECTED.get(owner));
   }

   static void selectForChat(ServerPlayerEntity owner, LightUnitEntity unit) {
      if (!human(owner) || unit.getWorld()!=owner.getServerWorld() || unit.squaredDistanceTo(owner)>576
            || !LightEmployeeControl.taskAuthorized(LightUnitEconomy.unit(owner.getServer(),unit.unitId()),owner.getUuid())) return;
      var old=SELECTED.get(owner);
      boolean same=old!=null && unit.unitId().equals(old.worker()) && owner.getServerWorld().getTime()<old.expires();
      SELECTED.put(owner,new Selection(unit.unitId(),same?old.source():null,same?old.target():null,
            owner.getServerWorld().getTime()+2400L));
   }

   static BlockPos chatSource(ServerPlayerEntity owner) {
      var selection = SELECTED.get(owner);
      return chatSelected(owner) == null || selection == null ? null : selection.source();
   }

   static BlockPos chatTarget(ServerPlayerEntity owner) {
      var selection = SELECTED.get(owner);
      return chatSelected(owner) == null || selection == null ? null : selection.target();
   }

   public static void install() {
      LightUnitPopulation.install();
      net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
         if (!(entity instanceof LightUnitEntity worker) || player.isSpectator()) return net.minecraft.util.ActionResult.PASS;
         if (world.isClient) return net.minecraft.util.ActionResult.SUCCESS;
         return worker.interactMob(player, hand);
      });
      ServerPlayNetworking.registerGlobalReceiver(PANEL, (var0, var1, var2, var3, var4) -> {
         if (!var3.isReadable()) {
            var0.execute(() -> {
               if (human(var1)) {
                  send(var1, false, null, "");
               }
            });
         }
      });
      ServerPlayNetworking.registerGlobalReceiver(ACTION, (var0, var1, var2, var3, var4) -> {
         if (var3.readableBytes() == 17) {
            UUID var5 = var3.readUuid();
            short var6 = var3.readUnsignedByte();
            if (personalActionAllowed(var6)) {
               var0.execute(() -> {
                  if (human(var1)) {
                     WorkerNetwork.Session var3x = SESSIONS.get(var1);
                     WorkerNetwork.Selection var4x = SELECTED.get(var1);
                     LightUnitEntity var5x = liveSelected(var1, var4x);
                     UUID var6x = var5x == null ? null : var5x.getUuid();
                     if (var3x != null && var3x.token().equals(var5)) {
                        SESSIONS.remove(var1);
                        if (var1.getServerWorld().getTime() < var3x.expires() && Objects.equals(var6x, var3x.worker())) {
                           if (var6 >= 8) {
                              if (var5x == null) {
                                 send(var1, false, null, "轻量单位不在附近。");
                                 return;
                              }

                              if (var6 == 15) {
                                 WorkerNetwork.Terms var7 = var3x.terms();
                                 if (var7 == null || !var7.worker().equals(var6x)) {
                                    send(var1, false, null, "条款已失效。");
                                    return;
                                 }

                                 send(var1, false, null, commitTerms(var1, var5x, var7));
                              } else {
                                 String var8 = visibleTerms(var1, var5x, var6);
                                 send(var1, false, var8 == null ? null : new WorkerNetwork.Terms(var6x, var6, var8), var8 == null ? "当前不能办理该操作。" : "");
                              }
                           } else {
                              run(var1, var6);
                              send(var1, false, null, "");
                           }
                        } else {
                           send(var1, false, null, "单位状态已变化，请重新选择。");
                        }
                     }
                  }
               });
            }
         }
      });
   }

   static boolean personalActionAllowed(int action) { return action >= 2 && action <= 15; }

   static void select(ServerPlayerEntity var0, LightUnitEntity var1) {
      if (human(var0) && var1.getWorld() == var0.getServerWorld() && !(var1.squaredDistanceTo(var0) > 36.0)) {
         if (!canSelect(var0, var1)) {
            SELECTED.remove(var0);
         } else {
            WorkerNetwork.Selection var2 = SELECTED.get(var0);
            boolean var3 = var2 != null && var1.getUuid().equals(var2.worker()) && var0.getServerWorld().getTime() < var2.expires();
            SELECTED.put(
               var0,
               new WorkerNetwork.Selection(var1.getUuid(), var3 ? var2.source() : null, var3 ? var2.target() : null, var0.getServerWorld().getTime() + 2400L)
            );
         }
      }
   }

   static void openFromUnit(ServerPlayerEntity var0) {
      if (human(var0) && liveSelected(var0, SELECTED.get(var0)) != null) {
         send(var0, true, null, "");
      }
   }

   private static boolean human(ServerPlayerEntity var0) {
      return var0.getServer() != null
         && var0.isAlive()
         && !var0.isSpectator()
         && var0.getServer().getPlayerManager().getPlayer(var0.getUuid()) == var0
         && !var0.getClass().getName().equals("carpet.patches.EntityPlayerMPFake");
   }

   private static LightUnitEntity liveSelected(ServerPlayerEntity var0, WorkerNetwork.Selection var1) {
      if (var1 != null && var0.getServerWorld().getTime() < var1.expires()) {
         Entity var3;
         if ((var3 = var0.getServerWorld().getEntity(var1.worker())) instanceof LightUnitEntity) {
            LightUnitEntity var2 = (LightUnitEntity)var3;
            if (var2.isAlive() && var2.squaredDistanceTo(var0) <= 576.0 && canSelect(var0, var2)) {
               return var2;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private static void send(ServerPlayerEntity var0, boolean var1, WorkerNetwork.Terms var2, String var3) {
      if (ServerPlayNetworking.canSend(var0, VIEW)) {
         WorkerNetwork.Selection var4 = SELECTED.get(var0);
         LightUnitEntity var5 = liveSelected(var0, var4);
         UUID var6 = UUID.randomUUID();
         PacketByteBuf var7 = PacketByteBufs.create();
         boolean var8 = var5 != null && var5.belongs(var0.getUuid());
         int var9 = 0;
         if (var5 != null) {
            for (int var10 = 8; var10 <= 14; var10++) {
               if (visibleTerms(var0, var5, var10) != null) {
                  var9 |= 1 << var10 - 8;
               }
            }
         }

         SESSIONS.put(var0, new WorkerNetwork.Session(var6, var5 == null ? null : var5.getUuid(), var0.getServerWorld().getTime() + 1200L, var2));
         var7.writeUuid(var6);
         var7.writeBoolean(var1);
         var7.writeBoolean(var0.hasPermissionLevel(2));
         var7.writeBoolean(var5 != null);
         var7.writeBoolean(var8);
         var7.writeBoolean(var8 && var4.source() != null);
         var7.writeBoolean(var8 && var4.target() != null);
         var7.writeByte(var9);
         var7.writeByte(var2 == null ? 0 : var2.op());
         var7.writeString(var2 == null ? "" : var2.exact(), 512);
         String notice = (var5 == null ? "" : var5.displayName() + "：") + (var3 == null ? "" : var3);
         var7.writeString(notice.substring(0, Math.min(notice.length(), 512)), 512);
         ServerPlayNetworking.send(var0, VIEW, var7);
      }
   }

   private static boolean canSelect(ServerPlayerEntity var0, LightUnitEntity var1) {
      LightUnitLedger.Unit var2 = LightUnitEconomy.unit(var0.getServer(), var1.unitId());
      return var2 != null && var2.funding() == LightUnitLedger.Funding.PERSONAL_BOT && var2.owner() != null
         ? false
         : var1.belongs(var0.getUuid()) || LightUnitEconomy.listed(var1) || LightUnitEconomy.recruitable(var0, var1);
   }

   private static String visibleTerms(ServerPlayerEntity var0, LightUnitEntity var1, int var2) {
      boolean var3 = var1.belongs(var0.getUuid());
      if (var2 == 10) {
         if (var3 || !LightUnitEconomy.listed(var1)) {
            return null;
         }
      } else if (var2 != 13 && var2 != 14) {
         if (!var3) {
            return null;
         }
      } else if (var3 || !LightUnitEconomy.recruitable(var0, var1)) {
         return null;
      }

      String var4 = LightUnitEconomy.terms(var0, var1, var2);
      return var4 != null && !var4.isBlank() && var4.length() <= 512 ? var4 : null;
   }

   private static String commitTerms(ServerPlayerEntity var0, LightUnitEntity var1, WorkerNetwork.Terms var2) {
      return !var2.exact().equals(visibleTerms(var0, var1, var2.op())) ? "条款或单位状态已变化，请重新查看。" : LightUnitEconomy.commit(var0, var1, var2.op(), var2.exact());
   }

   private static void run(ServerPlayerEntity var0, int var1) {
      ServerWorld var2 = var0.getServerWorld();
      if (var1 < 2 || var1 > 7) return;
      {
         WorkerNetwork.Selection var3 = SELECTED.get(var0);
         LightUnitEntity var4 = liveSelected(var0, var3);
         if (var4 == null || !var4.belongs(var0.getUuid())) {
            say(var0, "先走近要派活的工人，右键和他打个招呼。");
         } else if (var1 != 5 && var1 != 6 && var1 != 7) {
            HitResult var9 = var0.raycast(5.0, 1.0F, false);
            if (var9 instanceof BlockHitResult var10 && var9.getType() == Type.BLOCK) {
               BlockPos var7 = var10.getBlockPos();
               if (!WorkerLand.permits(var2, var0.getUuid(), var7)) {
                  say(var0, "这里只能在自家领地设工位。");
               } else if (var1 == 4) {
                  say(var0, var4.assignFood(var2, var7) ? "粮桶记下了，东家。" : "请瞄准营地附近的粮桶。");
               } else {
                  BlockState var8 = var2.getBlockState(var7);
                  if (var1 == 2 && var8.isOf(Blocks.FARMLAND)) {
                     var7 = var7.up();
                  }

                  SELECTED.put(
                     var0,
                     new WorkerNetwork.Selection(var3.worker(), var1 == 2 ? var7 : var3.source(), var1 == 3 ? var7 : var3.target(), var2.getTime() + 2400L)
                  );
                  say(var0, var1 == 2 ? "记下开工的地方了。" : "记下交存的地方了。");
               }
            } else {
               say(var0, "请先瞄准五格以内的方块。");
            }
         } else {
            WorkerWork.Kind var5 = var1 == 5 ? WorkerWork.Kind.FARM : (var1 == 6 ? WorkerWork.Kind.HAUL : WorkerWork.Kind.IDLE);
            boolean var6 = var5 == WorkerWork.Kind.IDLE || var3.source() != null && var3.target() != null;
            say(
               var0,
               var6 && var4.assignWork(var2, var5, var3.source(), var3.target(), var0.getUuid())
                  ? (var5 == WorkerWork.Kind.IDLE ? "东家，我先停工。" : "领命，东家。我这就去忙。")
                  : "工位、权限或手上货物不合适，未改派。"
            );
         }
      }
   }

   private static void say(ServerPlayerEntity var0, String var1) {
      var unit = chatSelected(var0);
      var0.sendMessage(Text.literal((unit == null ? "" : unit.displayName() + "：") + var1), false);
   }

   private record Selection(UUID worker, BlockPos source, BlockPos target, long expires) {
   }

   private record Session(UUID token, UUID worker, long expires, WorkerNetwork.Terms terms) {
   }

   private record Terms(UUID worker, int op, String exact) {
   }
}
