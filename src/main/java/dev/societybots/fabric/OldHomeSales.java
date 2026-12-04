package dev.societybots.fabric;
import java.util.*;
import dev.societybots.core.OldHousePolicy;
import net.minecraft.nbt.*;
import net.minecraft.world.PersistentState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.text.Text;
/** Durable offers; no blocks are removed. LandMod alone decides deed eligibility. */
final class OldHomeSales extends PersistentState {
 record Offer(UUID id,UUID owner,BlockPos min,BlockPos max,int tier,String status) {}
 final Map<UUID,Offer> offers = new LinkedHashMap<>();
 static OldHomeSales get(ServerWorld world) { return world.getPersistentStateManager().getOrCreate(OldHomeSales::read,OldHomeSales::new,"societybots_old_home_sales"); }
 static void remember(ServerWorld world,UUID owner,int tier,List<BlueprintCatalog.Cell> cells) {
  if(cells.isEmpty()) return;
  BlockPos min = new BlockPos(cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(),cells.stream().mapToInt(c->c.pos().getY()).min().orElseThrow(),cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow());
  BlockPos max = new BlockPos(cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(),cells.stream().mapToInt(c->c.pos().getY()).max().orElseThrow(),cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow());
  var state=get(world); var id=UUID.randomUUID(); state.offers.put(id,new Offer(id,owner,min,max,tier,"UPGRADE_PENDING")); state.markDirty();
 }
 static boolean reserved(ServerWorld world,BlockPos pos) {
  return get(world).offers.values().stream().anyMatch(o -> !o.status().equals("SOLD") && pos.getX()>=o.min().getX() && pos.getX()<=o.max().getX() && pos.getY()>=o.min().getY() && pos.getY()<=o.max().getY() && pos.getZ()>=o.min().getZ() && pos.getZ()<=o.max().getZ());
 }
 static void completed(ServerWorld world,UUID owner) {
  var state=get(world);
  for(var o:List.copyOf(state.offers.values())) if(o.owner().equals(owner)&&o.status().equals("UPGRADE_PENDING")) {
   state.update(o, !single(o)?"NOT_SINGLE_CHUNK":o.tier()>1?"NOT_LOW_LEVEL":sharesCurrent(world,o)?"CURRENT_HOME_SHARES_CHUNK":OldHousePolicy.offer(new Random())?"LISTED":"UNSOLD_PROBABILITY");
  }
 }
 static void tick(ServerWorld world) {
  var state=get(world);
  for(var o:List.copyOf(state.offers.values())) if(o.status().equals("UPGRADE_PENDING") && VillageSettlements.settledHome(world,o.owner())!=null) completed(world,o.owner());
 }
 static boolean sharesCurrent(ServerWorld world,Offer o) { return VillageSettlements.currentHomeUsesChunk(world,o.owner(),o.min().getX()>>4,o.min().getZ()>>4); }
 static boolean single(Offer o) { return OldHousePolicy.singleChunk(o.min().getX(),o.min().getZ(),o.max().getX(),o.max().getZ()); }
 void update(Offer o,String status) {
  offers.put(o.id(),new Offer(o.id(),o.owner(),o.min(),o.max(),o.tier(),status)); markDirty();
  org.slf4j.LoggerFactory.getLogger("SocietyBots").info("SB_OLD_HOME id={} owner={} status={} auto_sale_probability={}",o.id(),o.owner(),status,OldHousePolicy.AUTO_SALE_PROBABILITY);
 }
 static String list(ServerPlayerEntity owner,UUID id) {
  var state=get(owner.getServerWorld()); var o=state.offers.get(id);
  if(o==null||!o.owner().equals(owner.getUuid())||o.status().equals("SOLD")||o.status().equals("UPGRADE_PENDING")) return "NO_ELIGIBLE_OLD_HOME";
  String status=!single(o)?"NOT_SINGLE_CHUNK":o.tier()>1?"NOT_LOW_LEVEL":sharesCurrent(owner.getServerWorld(),o)?"CURRENT_HOME_SHARES_CHUNK":"LISTED"; state.update(o,status); return status;
 }
 // Buyer explicitly accepts an owner-listed offer. No invented price/payment API.
 static String accept(ServerPlayerEntity buyer,UUID id) {
  var world=buyer.getServerWorld(); var state=get(world); var o=state.offers.get(id);
  if(o==null||!o.status().equals("LISTED")||o.owner().equals(buyer.getUuid())) return "NOT_LISTED";
  if(!single(o)) { state.update(o,"NOT_SINGLE_CHUNK"); return "NOT_SINGLE_CHUNK"; }
  if(sharesCurrent(world,o)) { state.update(o,"CURRENT_HOME_SHARES_CHUNK"); return "CURRENT_HOME_SHARES_CHUNK"; }
  String result;
  try {
   var api=Class.forName("dev.jdguo.land.api.LandApi");
   Object reply=api.getMethod("transferIndependentSingleChunkPeaceful",net.minecraft.server.MinecraftServer.class,UUID.class,UUID.class,UUID.class,String.class,String.class,int.class,int.class,String.class)
    .invoke(null,world.getServer(),o.owner(),o.owner(),buyer.getUuid(),buyer.getGameProfile().getName(),world.getRegistryKey().getValue().toString(),o.min().getX()>>4,o.min().getZ()>>4,"botmod:old-home:"+id);
   // ClaimMap.Result is deliberately inspected, never assumed successful from a non-null reply.
   result=String.valueOf(reply);
   boolean success = buyer.getUuid().equals(WarLandBridge.recordedOwner(world.getServer(),world.getRegistryKey().getValue().toString(),o.min().getX()>>4,o.min().getZ()>>4));
   result=success?"SOLD":"BLOCKED:"+result;
  } catch(ReflectiveOperationException|LinkageError unavailable) { result="API_UNAVAILABLE_OR_UNCERTAIN"; }
  state.update(o,result); return result;
 }
 public NbtCompound writeNbt(NbtCompound nbt) {
  var rows=new NbtList(); for(var o:offers.values()) { var row=new NbtCompound(); row.putUuid("id",o.id()); row.putUuid("owner",o.owner()); row.putLong("min",o.min().asLong()); row.putLong("max",o.max().asLong()); row.putInt("tier",o.tier()); row.putString("status",o.status()); rows.add(row); } nbt.put("offers",rows); return nbt;
 }
 static OldHomeSales read(NbtCompound nbt) {
  var state=new OldHomeSales(); var rows=nbt.getList("offers",10); for(int i=0;i<rows.size();i++) try { var r=rows.getCompound(i); var id=r.getUuid("id"); state.offers.put(id,new Offer(id,r.getUuid("owner"),BlockPos.fromLong(r.getLong("min")),BlockPos.fromLong(r.getLong("max")),r.getInt("tier"),r.getString("status"))); } catch(RuntimeException invalid) { org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("SB_OLD_HOME invalid saved offer",invalid); } return state;
 }
}
