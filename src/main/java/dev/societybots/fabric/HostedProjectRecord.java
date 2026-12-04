package dev.societybots.fabric;
import java.math.BigInteger;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
/** Durable companion receipt identity; runtime readiness is deliberately revalidated. */
record HostedProjectRecord(UUID project,UUID owner,UUID foreman,UUID employment,String escrow,BigInteger amount,String currency,boolean cancelled,long expiresAtTick) {
 HostedProjectRecord {
  if(expiresAtTick<=0||!escrow.equals("botmod:project:"+project)||amount.signum()<=0||amount.bitLength()>63||!currency.matches("[a-z0-9_]{1,32}")) throw new IllegalArgumentException("invalid hosted receipt");
 }
 void write(NbtCompound row) {
  row.putLong("expiresAtTick",expiresAtTick);row.putBoolean("hosted",true);row.putBoolean("cancelled",cancelled);row.putString("escrow",escrow);row.putString("amount",amount.toString());row.putString("currency",currency);
 }
 static HostedProjectRecord read(NbtCompound row) {
  return new HostedProjectRecord(row.getUuid("id"),row.getUuid("owner"),row.getUuid("foreman"),row.getUuid("contract"),row.getString("escrow"),new BigInteger(row.getString("amount")),row.getString("currency"),row.getBoolean("cancelled"),row.getLong("expiresAtTick"));
 }
 String permit(UUID worker) { return escrow+":permit:"+worker; }
}
