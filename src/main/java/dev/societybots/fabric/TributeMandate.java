package dev.societybots.fabric;

import dev.societybots.core.LordEconomy;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

/** Finite, human-approved household grants. BankMod owns authorization and revocation.
 * The companion currently exposes no ledger interval query: unavailable income never becomes a debit. */
final class TributeMandate implements LordEconomy.Bank {
 private final MinecraftServer server;
 private final ServerPlayerEntity approver;
 private final BigDecimal cap;
 private TributeMandate(MinecraftServer server,ServerPlayerEntity approver,BigDecimal cap){this.server=server;this.approver=approver;this.cap=cap;}
 static LordEconomy.Mandate activate(MinecraftServer server,LordEconomy.Mandate mandate,ServerPlayerEntity approver,BigDecimal cap) {
  return LordEconomy.activate(mandate,new TributeMandate(server,approver,cap));
 }
 static LordEconomy.Mandate leave(MinecraftServer server,LordEconomy.Mandate mandate) {
  return LordEconomy.leave(mandate,new TributeMandate(server,null,null));
 }
 public boolean create(LordEconomy.Mandate m) {
  if(!server.isOnThread()||!LiveHiring.human(approver)||approver.getServer()!=server
   ||!m.vassal().equals(approver.getUuid())||cap==null||cap.signum()<=0||cap.scale()>0
   ||server.getOverworld().getTime()>=Math.addExact(m.started(),m.period()))return false;
  return HouseholdBank.authorize(approver,m.id(),m.liege(),"note",cap,cap,Math.addExact(m.started(),m.period()));
 }
 public boolean revoke(LordEconomy.Mandate m) {
  var owner=server.getPlayerManager().getPlayer(m.vassal());
  return server.isOnThread()&&LiveHiring.human(owner)&&HouseholdBank.revokeDismissedContract(owner,m.id());
 }
 public Optional<BigDecimal> netInflow(UUID account,long start,long end){return Optional.empty();}
 public LordEconomy.Receipt receipt(LordEconomy.Due due){return LordEconomy.Receipt.UNKNOWN;}
 public LordEconomy.Receipt pay(LordEconomy.Due due){return LordEconomy.Receipt.UNKNOWN;}
}
