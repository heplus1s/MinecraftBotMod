package dev.societybots.militia;

import dev.societybots.fabric.LandAuthority;
import dev.societybots.fabric.LiveWars;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BellBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class LightUnitPopulation {
   private static final int INTERVAL = 600;
   private static final int LOCAL_RADIUS = 24;
   private static final Logger LOG = LoggerFactory.getLogger("SocietyBotsLightPopulation");
   private static LightUnitPopulation.Limits limits = new LightUnitPopulation.Limits(24, 128, 4);
   private static final Map<MinecraftServer, Integer> CURSOR = new WeakHashMap<>();

   private LightUnitPopulation() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STARTING.register(var0 -> loadLimits());
      ServerLifecycleEvents.SERVER_STOPPING.register(CURSOR::remove);
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         if (var0.getTicks() % 600 == 207) {
            tick(var0);
         }
      });
      CommandRegistrationCallback.EVENT
         .register(
            (var0, var1, var2) -> var0.register(
               CommandManager.literal("botmod-light")
                  .requires(var0x -> var0x.hasPermissionLevel(2))
                  .then(CommandManager.literal("spawn").executes(var0x -> {
                     ServerPlayerEntity var1x = var0x.getSource().getPlayerOrThrow();
                     if (!spawnNear(var1x.getServerWorld(), var1x.getBlockPos(), var1x.getBlockPos(), 1, false)) {
                        var1x.sendMessage(Text.literal("附近没有安全位置，或轻量人口已满。"), false);
                        return 0;
                     } else {
                        var1x.sendMessage(Text.literal("已生成 1 名自由工人。"), false);
                        return 1;
                     }
                  }))
                  .then(
                     CommandManager.literal("guard")
                        .then(
                           CommandManager.argument("owner", EntityArgumentType.player())
                              .executes(
                                 var0x -> {
                                    ServerPlayerEntity var1x = var0x.getSource().getPlayerOrThrow();
                                    ServerPlayerEntity var2x = EntityArgumentType.getPlayer(var0x, "owner");
                                    ServerWorld var3 = var1x.getServerWorld();
                                    if (var2x.getServerWorld() == var3
                                       && var2x.getBlockPos().isWithinDistance(var1x.getPos(), 8.0)
                                       && !LiveWars.recruitmentSealed(var2x, var1x.getBlockPos())) {
                                       LightUnitEntity var4 = new LightUnitEntity(var3);

                                       for (BlockPos var5 : BlockPos.iterate(var1x.getBlockPos().add(-2, 0, -2), var1x.getBlockPos().add(2, 0, 2))) {
                                          if (safeGround(var3, var5) && LandAuthority.mayActAutonomously(var3, var2x.getUuid(), var5)) {
                                             var4.refreshPositionAndAngles(var5.getX() + 0.5, var5.getY(), var5.getZ() + 0.5, 0.0F, 0.0F);
                                             if (var3.isSpaceEmpty(var4) && var3.getOtherEntities(var4, var4.getBoundingBox()).isEmpty()) {
                                                if (!var4.assignOwnedRole(var2x.getUuid(), var5, LightUnitLedger.Kind.SOLDIER)) {
                                                   return 0;
                                                }

                                                if (var3.spawnEntity(var4)) {
                                                   var1x.sendMessage(Text.literal("新增未装备卫兵 " + var4.unitId() + "，请领主亲自交付冷兵器。"), false);
                                                   return 1;
                                                }

                                                var4.cancelNew();
                                                return 0;
                                             }
                                          }
                                       }

                                       return 0;
                                    } else {
                                       return 0;
                                    }
                                 }
                              )
                        )
                  )
            )
         );
   }

   private static void loadLimits() {
      Path var0 = FabricLoader.getInstance().getConfigDir().resolve("societybots-light-units.properties");
      Properties var1 = new Properties();

      try {
         if (Files.notExists(var0)) {
            Files.writeString(var0, "freeCivilianCap=24\nlivingUnitCap=128\nlocalUnitCap=4\n", StandardOpenOption.CREATE_NEW);
         }

         try (BufferedReader var4 = Files.newBufferedReader(var0)) {
            var1.load(var4);
         }

         limits = new LightUnitPopulation.Limits(
            number(var1, "freeCivilianCap", 24, 4096), number(var1, "livingUnitCap", 128, 4096), number(var1, "localUnitCap", 4, 64)
         );
      } catch (RuntimeException | IOException var13) {
         limits = new LightUnitPopulation.Limits(0, 128, 4);
         LOG.warn("自然工人刷新已停用，无法读取人口上限", (Throwable)var13);
      }
   }

   private static int number(Properties var0, String var1, int var2, int var3) {
      return Math.max(0, Math.min(var3, Integer.parseInt(var0.getProperty(var1, Integer.toString(var2)).strip())));
   }

   static boolean permits(LightUnitLedger var0, boolean var1) {
      var var2 = var0.entries();
      return var2.size() < limits.total
         && (!var1 || var2.stream().filter(var0x -> var0x.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN).count() < limits.free);
   }

   private static void tick(MinecraftServer var0) {
      if (limits.local != 0 && limits.free != 0 && limits.total != 0) {
         try {
            if (!permits(LightUnitEconomy.book(var0), true)) {
               return;
            }
         } catch (IOException var13) {
            return;
         }

         List var1 = var0.getPlayerManager().getPlayerList();
         if (!var1.isEmpty()) {
            int var2 = Math.floorMod(CURSOR.getOrDefault(var0, 0), var1.size());
            CURSOR.put(var0, var2 + Math.min(var1.size(), 4));

            for (int var3 = 0; var3 < Math.min(var1.size(), 4); var3++) {
               ServerPlayerEntity var4 = (ServerPlayerEntity)var1.get((var2 + var3) % var1.size());
               if (var4.isAlive() && !var4.isSpectator() && real(var4)) {
                  ServerWorld var5 = var4.getServerWorld();
                  if (var5.getRegistryKey().equals(World.OVERWORLD)) {
                     BlockPos var6 = var4.getBlockPos();

                     for (int var7 = (var6.getX() >> 4) - 2; var7 <= (var6.getX() >> 4) + 2; var7++) {
                        for (int var8 = (var6.getZ() >> 4) - 2; var8 <= (var6.getZ() >> 4) + 2; var8++) {
                           WorldChunk var9 = var5.getChunkManager().getWorldChunk(var7, var8);
                           if (var9 != null) {
                              for (BlockEntity var10 : var9.getBlockEntities().values()) {
                                 if (var10 instanceof BellBlockEntity) {
                                    BlockPos var12 = var10.getPos();
                                    if (var12.isWithinDistance(var6, 40.0) && spawnNear(var5, var12, var6, 5, true)) {
                                       return;
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean real(ServerPlayerEntity var0) {
      return !var0.getClass().getName().equals("carpet.patches.EntityPlayerMPFake");
   }

   private static boolean spawnNear(ServerWorld var0, BlockPos var1, BlockPos var2, int var3, boolean var4) {
      if (var4 && var0.getEntitiesByClass(LightUnitEntity.class, new Box(var1).expand(24.0, 16.0, 24.0), LivingEntity::isAlive).size() >= limits.local) {
         return false;
      } else {
         for (int var5 = 1; var5 <= var3; var5++) {
            for (int var6 = -var5; var6 <= var5; var6++) {
               for (int var7 = -var5; var7 <= var5; var7++) {
                  if (Math.max(Math.abs(var6), Math.abs(var7)) == var5) {
                     int[] var11;
                     for (int var8 : var11 = new int[]{0, 1, -1, 2, -2}) {
                        BlockPos var12 = var1.add(var6, var8, var7);
                        if (var12.isWithinDistance(var2, 45.0) && safeGround(var0, var12)) {
                           LightUnitEntity var13 = new LightUnitEntity(var0);
                           var13.refreshPositionAndAngles(var12.getX() + 0.5, var12.getY(), var12.getZ() + 0.5, 0.0F, 0.0F);
                           if (var0.isSpaceEmpty(var13) && var0.getOtherEntities(var13, var13.getBoundingBox()).isEmpty()) {
                              if (!var13.becomeCivilian()) {
                                 return false;
                              }

                              if (var0.spawnEntity(var13)) {
                                 return true;
                              }

                              var13.cancelNew();
                              return false;
                           }
                        }
                     }
                  }
               }
            }
         }

         return false;
      }
   }

   static boolean safeGround(ServerWorld var0, BlockPos var1) {
      if (WorkerLand.loaded(var0, var1) && var0.getWorldBorder().contains(var1) && !var0.isOutOfHeightLimit(var1.up()) && !var0.isOutOfHeightLimit(var1.down())
         )
       {
         BlockPos var2 = var1.down();
         BlockState var3 = var0.getBlockState(var2);
         return var0.getFluidState(var2).isEmpty()
            && var0.getFluidState(var1).isEmpty()
            && var0.getFluidState(var1.up()).isEmpty()
            && var0.getBlockState(var1).isAir()
            && var0.getBlockState(var1.up()).isAir()
            && var3.isSideSolidFullSquare(var0, var2, Direction.UP)
            && !var3.isOf(Blocks.MAGMA_BLOCK)
            && !var3.isOf(Blocks.CACTUS)
            && !var3.isOf(Blocks.CAMPFIRE)
            && !var3.isOf(Blocks.SOUL_CAMPFIRE)
            && !var3.isOf(Blocks.POWDER_SNOW);
      } else {
         return false;
      }
   }

   private record Limits(int free, int total, int local) {
   }
}
