package dev.societybots.militia;

import dev.societybots.core.ArcadePreference;
import dev.societybots.core.ResidentTraits;
import dev.societybots.fabric.LandAuthority;
import dev.societybots.fabric.WorldCounters;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.ai.pathing.PathNode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

public final class LightUnitArcade {
   private static final long WINDOW = 1200L;
   private static final long QUIET_RESERVE = 40000L;
   private static final long MAX_STAKE = 10000L;
   private static final WeakHashMap<LightUnitEntity, LightUnitArcade.Trip> TRIPS = new WeakHashMap<>();
   private static final ThreadLocal<LightUnitArcade.Grant> GRANT = new ThreadLocal<>();

   private LightUnitArcade() {
   }

   public static LightUnitArcade.Progress read(LightUnitEntity var0) {
      if (var0 != null && var0.isAlive() && !var0.isRemoved()) {
         ResidentTraits var1 = ResidentTraits.forId(var0.unitId());
         OptionalLong var2 = settledRounds(var0.getServer(), var0.unitId());
         return new LightUnitArcade.Progress(
            var1.greed(), var2, var2.isPresent() ? OptionalInt.of(ArcadePreference.learnedGreed(var1, var2.getAsLong())) : OptionalInt.empty()
         );
      } else {
         return new LightUnitArcade.Progress(0, OptionalLong.empty(), OptionalInt.empty());
      }
   }

   private static OptionalLong settledRounds(MinecraftServer var0, UUID var1) {
      if (var0 != null && var0.isOnThread() && LightUnitArcade.Provider.ROUNDS != null) {
         try {
            return LightUnitArcade.Provider.ROUNDS.invoke(null, var0, var1) instanceof Long var3 && var3 >= 0L ? OptionalLong.of(var3) : OptionalLong.empty();
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var4) {
            return OptionalLong.empty();
         }
      } else {
         return OptionalLong.empty();
      }
   }

   public static boolean canSettle() {
      return !"0".equals(System.getenv("SOCIETYBOTS_ARCADE_PLAY"))
         && LightUnitArcade.Provider.ROUNDS != null
         && LightUnitArcade.Provider.QUOTE != null
         && LightUnitArcade.Provider.PLAY != null;
   }

   static void cancel(LightUnitEntity var0) {
      LightUnitArcade.Trip var1 = TRIPS.get(var0);
      if (var1 != null) {
         if (var1.path != null && var0.getNavigation().getCurrentPath() == var1.path) {
            var0.getNavigation().stop();
         }

         var1.path = null;
         var1.site = null;
         var1.stand = null;
      }
   }

