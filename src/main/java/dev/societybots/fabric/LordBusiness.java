package dev.societybots.fabric;
import dev.societybots.core.LordEconomy;
import dev.societybots.core.TributeSnapshots;
import java.math.BigDecimal;
import java.util.*;
import dev.societybots.core.ShopOutputSale;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.PersistentState;

/** BotMod-only business statistics. Cash is sampled from BankMod, never set or credited here. */
final class LordBusiness extends PersistentState {
 static final class Stats {
  BigDecimal grossSales=BigDecimal.ZERO;long sales;
  LordEconomy.Buckets buckets=new LordEconomy.Buckets(BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO);
  boolean bankVerified,marketUncertain;
 }
 private final Map<UUID,Stats> stats=new LinkedHashMap<>();
 // ACTIVE means BankMod accepted an actual finite grant. Payments require two observed balances.
 private final Map<UUID,LordEconomy.Mandate> tributeIntents=new LinkedHashMap<>();
 private final Map<UUID,TributeSnapshots> tributeSnapshots=new LinkedHashMap<>();
 private static LordBusiness get(MinecraftServer s){return s.getOverworld().getPersistentStateManager().getOrCreate(LordBusiness::read,LordBusiness::new,"societybots_lord_business");}
 static void install(){ServerTickEvents.END_SERVER_TICK.register(server->{var state=get(server);
  settleTributes(server,state,server.getOverworld().getTime());
  if(server.getTicks()%100!=0)return;
  for(var bot:server.getPlayerManager().getPlayerList())if(LiveNobility.mayLead(server,bot.getUuid())){
   var row=state.stats.computeIfAbsent(bot.getUuid(),k->new Stats());var cash=VillageSettlements.titleSavings(server,bot.getUuid());var reserve=VillageSettlements.titleReserve(server,bot.getUuid());
   row.bankVerified=cash!=null&&reserve!=null;
   if(row.bankVerified)row.buckets=LordEconomy.buckets(cash.max(BigDecimal.ZERO),reserve.max(BigDecimal.ZERO),BigDecimal.valueOf(500));
   int workerSlot=0;
   for(var worker:LordProduction.workers(bot)) {
    var work=LordEconomy.schedule(Math.floorDiv(server.getOverworld().getTimeOfDay(),24000),workerSlot++);
    LordProduction.dispatch(bot,worker,work);
   }
   sellSurplus(bot);
  }
  try { syncFealty(server,state,LiveDiplomacy.fealty(server),server.getOverworld().getTime(),null); } catch(IllegalStateException unavailable) { /* Retain prior intent on read failure. */ }
  state.markDirty();
 });}
 private static void settleTributes(MinecraftServer server,LordBusiness state,long now){
  for(var m:state.tributeIntents.values()){
   if(m.status()!=LordEconomy.Status.ACTIVE||now<m.started()+m.period()||now>=TributeMandate.expires(m))continue;
   var snapshots=state.tributeSnapshots.computeIfAbsent(m.id(),id->new TributeSnapshots());
   int observed=snapshots.balances().size();
   var bank=TributeMandate.connect(server,m,snapshots);
   var due=LordEconomy.due(m,m.started(),now,bank);
   if(snapshots.balances().size()!=observed)state.markDirty();
   // The boundary sample is taken every tick; uncertain receipts are reconciled at the usual cadence.
   if(now==m.started()+m.period()||server.getTicks()%100==0)due.ifPresent(payment->LordEconomy.settle(payment,bank));
  }
 }
 private static void syncFealty(MinecraftServer server,LordBusiness state,Map<UUID,UUID> live,long now,ServerPlayerEntity consent){
  for(var entry:List.copyOf(state.tributeIntents.entrySet())) {
   var m=entry.getValue();
   if(!m.liege().equals(live.get(entry.getKey()))||m.status()==LordEconomy.Status.REVOKING
     ||m.status()==LordEconomy.Status.ACTIVE&&now>=TributeMandate.expires(m))
    state.tributeIntents.put(entry.getKey(),TributeMandate.leave(server,m));
  }
  for(var e:live.entrySet()){
   var prior=state.tributeIntents.get(e.getKey());
   if(prior==null||prior.status()==LordEconomy.Status.REVOKED){
    if(prior!=null)state.tributeSnapshots.remove(prior.id());
    prior=LordEconomy.pledge(e.getKey(),e.getValue(),10,24000,now);
   }
   if(prior.liege().equals(e.getValue())&&prior.status()==LordEconomy.Status.PENDING)
    prior=TributeMandate.activate(server,prior,consent,BigDecimal.ONE,state.tributeSnapshots.computeIfAbsent(prior.id(),id->new TributeSnapshots()));
   state.tributeIntents.put(e.getKey(),prior);
  }
 }
 /** Called only after the diplomacy ledger committed; accepting another account's pledge cannot approve its money. */
 static void fealtyChanged(MinecraftServer server,ServerPlayerEntity consent) {
  try {
   var state=get(server);syncFealty(server,state,LiveDiplomacy.fealty(server),server.getOverworld().getTime(),consent);state.markDirty();
  } catch(IllegalStateException unavailable) {
   org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Fealty committed; tribute reconciliation will retry",unavailable);
  }
 }
 static String approveTribute(ServerPlayerEntity owner,BigDecimal cap) {
  if(!LiveHiring.human(owner))throw new IllegalArgumentException("live human account owner required");
  var server=owner.getServer();var state=get(server);var live=LiveDiplomacy.fealty(server);
  syncFealty(server,state,live,server.getOverworld().getTime(),null);
  var m=state.tributeIntents.get(owner.getUuid());
  if(m==null||!m.liege().equals(live.get(owner.getUuid()))||m.status()!=LordEconomy.Status.PENDING)throw new IllegalArgumentException("pending current fealty mandate required");
  m=TributeMandate.activate(server,m,owner,cap,state.tributeSnapshots.computeIfAbsent(m.id(),id->new TributeSnapshots()));state.tributeIntents.put(owner.getUuid(),m);state.markDirty();
  return "Tribute="+m.status()+" rate="+m.percent()+"% period="+m.period()+" cap="+cap+" note; periodEnd="+(m.started()+m.period())+" expires="+TributeMandate.expires(m)+". Base: positive household balance snapshot delta.";
 }
 // Loading the persisted business ledger does not require initializing the gameplay item registry.
 private static final class Outputs {
  static final List<Item> ITEMS=List.of(Items.COAL,Items.RAW_IRON,Items.RAW_COPPER,Items.COBBLESTONE,Items.COBBLED_DEEPSLATE,
   Items.OAK_LOG,Items.SPRUCE_LOG,Items.BIRCH_LOG,Items.JUNGLE_LOG,Items.ACACIA_LOG,Items.DARK_OAK_LOG,Items.MANGROVE_LOG,Items.CHERRY_LOG,Items.WHEAT);
 }
 private static int count(ServerPlayerEntity actor,Item item){int count=0;for(int i=0;i<36;i++){var s=actor.getInventory().getStack(i);if(s.isOf(item)&&!s.hasNbt())count+=s.getCount();}return count;}
 static void pickup(ServerWorld world,UUID owner,BlockPos depot) {
  var lord=world.getServer().getPlayerManager().getPlayer(owner);
  if(lord==null||lord.getServerWorld()!=world||!LiveNobility.mayLead(world.getServer(),owner)||!depot.isWithinDistance(lord.getPos(),3))return;
  for(var item:Outputs.ITEMS) {
   // Leave self-use and committed building stock in the actual depot before collecting one batch.
   int stock=LightWork.count(world,depot,p->LightWork.ownerWorksite(world,owner,p),s->s.isOf(item)&&!s.hasNbt());
   int qty=dev.societybots.core.LordEconomy.surplus(stock,32,BlueprintProjects.committedMaterial(world,owner,item),8);
   if(qty==0)continue;
   var stack=LightWork.take(world,depot,p->LightWork.ownerWorksite(world,owner,p),s->s.isOf(item)&&!s.hasNbt(),qty);
   lord.getInventory().insertStack(stack);
   if(!stack.isEmpty()) {LightWork.put(world,depot,p->LightWork.ownerWorksite(world,owner,p),stack);if(!stack.isEmpty())lord.dropItem(stack,false);}
   lord.getInventory().markDirty();return;
  }
 }
 private static void sellSurplus(ServerPlayerEntity lord) {
  var state=get(lord.getServer());var row=state.stats.computeIfAbsent(lord.getUuid(),id->new Stats());
  if(row.marketUncertain||!SocietyBotsMod.isRegisteredOrdinary(lord)||!FabricLoader.getInstance().isModLoaded("shopmod")||!WorldCounters.nearby(lord,dev.societybots.core.CounterVisit.Service.SHOP))return;
  for(var item:Outputs.ITEMS) {
   int held=count(lord,item);int qty=saleQuantity(lord,item,held,held,8);if(qty<4)continue;
   var result=ShopOutputSale.sell(true,()->WorldCounters.nearby(lord,dev.societybots.core.CounterVisit.Service.SHOP),lord.getUuid(),Registries.ITEM.getId(item).toString(),qty);
   if(result.sold())sold(lord,result.total());
   if(result.status().equals("API_UNAVAILABLE_OR_UNCERTAIN")){row.marketUncertain=true;state.markDirty();}
   if(!result.status().equals("QUOTE_REFUSED"))return;
  }
 }
 static void sold(ServerPlayerEntity lord,BigDecimal total){
  if(total==null||total.signum()<=0||!LiveNobility.mayLead(lord.getServer(),lord.getUuid()))return;
  var state=get(lord.getServer());var row=state.stats.computeIfAbsent(lord.getUuid(),k->new Stats());row.grossSales=row.grossSales.add(total);row.sales++;state.markDirty();
 }
 static int saleQuantity(ServerPlayerEntity bot,net.minecraft.item.Item item,int held,int observed,int batch){
  if(!LiveNobility.mayLead(bot.getServer(),bot.getUuid()))return Math.min(Math.min(held,observed),batch);
  int quota=item==net.minecraft.item.Items.COBBLESTONE||item==net.minecraft.item.Items.COBBLED_DEEPSLATE?32:item==net.minecraft.item.Items.RAW_IRON?8:4;
  return Math.min(observed,LordEconomy.surplus(held,quota,BlueprintProjects.committedMaterial(bot.getServerWorld(),bot.getUuid(),item),batch));
 }
 static String report(MinecraftServer server,UUID lord){var row=get(server).stats.get(lord);if(row==null)return "No verified lord business statistics.";
  var mandate=get(server).tributeIntents.get(lord);
  return "sales="+row.sales+" gross="+row.grossSales+" bankVerified="+row.bankVerified+" marketUncertain="+row.marketUncertain+" payrollReserve="+row.buckets.payrollReserve()+" expansion="+row.buckets.expansion()+" fortification="+row.buckets.fortification()+" tribute="+(mandate==null?"NONE":mandate.status())+" periodNetInflow=BALANCE_SNAPSHOT";}
 @Override public NbtCompound writeNbt(NbtCompound root){var rows=new NbtList();stats.forEach((id,s)->{var row=new NbtCompound();row.putUuid("id",id);row.putString("gross",s.grossSales.toPlainString());row.putLong("sales",s.sales);row.putBoolean("marketUncertain",s.marketUncertain);row.putString("payrollReserve",s.buckets.payrollReserve().toPlainString());row.putString("expansion",s.buckets.expansion().toPlainString());row.putString("fortification",s.buckets.fortification().toPlainString());rows.add(row);});root.put("stats",rows);
  var mandates=new NbtList();tributeIntents.forEach((id,m)->{var row=new NbtCompound();row.putUuid("id",m.id());row.putUuid("vassal",m.vassal());row.putUuid("liege",m.liege());row.putInt("rate",m.percent());row.putLong("period",m.period());row.putLong("started",m.started());row.putString("status",m.status().name());mandates.add(row);});root.put("tributeIntents",mandates);
  var snapshots=new NbtList();tributeSnapshots.forEach((id,history)->history.balances().forEach((boundary,balance)->{var row=new NbtCompound();row.putUuid("mandate",id);row.putLong("boundary",boundary);row.putString("balance",balance.toPlainString());snapshots.add(row);}));root.put("tributeSnapshots",snapshots);return root;}
 static LordBusiness read(NbtCompound root){var state=new LordBusiness();var rows=root.getList("stats",10);for(int i=0;i<rows.size();i++)try{var r=rows.getCompound(i);var s=new Stats();s.grossSales=new BigDecimal(r.getString("gross"));s.sales=r.getLong("sales");s.marketUncertain=r.getBoolean("marketUncertain");s.buckets=new LordEconomy.Buckets(new BigDecimal(r.getString("payrollReserve")),new BigDecimal(r.getString("expansion")),new BigDecimal(r.getString("fortification")));if(s.grossSales.signum()<0||s.sales<0)throw new IllegalArgumentException("stats");state.stats.put(r.getUuid("id"),s);}catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Invalid lord business row",invalid);}
  var mandates=root.getList("tributeIntents",10);for(int i=0;i<mandates.size();i++)try{var r=mandates.getCompound(i);var m=new LordEconomy.Mandate(r.getUuid("id"),r.getUuid("vassal"),r.getUuid("liege"),r.getInt("rate"),r.getLong("period"),r.getLong("started"),LordEconomy.Status.valueOf(r.getString("status")));state.tributeIntents.put(m.vassal(),m);}catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Invalid tribute intent",invalid);}
  var snapshots=root.getList("tributeSnapshots",10);for(int i=0;i<snapshots.size();i++)try{
   var r=snapshots.getCompound(i);if(!r.contains("boundary",NbtElement.LONG_TYPE)||!r.contains("balance",NbtElement.STRING_TYPE))continue;
   var id=r.getUuid("mandate");long boundary=r.getLong("boundary");
   var mandate=state.tributeIntents.values().stream().filter(m->m.id().equals(id)).findFirst();
   if(mandate.isEmpty()||boundary!=mandate.get().started()&&boundary!=Math.addExact(mandate.get().started(),mandate.get().period()))continue;
   state.tributeSnapshots.computeIfAbsent(id,key->new TributeSnapshots()).capture(boundary,new BigDecimal(r.getString("balance")));
  }catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Invalid tribute snapshot",invalid);}return state;}
}
