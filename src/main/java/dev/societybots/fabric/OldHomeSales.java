package dev.societybots.fabric;
import java.util.*;
import java.math.BigInteger;
import java.io.IOException;
import dev.societybots.core.OldHousePolicy;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.*;
import net.minecraft.world.PersistentState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
/** Durable paid offers; LandMod authorizes the final peaceful deed transfer. */
final class OldHomeSales extends PersistentState {
 record Offer(UUID id,UUID owner,BlockPos min,BlockPos max,int tier,String status) {}
 final Map<UUID,Offer> offers = new LinkedHashMap<>();
 final Map<UUID,OldHomeSettlement.Payment> payments = new LinkedHashMap<>();
 static OldHomeSales get(ServerWorld world) { return world.getPersistentStateManager().getOrCreate(OldHomeSales::read,OldHomeSales::new,"societybots_old_home_sales"); }
 static UUID remember(ServerWorld world,UUID owner,int tier,List<BlueprintCatalog.Cell> cells) {
  return get(world).remember(owner,tier,cells);
 }
 UUID remember(UUID owner,int tier,List<BlueprintCatalog.Cell> cells) {
  if(cells.isEmpty()) throw new IllegalArgumentException("旧房没有方块记录");
  BlockPos min = new BlockPos(cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(),cells.stream().mapToInt(c->c.pos().getY()).min().orElseThrow(),cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow());
  BlockPos max = new BlockPos(cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(),cells.stream().mapToInt(c->c.pos().getY()).max().orElseThrow(),cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow());
  for(var o:offers.values()) if(o.owner().equals(owner) && o.min().equals(min) && o.max().equals(max)) {
   if(tier>o.tier() && !o.status().equals("SOLD") && !payments.containsKey(o.id())) {
    offers.put(o.id(),new Offer(o.id(),owner,min,max,tier,o.status())); markDirty();
   }
   return o.id();
  }
  var id=UUID.randomUUID(); offers.put(id,new Offer(id,owner,min,max,tier,"UPGRADE_PENDING")); markDirty(); return id;
 }
 static boolean reserved(ServerWorld world,BlockPos pos) {
  return get(world).offers.values().stream().anyMatch(o -> !o.status().equals("SOLD") && pos.getX()>=o.min().getX() && pos.getX()<=o.max().getX() && pos.getY()>=o.min().getY() && pos.getY()<=o.max().getY() && pos.getZ()>=o.min().getZ() && pos.getZ()<=o.max().getZ());
 }
 static void completed(ServerWorld world,UUID owner) {
  var state=get(world);
  state.evaluate(owner,VillageSettlements.settledHome(world,owner)!=null,o->eligibility(world,o),false,()->OldHousePolicy.offer(new Random()));
 }
 int evaluate(UUID owner,boolean completedMain,java.util.function.Function<Offer,String> check,boolean manual,java.util.function.BooleanSupplier automaticOffer) {
  if(!completedMain) return 0;
  int listed=0;
  for(var o:List.copyOf(offers.values())) if(o.owner().equals(owner) && !o.status().equals("SOLD")
    && !o.status().equals("SETTLEMENT_INVALID") && !payments.containsKey(o.id())
    && (manual || o.status().equals("UPGRADE_PENDING"))) {
   String result=check.apply(o);
   if(result.equals("OK")) result=manual || automaticOffer.getAsBoolean()?"LISTED":"UNSOLD_PROBABILITY";
   update(o,result); if(result.equals("LISTED")) listed++;
  }
  return listed;
 }
 static int evaluate(ServerPlayerEntity owner) {
  var world=owner.getServerWorld(); var state=get(world);
  int listed=state.evaluate(owner.getUuid(),VillageSettlements.settledHome(world,owner.getUuid())!=null,o->eligibility(world,o),true,()->true);
  world.getPersistentStateManager().save(); return listed;
 }
 /** Register only a physically complete, owned catalog house; command input alone is not evidence. */
 static String evaluate(ServerPlayerEntity owner,String template,BlockPos origin) {
  var world=owner.getServerWorld();
  if(VillageSettlements.settledHome(world,owner.getUuid())==null) return "NEW_HOME_REQUIRED";
  var house=VillageSettlements.verifiedHome(world,owner.getUuid(),template,origin);
  if(house==null) return "COMPLETED_OWNED_HOME_REQUIRED";
  var id=remember(world,owner.getUuid(),house.tier(),house.queue());
  String result=list(owner,id); world.getPersistentStateManager().save(); return id+" "+result;
 }
 static void tick(ServerWorld world) {
  var state=get(world);
  for(var id:List.copyOf(state.payments.keySet())) {
   var o=state.offers.get(id);
   if(o!=null) state.recover(world,o);
  }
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
  if(o==null||!o.owner().equals(owner.getUuid())||o.status().equals("SOLD")) return "NO_ELIGIBLE_OLD_HOME";
  if(state.payments.containsKey(id)) return "SETTLEMENT_EXISTS:"+state.payments.get(id).phase();
  if(o.status().equals("SETTLEMENT_INVALID")) return "SETTLEMENT_INVALID";
  String status=eligibility(owner.getServerWorld(),o); if(status.equals("OK")) status="LISTED";
  state.update(o,status); owner.getServerWorld().getPersistentStateManager().save(); return status;
 }
 static String eligibility(ServerWorld world,Offer o) {
  String footprint=footprintEligibility(o,VillageSettlements.settledHome(world,o.owner())!=null,sharesCurrent(world,o));
  if(!footprint.equals("OK")) return footprint;
  try {
   if(VillageLandPurchases.homesteadChunk(world,o.owner(),o.min().getX()>>4,o.min().getZ()>>4)) return "CONTIGUOUS_HOMESTEAD";
  } catch(IOException|RuntimeException unavailable) { return "API_UNAVAILABLE_OR_UNCERTAIN"; }
  return OldHomeDeeds.check(world.getServer(),world.getRegistryKey().getValue().toString(),o.owner(),o.min().getX()>>4,o.min().getZ()>>4);
 }
 static String footprintEligibility(Offer o,boolean completedMain,boolean sharesMainChunk) {
  if(!single(o)) return "NOT_SINGLE_CHUNK";
  if(o.tier()<0||o.tier()>1) return "NOT_LOW_LEVEL";
  if(!completedMain) return "NEW_HOME_REQUIRED";
  return sharesMainChunk?"CURRENT_HOME_SHARES_CHUNK":"OK";
 }
 // Buyer explicitly accepts an owner-listed offer at the existing single-chunk claim price.
 static String accept(ServerPlayerEntity buyer,UUID id) {
  var world=buyer.getServerWorld(); var state=get(world); var o=state.offers.get(id);
  var payment=state.payments.get(id);
  if(o!=null&&payment!=null) return payment.buyer().equals(buyer.getUuid())?state.recover(world,o):"SETTLEMENT_LOCKED";
  if(o==null||!o.status().equals("LISTED")||o.owner().equals(buyer.getUuid())) return "NOT_LISTED";
  String blocked=eligibility(world,o);
  if(!blocked.equals("OK")) { state.update(o,blocked); return blocked; }
  BigInteger amount;
  try {
   amount=ClaimPrices.singleChunk(ClaimPrices.settings(FabricLoader.getInstance().getConfigDir()));
  } catch(IOException|RuntimeException invalid) { return "PRICE_UNAVAILABLE"; }
  String result=OldHomeSettlement.sell(id,o.owner(),buyer.getUuid(),amount,()->eligibility(world,o),
   ()->OldHomeDeeds.transfer(world.getServer(),world.getRegistryKey().getValue().toString(),o.owner(),buyer.getUuid(),buyer.getGameProfile().getName(),o.min().getX()>>4,o.min().getZ()>>4,id),
   phase->state.checkpoint(world,o,buyer.getUuid(),amount,phase));
  if(result.equals("SOLD")) return state.sold(world,o);
  // A failed/unconfirmed debit leaves the offer and seller bindings unchanged.
  if(!result.equals("PAYMENT_FAILED")&&!result.equals("PAYMENT_UNCERTAIN")) state.update(o,result);
  return result;
 }
 void checkpoint(ServerWorld world,Offer o,UUID buyer,BigInteger amount,OldHomeSettlement.Phase phase) {
  if(phase==null) payments.remove(o.id());
  else payments.put(o.id(),new OldHomeSettlement.Payment(buyer,amount,phase));
  markDirty();
  // Journal the parties/price before payment, deed or refund; retain uncertain operations.
  world.getPersistentStateManager().save();
 }
 String recover(ServerWorld world,Offer o) {
  var payment=payments.get(o.id());
  if(payment.phase()==OldHomeSettlement.Phase.PAYING) {
   var receipt=OldHomePayments.receipt(OldHomeSettlement.payRef(o.id()));
   if(receipt==OldHomePayments.Result.UNKNOWN) return "PAYMENT_UNCERTAIN";
   if(receipt==OldHomePayments.Result.FAILED) { checkpoint(world,o,payment.buyer(),payment.amount(),null); return "PAYMENT_FAILED"; }
   checkpoint(world,o,payment.buyer(),payment.amount(),OldHomeSettlement.Phase.PAID);
   payment=payments.get(o.id());
  }
  if(payment.phase()==OldHomeSettlement.Phase.SOLD) return sold(world,o);
  if(payment.phase()==OldHomeSettlement.Phase.REFUNDED) {
   if(!o.status().equals("LAND_FAILED_REFUNDED")) update(o,"LAND_FAILED_REFUNDED");
   return "LAND_FAILED_REFUNDED";
  }
  if(payment.phase()==OldHomeSettlement.Phase.PAID) {
   if(OldHomeDeeds.confirmed(world.getServer(),world.getRegistryKey().getValue().toString(),payment.buyer(),o.min().getX()>>4,o.min().getZ()>>4)) {
    checkpoint(world,o,payment.buyer(),payment.amount(),OldHomeSettlement.Phase.SOLD); return sold(world,o);
   }
   checkpoint(world,o,payment.buyer(),payment.amount(),OldHomeSettlement.Phase.REFUND_PENDING);
  }
  var terms=payment;
  String result=OldHomeSettlement.refund(o.id(),o.owner(),terms.buyer(),terms.amount(),phase->checkpoint(world,o,terms.buyer(),terms.amount(),phase));
  update(o,result); return result;
 }
 String sold(ServerWorld world,Offer o) {
  update(o,"SOLD");
  try {
   TerritorialWorkInvalidation.invalidate(world,o.owner(),new net.minecraft.util.math.ChunkPos(o.min()));
   payments.remove(o.id()); markDirty(); world.getPersistentStateManager().save();
   return "SOLD";
  } catch(IOException|RuntimeException failure) {
   org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("SB_OLD_HOME sold deed awaits seller binding cleanup id={}",o.id(),failure);
   return "SOLD_CLEANUP_PENDING";
  }
 }
 String settlementStatus(UUID id) {
  var payment=payments.get(id); return payment==null?"": " payment="+payment.phase()+" price="+payment.amount()+" note";
 }
 public NbtCompound writeNbt(NbtCompound nbt) {
  var rows=new NbtList(); for(var o:offers.values()) { var row=new NbtCompound(); row.putUuid("id",o.id()); row.putUuid("owner",o.owner()); row.putLong("min",o.min().asLong()); row.putLong("max",o.max().asLong()); row.putInt("tier",o.tier()); row.putString("status",o.status());
   var payment=payments.get(o.id()); if(payment!=null) { row.putUuid("buyer",payment.buyer()); row.putString("price",payment.amount().toString()); row.putString("paymentPhase",payment.phase().name()); }
   rows.add(row); } nbt.put("offers",rows); return nbt;
 }
 static OldHomeSales read(NbtCompound nbt) {
  var state=new OldHomeSales(); var rows=nbt.getList("offers",10); for(int i=0;i<rows.size();i++) try { var r=rows.getCompound(i); var id=r.getUuid("id"); state.offers.put(id,new Offer(id,r.getUuid("owner"),BlockPos.fromLong(r.getLong("min")),BlockPos.fromLong(r.getLong("max")),r.getInt("tier"),r.getString("status")));
   if(r.containsUuid("buyer")) state.payments.put(id,new OldHomeSettlement.Payment(r.getUuid("buyer"),new BigInteger(r.getString("price")),OldHomeSettlement.Phase.valueOf(r.getString("paymentPhase"))));
  } catch(RuntimeException invalid) {
   var row=rows.getCompound(i);
   if(row.containsUuid("id")) { var existing=state.offers.get(row.getUuid("id")); if(existing!=null) state.update(existing,"SETTLEMENT_INVALID"); }
   org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("SB_OLD_HOME invalid saved offer",invalid);
  } return state;
 }
}
