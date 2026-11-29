package dev.societybots.militia;

import dev.societybots.fabric.LandAuthority;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

final class WorkerLand {
   private static final WeakHashMap<ServerWorld, WorkerLand.PathQuota> PATHS = new WeakHashMap<>();

   private WorkerLand() {
   }

   static boolean pathBudget(ServerWorld var0) {
      WorkerLand.PathQuota var1 = PATHS.computeIfAbsent(var0, var0x -> new WorkerLand.PathQuota());
      long var2 = var0.getTime();
      if (var1.tick != var2) {
         var1.tick = var2;
         var1.used = 0;
      }

      if (var1.used >= 2) {
         return false;
      } else {
         var1.used++;
         return true;
      }
   }

   static boolean loaded(ServerWorld var0, BlockPos var1) {
      return var1 != null
         && var0.isInBuildLimit(var1)
         && var0.getWorldBorder().contains(var1)
         && var0.getChunkManager().isChunkLoaded(var1.getX() >> 4, var1.getZ() >> 4);
   }

   static boolean permits(ServerWorld var0, UUID var1, BlockPos var2) {
      return LandAuthority.mayActAutonomously(var0, var1, var2);
   }

   private static final class PathQuota {
      long tick = Long.MIN_VALUE;
      int used;
   }
}