   static boolean tick(LightUnitEntity var0, LightUnitArcade.Eligibility var1, UUID var2) {
      if (canSettle() && eligible(var0, var1, var2)) {
         ServerWorld var3 = (ServerWorld)var0.getWorld();
         UUID var4 = var1 == LightUnitArcade.Eligibility.FREE ? var0.unitId() : var2;
         long var5 = var3.getServer().getOverworld().getTime();
         LightUnitArcade.Trip var7 = TRIPS.computeIfAbsent(var0, var0x -> new LightUnitArcade.Trip());
         if (var5 < var7.nextAttempt) {
            return false;
         } else {
            if (var7.site != null
               && (
                  var5 >= var7.expires
                     || !permitted(var3, var4, var0.getBlockPos())
                     || !permitted(var3, var4, var7.stand)
                     || !permitted(var3, var4, var7.site.base())
                     || var7.path != null && var0.getNavigation().getCurrentPath() == var7.path && !permittedPath(var3, var4, var7.path)
               )) {
               cancel(var0);
            }

            if (var7.site == null) {
               if (var5 < var7.nextScan) {
                  return false;
               }

               var7.nextScan = var5 + 80L + Math.floorMod(var0.unitId().hashCode(), 41);
               if (!permitted(var3, var4, var0.getBlockPos())) {
                  return false;
               }

               LightUnitArcade.Progress var8 = read(var0);
               if (var8.learnedGreed().isEmpty()) {
                  return false;
               }

               for (WorldCounters.LeisureSite var9 : WorldCounters.loadedLeisureSites(var0)) {
                  if (permitted(var3, var4, var9.base()) && leisureRoll(var0.unitId(), var9.marker(), var5) < var8.learnedGreed().getAsInt()) {
                     if (WorldCounters.observesLoadedLeisureTable(var0, var9.marker())) {
                        var7.site = var9;
                        var7.stand = var0.getBlockPos();
                        var7.expires = var5 + 200L;
                        break;
                     }

                     if (var0.getNavigation().isIdle() && loadedNavArea(var3, var0.getBlockPos()) && WorkerLand.pathBudget(var3)) {
                        BlockPos var11 = var9.base().up().offset(Direction.fromHorizontal(Math.floorMod(var0.unitId().hashCode(), 4)));
                        BlockPos var12 = var0.getBlockPos().subtract(var9.base());
                        if (var12.getX() != 0 || var12.getZ() != 0) {
                           Direction var13 = Math.abs(var12.getX()) > Math.abs(var12.getZ())
                              ? (var12.getX() > 0 ? Direction.EAST : Direction.WEST)
                              : (var12.getZ() > 0 ? Direction.SOUTH : Direction.NORTH);
                           var11 = var9.base().up().offset(var13);
                        }

                        if (permitted(var3, var4, var11)) {
                           Path var23 = var0.getNavigation().findPathTo(var11, 0);
                           if (var23 != null && var23.reachesTarget() && permittedPath(var3, var4, var23) && var0.getNavigation().startMovingAlong(var23, 1.0)) {
                              var7.site = var9;
                              var7.stand = var11;
                              var7.expires = var5 + 200L;
                              var7.path = var0.getNavigation().getCurrentPath();
                              return true;
                           }
                        }
                     }
                  }
               }
            }

            if (var7.site == null) {
               return false;
            } else if (!WorldCounters.observesLoadedLeisureTable(var0, var7.site.marker())) {
               if (var7.path != null && var0.getNavigation().getCurrentPath() == var7.path && !var0.getNavigation().isIdle()) {
                  return true;
               } else {
                  cancel(var0);
                  return false;
               }
            } else {
               UUID var18 = var7.site.marker();
               cancel(var0);
               var7.nextAttempt = var5 + 1200L;
               if (GRANT.get() != null) {
                  return false;
               } else {
                  GRANT.set(new LightUnitArcade.Grant(var0, var1, var2, var18));

                  try {
                     MinecraftServer var19 = var3.getServer();
                     if (LightUnitArcade.Provider.QUOTE.invoke(null, var19, var0.unitId(), var18) instanceof long[] var21
                        && var21.length == 3
                        && var21[0] >= 0L
                        && var21[2] > 0L
                        && var21[2] <= 10000L
                        && var21[1] >= 40000L + var21[2]) {
                        UUID var22 = UUID.nameUUIDFromBytes(
                           ("societybots/light-arcade/v1/" + var0.unitId() + "/" + Math.floorDiv(var5, 1200L)).getBytes(StandardCharsets.UTF_8)
                        );
                        LightUnitArcade.Provider.PLAY.invoke(null, var19, var0.unitId(), var18, var21[0], var22);
                        return true;
                     }
                  } catch (RuntimeException | LinkageError | ReflectiveOperationException var16) {
                     return false;
                  } finally {
                     GRANT.remove();
                  }

                  return false;
               }
            }
         }
      } else {
         cancel(var0);
         return false;
      }
   }

   public static boolean arcadeAuthority(MinecraftServer var0, UUID var1, UUID var2) {
      LightUnitArcade.Grant var3 = GRANT.get();
      if (var0 != null
         && var1 != null
         && var2 != null
         && var3 != null
         && var3.unit.getServer() == var0
         && var1.equals(var3.unit.unitId())
         && var2.equals(var3.marker)
         && eligible(var3.unit, var3.eligibility, var3.owner)) {
         ServerWorld var4 = (ServerWorld)var3.unit.getWorld();
         UUID var5 = var3.eligibility == LightUnitArcade.Eligibility.FREE ? var1 : var3.owner;
         Optional var6 = WorldCounters.loadedLeisureSite(var3.unit, var2);
         return var6.isPresent()
            && permitted(var4, var5, var3.unit.getBlockPos())
            && permitted(var4, var5, ((WorldCounters.LeisureSite)var6.orElseThrow()).base())
            && WorldCounters.observesLoadedLeisureTable(var3.unit, var2);
      } else {
         return false;
      }
   }

