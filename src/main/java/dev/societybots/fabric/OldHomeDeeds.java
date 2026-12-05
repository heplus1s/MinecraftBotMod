package dev.societybots.fabric;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Uses the existing claim query and peaceful single-chunk transfer APIs only. */
final class OldHomeDeeds {
   private OldHomeDeeds() {}

   static UUID owner(MinecraftServer server, String dimension, int x, int z) throws ReflectiveOperationException {
      Object claim = ContractCompanions.land().getMethod("claimAt", MinecraftServer.class, String.class, int.class, int.class)
         .invoke(null, server, dimension, x, z);
      if (claim == null) return null;
      Object owner = claim.getClass().getMethod("owner").invoke(claim);
      if (owner instanceof UUID id) return id;
      throw new IllegalStateException("Land claim owner unavailable");
   }

   static String check(MinecraftServer server, String dimension, UUID seller, int x, int z) {
      try {
         if (!seller.equals(owner(server, dimension, x, z))) return "NOT_OWNER";
         // A footprint inside one chunk does not make an adjoining homestead an independent deed.
         for (int[] offset : new int[][] {{-1,0},{1,0},{0,-1},{0,1}})
            if (seller.equals(owner(server, dimension, x + offset[0], z + offset[1]))) return "CONTIGUOUS_HOMESTEAD";
         return "OK";
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return "API_UNAVAILABLE_OR_UNCERTAIN";
      }
   }

   static boolean confirmed(MinecraftServer server, String dimension, UUID buyer, int x, int z) {
      try { return buyer.equals(owner(server, dimension, x, z)); }
      catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return false; }
   }

   static boolean transfer(MinecraftServer server, String dimension, UUID seller, UUID buyer, String buyerName, int x, int z, UUID id) {
      try {
         Object reply = ContractCompanions.land()
            .getMethod("transferIndependentSingleChunkPeaceful", MinecraftServer.class, UUID.class, UUID.class, UUID.class, String.class, String.class, int.class, int.class, String.class)
            .invoke(null, server, seller, seller, buyer, buyerName, dimension, x, z, "botmod:old-home:" + id);
         ContractCompanions.log("botmod:old-home:" + id, "DEED_RESULT:" + String.valueOf(reply));
         return confirmed(server, dimension, buyer, x, z);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         return confirmed(server, dimension, buyer, x, z);
      }
   }
}
