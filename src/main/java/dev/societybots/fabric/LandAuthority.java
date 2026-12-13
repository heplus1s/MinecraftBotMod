package dev.societybots.fabric;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

public final class LandAuthority {
   private LandAuthority() {
   }

   static boolean mayWork(ServerPlayerEntity var0, BlockPos var1) {
      return var0 != null && !CombatBoundary.militaryActive(var0) && mayActAutonomously(var0.getServerWorld(), var0.getUuid(), var1) && mayTraverse(var0, var1);
   }

   static boolean mayTraverse(ServerPlayerEntity var0, BlockPos var1) {
      if (!SocietyBotsMod.isRegisteredOrdinary(var0)) {
         return false;
      } else if (!FabricLoader.getInstance().isModLoaded("landmod")) {
         return true;
      } else if (LandAuthority.Binding.READ == null) {
         return false;
      } else {
         try {
            return Boolean.TRUE.equals(LandAuthority.Binding.READ.invoke(null, var0, var1));
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var2) {
            return false;
         }
      }
   }

   /** Light navigation retains autonomous title checks and existing scoped construction permits. */
   public static boolean mayTraverseLight(ServerWorld world, UUID worker, BlockPos pos) {
      return WalkTerrain.loaded(world, pos) && (mayActAutonomously(world, worker, pos)
         || BlueprintProjects.mayTraverse(world,worker,pos) || RegionalWorks.mayTraverse(world,worker,pos));
   }

