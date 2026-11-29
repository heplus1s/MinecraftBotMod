package dev.societybots.fabric;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

/** Revokes obsolete records only; no block, container, chunk ticket, or item mutation. */
final class TerritorialWorkInvalidation {
   private TerritorialWorkInvalidation() {}

   static boolean contains(ChunkPos parcel, BlockPos pos) {
      return pos != null && WorkFootprint.at(pos.getX(), pos.getZ(), parcel.x, parcel.z);
   }

   static void invalidate(ServerWorld world, UUID formerOwner, ChunkPos parcel) throws IOException {
      Objects.requireNonNull(formerOwner);
      if (!world.getServer().isOnThread()) throw new IllegalStateException("land work must be invalidated on its server thread");
      WorkSites.invalidateTerritory(world, formerOwner, parcel);
      WorkAssignments.invalidateTerritory(world, formerOwner, parcel);
      var removedProjects = BlueprintProjects.invalidateTerritory(world, formerOwner, parcel);
      VillageSettlements.invalidateTerritory(world, formerOwner, parcel, removedProjects);
      // World-manager save persists changed job records without loading the affected chunk.
      world.getPersistentStateManager().save();
   }
}
