package dev.jdguo.land.api;

import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

/** Existing companion signatures, for offline reflection tests only. */
public final class LandApi {
 public record Claim(UUID owner, String ownerName) {}
 public record Permit(UUID owner, UUID worker, String dimension, BlockPos min, BlockPos max, long expiresAtTick) {}
 public static final Map<String,Permit> permits=new HashMap<>();
 public static final Set<String> ended=new HashSet<>();
 public static final Set<String> refusedRevocations=new HashSet<>();
 public static final Map<String,Claim> claims=new HashMap<>();
 public static int transfers,grants;
 public static boolean transferSucceeds=true,recordsBuyer=true;
 public static void reset() { permits.clear();ended.clear();refusedRevocations.clear();claims.clear();transfers=0;grants=0;transferSucceeds=true;recordsBuyer=true; }
 private static String key(String dimension,int x,int z) { return dimension+":"+x+":"+z; }
 public static void claim(String dimension,int x,int z,UUID owner) { claim(dimension,x,z,owner,null); }
 public static void claim(String dimension,int x,int z,UUID owner,String ownerName) { claims.put(key(dimension,x,z),new Claim(owner,ownerName)); }
 public static Claim claimAt(MinecraftServer server,String dimension,int x,int z) { return claims.get(key(dimension,x,z)); }
 public static Object transferIndependentSingleChunkPeaceful(MinecraftServer server,UUID actor,UUID seller,UUID buyer,String buyerName,String dimension,int x,int z,String reference) {
  transfers++;dev.jdguo.bank.api.MarketSettlement.events.add("land");
  if(transferSucceeds&&recordsBuyer) claim(dimension,x,z,buyer);
  return transferSucceeds?"SUCCESS":"BLOCKED";
 }
 public static boolean grantConstructionPermit(MinecraftServer server,String id,UUID owner,UUID worker,String dimension,BlockPos min,BlockPos max,long expiresAtTick,String reference) {
  grants++;
  if(permits.containsKey(id)||ended.contains(id)) return false;
  permits.put(id,new Permit(owner,worker,dimension,min,max,expiresAtTick)); return true;
 }
 public static boolean revokeConstructionPermit(MinecraftServer server,String id,String reason) {
  if(refusedRevocations.contains(id)) return false;
  permits.remove(id);ended.add(id);return true;
 }
 public static boolean allowsConstructionPlacement(ServerWorld world,UUID worker,BlockPos pos) {
  return permits.values().stream().anyMatch(p->p.worker().equals(worker)
   && (world==null || p.dimension().equals(world.getRegistryKey().getValue().toString()) && world.getTime()<p.expiresAtTick())
   && pos.getX()>=p.min().getX() && pos.getX()<=p.max().getX() && pos.getY()>=p.min().getY() && pos.getY()<=p.max().getY()
   && pos.getZ()>=p.min().getZ() && pos.getZ()<=p.max().getZ());
 }
}
