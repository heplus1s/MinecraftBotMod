package dev.societybots.fabric;

/** No world save, server startup, or live data. */
public final class TerritorialWorkInvalidationTest {
   public static void main(String[] args) {
      require(WorkFootprint.at(-16, -16, -1, -1), "negative inclusive lower parcel boundary");
      require(WorkFootprint.at(-1, -1, -1, -1), "negative inclusive upper parcel boundary");
      require(!WorkFootprint.at(0, -1, -1, -1), "neighbor is a separate parcel");
      require(WorkFootprint.overlaps(-1, -1, 1, -1, -1), "area center inside parcel");
      require(WorkFootprint.overlaps(-1, -1, 1, 0, 0), "area footprint straddles parcel");
      require(!WorkFootprint.overlaps(-1, -1, 1, 1, 0), "nearby detached parcel");
      require(!WorkFootprint.overlaps(-1, -1, 0, 0, 0), "depot is not a padded area");
      require(WorkFootprint.overlaps(16, 31, 16, 2, 2), "positive corner boundary");

      // Exhaustively cross-check rectangle intersection near zero and signed chunk boundaries.
      for (int x = -18; x <= 18; x++) for (int z = -18; z <= 18; z++) {
         for (int r : new int[]{0, 2, 16}) for (int cx = -3; cx <= 3; cx++) for (int cz = -3; cz <= 3; cz++) {
            boolean overlaps = Math.max(x-r, 16*cx) <= Math.min(x+r, 16*cx+15)
                  && Math.max(z-r, 16*cz) <= Math.min(z+r, 16*cz+15);
            require(WorkFootprint.overlaps(x, z, r, cx, cz) == overlaps, "geometry oracle");
         }
      }
      System.out.println("TERRITORIAL_WORK_FOOTPRINT_PASS");
   }

   private static void require(boolean value, String expectation) {
      if (!value) throw new AssertionError(expectation);
   }
}
