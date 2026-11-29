package dev.societybots.fabric;

/** Inclusive block footprint of a work binding; independent of chunk loading and world data. */
final class WorkFootprint {
   private WorkFootprint() {}

   static boolean overlaps(int x, int z, int radius, int chunkX, int chunkZ) {
      return ((x - radius) >> 4) <= chunkX && ((x + radius) >> 4) >= chunkX
          && ((z - radius) >> 4) <= chunkZ && ((z + radius) >> 4) >= chunkZ;
   }

   static boolean at(int x, int z, int chunkX, int chunkZ) {
      return overlaps(x, z, 0, chunkX, chunkZ);
   }
}
