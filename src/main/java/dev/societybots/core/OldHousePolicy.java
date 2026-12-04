package dev.societybots.core;
import java.util.Random;
public final class OldHousePolicy {
 /** Probability of automatically offering the previous house after an upgrade: 25%. */
 public static final double AUTO_SALE_PROBABILITY = 0.25;
 private OldHousePolicy() {}
 public static boolean offer(Random random) { return random.nextDouble() < AUTO_SALE_PROBABILITY; }
 public static boolean singleChunk(int minX,int minZ,int maxX,int maxZ) {
  return minX <= maxX && minZ <= maxZ && (minX >> 4)==(maxX >> 4) && (minZ >> 4)==(maxZ >> 4);
 }
}