   private static boolean eligible(LightUnitEntity var0, LightUnitArcade.Eligibility var1, UUID var2) {
      World var4;
      if (var0 != null
         && var1 != null
         && var1 != LightUnitArcade.Eligibility.OTHER
         && var0.isAlive()
         && !var0.isRemoved()
         && (var4 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var3 = (ServerWorld)var4;
         if (var3.getServer().isOnThread() && var3.getEntity(var0.unitId()) == var0 && var0.leisureReady() && !var0.isOnFire() && !var0.isTouchingWater()) {
            LightUnitLedger.Unit var5 = LightUnitEconomy.unit(var3.getServer(), var0.unitId());
            if (var5 != null
               && var5.kind() == LightUnitLedger.Kind.WORKER
               && !var5.listed()
               && var5.sale() == null
               && var5.campaign().departingTo() == null
               && !var5.pending()) {
               return var1 == LightUnitArcade.Eligibility.OWNED_IDLE
                  ? var2 != null && var2.equals(var5.owner()) && var5.campaign().status() == LightUnitRecord.Status.OWNED
                  : var2 == null && var5.owner() == null && var5.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN;
            }

            return false;
         }
      }

      return false;
   }

   private static boolean permitted(ServerWorld var0, UUID var1, BlockPos var2) {
      return WorkerLand.loaded(var0, var2) && LandAuthority.mayWorkAsOwner(var0, var1, var2);
   }

   private static boolean loadedNavArea(ServerWorld var0, BlockPos var1) {
      for (int var2 = var1.getX() - 32 >> 4; var2 <= var1.getX() + 32 >> 4; var2++) {
         for (int var3 = var1.getZ() - 32 >> 4; var3 <= var1.getZ() + 32 >> 4; var3++) {
            if (var0.getChunkManager().getWorldChunk(var2, var3) == null) {
               return false;
            }
         }
      }

      return true;
   }

   private static boolean permittedPath(ServerWorld var0, UUID var1, Path var2) {
      if (var2.getLength() > 32) {
         return false;
      } else {
         for (int var3 = var2.getCurrentNodeIndex(); var3 < var2.getLength(); var3++) {
            PathNode var4 = var2.getNode(var3);
            if (!permitted(var0, var1, new BlockPos(var4.x, var4.y, var4.z))) {
               return false;
            }
         }

         return true;
      }
   }

   public static int leisureRoll(UUID var0, UUID var1, long var2) {
      long var4 = Math.floorDiv(var2, 1200L);
      long var6 = var0.getMostSignificantBits()
         ^ Long.rotateLeft(var0.getLeastSignificantBits(), 17)
         ^ var1.getLeastSignificantBits()
         ^ var4 * -7046029254386353131L;
      var6 = (var6 ^ var6 >>> 30) * -4658895280553007687L;
      var6 = (var6 ^ var6 >>> 27) * -7723592293110705685L;
      return Math.floorMod(var6 ^ var6 >>> 31, 100);
   }

   static enum Eligibility {
      OWNED_IDLE,
      FREE,
      OTHER;
   }

   private record Grant(LightUnitEntity unit, LightUnitArcade.Eligibility eligibility, UUID owner, UUID marker) {
   }

   public record Progress(int baseGreed, OptionalLong verifiedRounds, OptionalInt learnedGreed) {
   }

   private static final class Provider {
      static final Method ROUNDS = find("botArcadeNpcSettledRounds", long.class, MinecraftServer.class, UUID.class);
      static final Method QUOTE = find("botArcadeNpcQuote", long[].class, MinecraftServer.class, UUID.class, UUID.class);
      static final Method PLAY = find("botArcadeNpcRound", String.class, MinecraftServer.class, UUID.class, UUID.class, long.class, UUID.class);

      private static Method find(String var0, Class<?> var1, Class<?>... var2) {
         if (!FabricLoader.getInstance().isModLoaded("arcadehall")) {
            return null;
         } else {
            try {
               Method var3 = Class.forName("dev.jdguo.arcade.ArcadeMod").getMethod(var0, var2);
               return var3.getReturnType() == var1 && Modifier.isStatic(var3.getModifiers()) ? var3 : null;
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var4) {
               return null;
            }
         }
      }
   }

   private static final class Trip {
      long nextScan;
      long nextAttempt;
      long expires;
      WorldCounters.LeisureSite site;
      BlockPos stand;
      Path path;
   }
}