   public static boolean mayWorkAsOwner(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var0 != null && var1 != null && var2 != null) {
         try {
            MinecraftServer var3 = var0.getServer();
            if (var3 == null
               || !var3.isOnThread()
               || var3.getWorld(var0.getRegistryKey()) != var0
               || var0.isOutOfHeightLimit(var2)
               || !var0.getWorldBorder().contains(var2)
               || !var0.getChunkManager().isChunkLoaded(var2.getX() >> 4, var2.getZ() >> 4)
               || LiveWars.workSealed(var0, var2)) {
               return false;
            } else {
               return !FabricLoader.getInstance().isModLoaded("landmod")
                  ? true
                  : LandAuthority.OwnerBinding.READ != null && Boolean.TRUE.equals(LandAuthority.OwnerBinding.READ.invoke(null, var0, var1, var2));
            }
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var4) {
            return false;
         }
      } else {
         return false;
      }
   }

   private static LandAuthority.Title title(ServerWorld var0, BlockPos var1) {
      if (var0 == null
         || var1 == null
         || !var0.getServer().isOnThread()
         || !var0.isInBuildLimit(var1)
         || !var0.getWorldBorder().contains(var1)
         || !var0.getChunkManager().isChunkLoaded(var1.getX() >> 4, var1.getZ() >> 4)) {
         return Title.UNKNOWN;
      } else if (!FabricLoader.getInstance().isModLoaded("landmod")) {
         return Title.UNCLAIMED;
      }
      return claimAt(var0.getServer(), var0.getRegistryKey().getValue().toString(), var1);
   }

   static Title claimAt(MinecraftServer server, String dimension, BlockPos pos) {
      if (OwnerBinding.CLAIM == null) return Title.UNKNOWN;
      try {
         Object claim = OwnerBinding.CLAIM.invoke(null, server, dimension, pos.getX() >> 4, pos.getZ() >> 4);
         if (claim == null) return Title.UNCLAIMED;
         return claim.getClass().getMethod("owner").invoke(claim) instanceof UUID owner
            ? new Title(true, owner, claim) : Title.UNKNOWN;
      } catch (LinkageError | RuntimeException | ReflectiveOperationException unavailable) {
         return Title.UNKNOWN;
      }
   }

   static boolean ownsResidence(ServerWorld world, UUID resident, BlockPos pos) {
      Title title = title(world, pos);
      return title.allowsResidence(resident, () -> mayWorkAsOwner(world, resident, pos), () -> {
         MinecraftServer server = world.getServer();
         ServerPlayerEntity player = server.getPlayerManager().getPlayer(resident);
         if (!LiveHiring.human(player) || server.getWorld(world.getRegistryKey()) != world
               || TerritoryTransferCleanup.fenced(world, title.owner, pos) || LiveWars.workSealed(world, pos)) return null;
         return player.getGameProfile().getName();
      });
   }

   public static boolean ownsTitle(ServerWorld var0, UUID var1, BlockPos var2) {
      LandAuthority.Title var3 = title(var0, var2);
      return var3.known && var1 != null && var1.equals(var3.owner);
   }

   public static boolean mayEnterCombat(ServerWorld var0, UUID var1, BlockPos var2) {
      LandAuthority.Title var3 = title(var0, var2);
      return var3.known && (var3.owner == null || var3.owner.equals(var1));
   }

   /** Project air travel rejects positive evidence of foreign ownership, including when combat is unavailable.
    * Live human employers may clear UUID drift the same way explicit work does: exact profile name equals claim OwnerName. */
   static boolean hasForeignTitle(ServerWorld world, UUID employer, BlockPos pos) {
      var title = title(world, pos);
      if (!hasForeignTitle(title.known(), title.owner(), employer)) return false;
      MinecraftServer server = world.getServer();
      if (server == null || employer == null) return true;
      ServerPlayerEntity player = server.getPlayerManager().getPlayer(employer);
      if (!LiveHiring.human(player) || player.getServerWorld() != world) return true;
      if (TerritoryTransferCleanup.fenced(world, employer, pos)
            || TerritoryTransferCleanup.fenced(world, title.owner(), pos)
            || LiveWars.workSealed(world, pos)) return true;
      return !title.sameOwnerName(player.getGameProfile().getName());
   }

   static boolean hasForeignTitle(boolean known, UUID owner, UUID employer) {
      return known && owner != null && !owner.equals(employer);
   }

   public static boolean mayActAutonomously(ServerWorld var0, UUID var1, BlockPos var2) {
      return mayEnterCombat(var0, var1, var2) && mayWorkAsOwner(var0, var1, var2);
   }

   public static boolean mayDoExplicitWork(ServerWorld world, UUID employer, BlockPos pos) {
      return explicitWorkTitle(world, employer, pos) != null;
   }

   private static Title explicitWorkTitle(ServerWorld world, UUID employer, BlockPos pos) {
      if (world == null || employer == null || pos == null) return null;
      MinecraftServer server = world.getServer();
      if (server == null || !server.isOnThread()) return null;
      ServerPlayerEntity player = server.getPlayerManager().getPlayer(employer);
      if (!LiveHiring.human(player) || player.getServerWorld() != world) return null;

      Title title = title(world, pos);
      if (!title.known || TerritoryTransferCleanup.fenced(world, employer, pos)) return null;
      UUID owner = title.owner == null ? employer : title.owner;
      if (!owner.equals(employer) && (!title.matchesOwnerName(player.getGameProfile().getName())
            || TerritoryTransferCleanup.fenced(world, owner, pos))) return null;
      return mayWorkAsOwner(world, owner, pos) ? title : null;
   }

   /** LandMod grants one placement permit per worker for the entire box under one recorded owner. */
   static UUID constructionPermitOwner(ServerWorld world, UUID employer, BlockPos min, BlockPos max) {
      UUID owner = null;
      for (int x = min.getX() >> 4; x <= (max.getX() >> 4); x++) {
         for (int z = min.getZ() >> 4; z <= (max.getZ() >> 4); z++) {
            BlockPos pos = new BlockPos(Math.max(x << 4, min.getX()), min.getY(), Math.max(z << 4, min.getZ()));
            Title title = explicitWorkTitle(world, employer, pos);
            if (title == null || title.owner == null) return null;
            if (owner != null && !owner.equals(title.owner)) return null;
            owner = title.owner;
         }
      }
      return owner;
   }

   public static boolean mayPlacePublicRemains(ServerWorld var0, UUID var1, BlockPos var2) {
      if (!mayWorkAsOwner(var0, var1, var2)) {
         return false;
      } else if (!FabricLoader.getInstance().isModLoaded("landmod")) {
         return true;
      } else if (LandAuthority.OwnerBinding.CLAIM == null) {
         return false;
      } else {
         try {
            return LandAuthority.OwnerBinding.CLAIM
                  .invoke(null, var0.getServer(), var0.getRegistryKey().getValue().toString(), var2.getX() >> 4, var2.getZ() >> 4)
               == null;
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var3) {
            return false;
         }
      }
   }

   private static final class Binding {
      static final Method READ = lookup();

      static Method lookup() {
         try {
            try {
               return Class.forName("dev.jdguo.land.api.LandApi").getMethod("allowsActorChange", ServerPlayerEntity.class, BlockPos.class);
            } catch (NoSuchMethodException var0) {
               return Class.forName("dev.jdguo.land.protect.ClaimProtection").getMethod("allows", ServerPlayerEntity.class, BlockPos.class);
            }
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var1) {
            return null;
         }
      }
   }

   private static final class OwnerBinding {
      static final Method READ = lookup();
      static final Method CLAIM = claim();

      private static Method claim() {
         try {
            return Class.forName("dev.jdguo.land.api.LandApi").getMethod("claimAt", MinecraftServer.class, String.class, int.class, int.class);
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var0) {
            return null;
         }
      }

      private static Method lookup() {
         try {
            return Class.forName("dev.jdguo.land.api.LandApi").getMethod("allowsOwnerChange", ServerWorld.class, UUID.class, BlockPos.class);
         } catch (LinkageError | RuntimeException | ReflectiveOperationException var0) {
            return null;
         }
      }
   }

   record Title(boolean known, UUID owner, Object claim) {
      private static final Title UNKNOWN = new Title(false, null, null);
      private static final Title UNCLAIMED = new Title(true, null, null);

      boolean allowsResidence(UUID resident, BooleanSupplier ownerWork, Supplier<String> onlineHumanName) {
         if (!known || owner == null || resident == null) return false;
         if (owner.equals(resident)) return ownerWork.getAsBoolean();
         return matchesOwnerName(onlineHumanName.get());
      }

      // Residence, explicit work, and hosted blueprint air travel may resolve UUID drift from the live human's exact profile name.
      private boolean matchesOwnerName(String name) {
         if (name == null || name.isBlank() || claim == null) return false;
         try {
            return name.equals(claim.getClass().getMethod("ownerName").invoke(claim));
         } catch (LinkageError | RuntimeException | ReflectiveOperationException unavailable) {
            return false;
         }
      }

      boolean sameOwnerName(String name) {
         return matchesOwnerName(name);
      }
   }
}
