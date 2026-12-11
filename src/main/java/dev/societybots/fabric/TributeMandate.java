package dev.societybots.fabric;

import dev.societybots.core.LordEconomy;
import dev.societybots.core.TributeSnapshots;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

/** Finite, human-approved household grants; BotMod observes balances, BankMod owns all debits. */
final class TributeMandate implements LordEconomy.Bank {
 private static final long SETTLEMENT_WINDOW=200;
 private final MinecraftServer server;
 private final ServerPlayerEntity approver;
 private final BigDecimal cap;
 private final LordEconomy.Mandate mandate;
 private final TributeSnapshots snapshots;
 private TributeMandate(MinecraftServer server,LordEconomy.Mandate mandate,TributeSnapshots snapshots,ServerPlayerEntity approver,BigDecimal cap){
  this.server=server;this.mandate=mandate;this.snapshots=snapshots;this.approver=approver;this.cap=cap;
 }
 static TributeMandate connect(MinecraftServer server,LordEconomy.Mandate mandate,TributeSnapshots snapshots){return new TributeMandate(server,mandate,snapshots,null,null);}
 static long expires(LordEconomy.Mandate mandate){return Math.addExact(Math.addExact(mandate.started(),mandate.period()),SETTLEMENT_WINDOW);}
 static LordEconomy.Mandate activate(MinecraftServer server,LordEconomy.Mandate mandate,ServerPlayerEntity approver,BigDecimal cap,TributeSnapshots snapshots) {
  if(mandate.status()!=LordEconomy.Status.PENDING||!LiveHiring.human(approver)||!mandate.vassal().equals(approver.getUuid()))return mandate;
  // A pledge may have waited for consent. Only the actual activation tick is an opening boundary.
  var opening=new LordEconomy.Mandate(mandate.id(),mandate.vassal(),mandate.liege(),mandate.percent(),mandate.period(),server.getOverworld().getTime(),mandate.status());
  var bank=new TributeMandate(server,opening,snapshots,approver,cap);
  var active=LordEconomy.activate(opening,bank);
  if(active.status()==LordEconomy.Status.ACTIVE)bank.centralBalance(active.vassal()).ifPresent(balance->snapshots.capture(active.started(),balance));
  return active;
 }
 static LordEconomy.Mandate leave(MinecraftServer server,LordEconomy.Mandate mandate) {
  return LordEconomy.leave(mandate,new TributeMandate(server,mandate,null,null,null));
 }
 public boolean create(LordEconomy.Mandate m) {
  if(!server.isOnThread()||!LiveHiring.human(approver)||approver.getServer()!=server
   ||!m.vassal().equals(approver.getUuid())||cap==null||cap.signum()<=0||cap.scale()>0
   ||server.getOverworld().getTime()>=Math.addExact(m.started(),m.period()))return false;
  return HouseholdBank.authorize(approver,m.id(),m.liege(),"note",cap,cap,expires(m));
 }
 public boolean revoke(LordEconomy.Mandate m) {
  var owner=server.getPlayerManager().getPlayer(m.vassal());
  return server.isOnThread()&&LiveHiring.human(owner)&&HouseholdBank.revokeDismissedContract(owner,m.id());
 }
 public Optional<BigDecimal> netInflow(UUID account,long start,long end){
  if(!server.isOnThread()||!mandate.vassal().equals(account)||start!=mandate.started()||end!=Math.addExact(start,mandate.period()))return Optional.empty();
  long now=server.getOverworld().getTime();
  // Tick every world tick: never relabel a later balance as an unobserved historical boundary.
  if(now==end&&!snapshots.contains(end))centralBalance(account).ifPresent(balance->snapshots.capture(end,balance));
  return snapshots.netInflow(start,end,now);
 }
 private Optional<BigDecimal> centralBalance(UUID account){
  if(!server.isOnThread())return Optional.empty();
  var owner=server.getPlayerManager().getPlayer(account);var api=bankType();
  if(!LiveHiring.human(owner)||api==null)return Optional.empty();
  try {
   Object result=api.getMethod("centralBalance",ServerPlayerEntity.class,String.class,String.class,UUID.class)
    .invoke(null,owner,"societybots","household",account);
   if(result instanceof Optional<?> value&&value.orElse(null) instanceof String balance&&balance.matches("[0-9]{1,45}(\\.[0-9]{1,4})?"))
    return Optional.of(new BigDecimal(balance));
  }catch(ReflectiveOperationException|RuntimeException|LinkageError unavailable){ /* No sample, no debit. */ }
  return Optional.empty();
 }
 public LordEconomy.Receipt receipt(LordEconomy.Due due){return payment("paymentReceipt",due);}
 public LordEconomy.Receipt pay(LordEconomy.Due due){
  if(!server.isOnThread())return LordEconomy.Receipt.UNKNOWN;
  long now=server.getOverworld().getTime();
  if(now>=expires(mandate)||LordEconomy.due(mandate,due.start(),now,this).filter(due::equals).isEmpty())return LordEconomy.Receipt.DECLINED;
  return payment("postPayment",due);
 }
 private LordEconomy.Receipt payment(String method,LordEconomy.Due due){
  if(!server.isOnThread()||!mandate.id().equals(due.mandate())||!mandate.vassal().equals(due.from())||!mandate.liege().equals(due.to()))return LordEconomy.Receipt.UNKNOWN;
  var api=bankType();if(api==null)return LordEconomy.Receipt.UNKNOWN;
  try {
   Object outcome=api.getMethod(method,MinecraftServer.class,String.class,UUID.class,String.class,UUID.class,UUID.class,UUID.class,UUID.class,String.class,BigDecimal.class)
    .invoke(null,server,"societybots",due.from(),"household",due.from(),due.mandate(),due.operation(),due.to(),"note",due.amount());
   return mapReceipt(outcome);
  }catch(ReflectiveOperationException|RuntimeException|LinkageError unavailable){return LordEconomy.Receipt.UNKNOWN;}
 }
 static LordEconomy.Receipt mapReceipt(Object result){
  if(!(result instanceof Enum<?> outcome))return LordEconomy.Receipt.UNKNOWN;
  return switch(outcome.name()){
   case "PAID"->LordEconomy.Receipt.PAID;
   case "NOT_FOUND"->LordEconomy.Receipt.NOT_FOUND;
   case "INSUFFICIENT","DENIED","CONFLICT","DECLINED"->LordEconomy.Receipt.DECLINED;
   default->LordEconomy.Receipt.UNKNOWN;
  };
 }
 private static Class<?> bankType(){
  if(!FabricLoader.getInstance().isModLoaded("bankmod"))return null;
  try {
   var api=Class.forName("dev.jdguo.bank.api.ModuleAccounts");
   return Integer.valueOf(1).equals(api.getMethod("paymentProtocol").invoke(null))?api:null;
  }catch(ReflectiveOperationException|RuntimeException|LinkageError unavailable){return null;}
 }
}
