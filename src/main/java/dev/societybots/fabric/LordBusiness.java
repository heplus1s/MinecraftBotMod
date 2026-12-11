package dev.societybots.fabric;
import dev.societybots.core.LordEconomy;
import java.math.BigDecimal;
import java.util.*;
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
  boolean bankVerified;
 }
 private final Map<UUID,Stats> stats=new LinkedHashMap<>();
 // Fealty intents are retained separately from Bank mandates. They cannot debit an account.
 private final Map<UUID,LordEconomy.Mandate> tributeIntents=new LinkedHashMap<>();
 private static LordBusiness get(MinecraftServer s){return s.getOverworld().getPersistentStateManager().getOrCreate(LordBusiness::read,LordBusiness::new,"societybots_lord_business");}
 static void install(){ServerTickEvents.END_SERVER_TICK.register(server->{if(server.getTicks()%100!=0)return;var state=get(server);
  for(var bot:server.getPlayerManager().getPlayerList())if(LiveNobility.mayLead(server,bot.getUuid())){
   var row=state.stats.computeIfAbsent(bot.getUuid(),k->new Stats());var cash=VillageSettlements.titleSavings(server,bot.getUuid());var reserve=VillageSettlements.titleReserve(server,bot.getUuid());
   row.bankVerified=cash!=null&&reserve!=null;
   if(row.bankVerified)row.buckets=LordEconomy.buckets(cash.max(BigDecimal.ZERO),reserve.max(BigDecimal.ZERO),BigDecimal.valueOf(500));
  }
  try { syncFealty(state,LiveDiplomacy.fealty(server),server.getOverworld().getTime()); } catch(IllegalStateException unavailable) { /* Retain prior intent on read failure. */ }
  state.markDirty();
 });}
 private static void syncFealty(LordBusiness state,Map<UUID,UUID> live,long now){
  for(var e:live.entrySet()){
   var prior=state.tributeIntents.get(e.getKey());
   if(prior==null||prior.status()==LordEconomy.Status.REVOKED)state.tributeIntents.put(e.getKey(),LordEconomy.pledge(e.getKey(),e.getValue(),10,24000,now));
   else if(!prior.liege().equals(e.getValue()))state.tributeIntents.put(e.getKey(),prior.status(LordEconomy.Status.REVOKING));
  }
  state.tributeIntents.replaceAll((id,m)->!live.containsKey(id)?m.status(LordEconomy.Status.REVOKING):m);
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
  return "sales="+row.sales+" gross="+row.grossSales+" bankVerified="+row.bankVerified+" payrollReserve="+row.buckets.payrollReserve()+" expansion="+row.buckets.expansion()+" fortification="+row.buckets.fortification()+" tribute=API_PENDING";}
 @Override public NbtCompound writeNbt(NbtCompound root){var rows=new NbtList();stats.forEach((id,s)->{var row=new NbtCompound();row.putUuid("id",id);row.putString("gross",s.grossSales.toPlainString());row.putLong("sales",s.sales);row.putString("payrollReserve",s.buckets.payrollReserve().toPlainString());row.putString("expansion",s.buckets.expansion().toPlainString());row.putString("fortification",s.buckets.fortification().toPlainString());rows.add(row);});root.put("stats",rows);
  var mandates=new NbtList();tributeIntents.forEach((id,m)->{var row=new NbtCompound();row.putUuid("id",m.id());row.putUuid("vassal",m.vassal());row.putUuid("liege",m.liege());row.putInt("rate",m.percent());row.putLong("period",m.period());row.putLong("started",m.started());row.putString("status",m.status().name());mandates.add(row);});root.put("tributeIntents",mandates);return root;}
 static LordBusiness read(NbtCompound root){var state=new LordBusiness();var rows=root.getList("stats",10);for(int i=0;i<rows.size();i++)try{var r=rows.getCompound(i);var s=new Stats();s.grossSales=new BigDecimal(r.getString("gross"));s.sales=r.getLong("sales");s.buckets=new LordEconomy.Buckets(new BigDecimal(r.getString("payrollReserve")),new BigDecimal(r.getString("expansion")),new BigDecimal(r.getString("fortification")));if(s.grossSales.signum()<0||s.sales<0)throw new IllegalArgumentException("stats");state.stats.put(r.getUuid("id"),s);}catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Invalid lord business row",invalid);}
  var mandates=root.getList("tributeIntents",10);for(int i=0;i<mandates.size();i++)try{var r=mandates.getCompound(i);var m=new LordEconomy.Mandate(r.getUuid("id"),r.getUuid("vassal"),r.getUuid("liege"),r.getInt("rate"),r.getLong("period"),r.getLong("started"),LordEconomy.Status.valueOf(r.getString("status")));state.tributeIntents.put(m.vassal(),m);}catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("Invalid tribute intent",invalid);}return state;}
}
