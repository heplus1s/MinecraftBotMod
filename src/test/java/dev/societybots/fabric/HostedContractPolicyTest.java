package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.UUID;
import dev.jdguo.land.api.LandApi;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostedContractPolicyTest {
 @Test void independentFormalBotOrLordCreatesOrderWithoutEmployment() {
  var first=HostedContractPolicy.create(true,true,false,false);
  assertNotNull(first);assertNotEquals(first,HostedContractPolicy.create(true,true,false,false));
  assertNotNull(HostedContractPolicy.create(false,false,true,false));
 }
 @Test void nonIndependentNonFormalAndBusyContractorsAreRefused() {
  assertThrows(IllegalArgumentException.class,()->HostedContractPolicy.create(true,false,false,false));
  assertThrows(IllegalArgumentException.class,()->HostedContractPolicy.create(false,true,false,false));
  assertThrows(IllegalArgumentException.class,()->HostedContractPolicy.create(false,false,false,false));
  assertThrows(IllegalArgumentException.class,()->HostedContractPolicy.create(true,true,false,true));
  assertThrows(IllegalArgumentException.class,()->HostedContractPolicy.create(false,false,true,true));
 }
 @Test void orderStillFreezesAndGrantsBoundedTemporaryPermitsThroughReflection() {
  UUID contract=HostedContractPolicy.create(true,true,false,false),owner=UUID.randomUUID(),bot=UUID.randomUUID(),worker=UUID.randomUUID();
  String escrow="botmod:project:"+contract,permit=escrow+":permit:"+worker;
  ContractCompanions.freeze(owner,bot,"note",BigInteger.valueOf(32),escrow);
  assertTrue(ContractCompanions.frozen(escrow,owner,bot,"note",BigInteger.valueOf(32)));
  var min=new BlockPos(0,64,0);var max=new BlockPos(8,70,8);
  assertTrue(ContractCompanions.grant(null,"minecraft:overworld",24000,permit,owner,worker,min,max));
  var granted=LandApi.permits.get(permit);
  assertEquals(owner,granted.owner());assertEquals(worker,granted.worker());assertEquals(min,granted.min());assertEquals(max,granted.max());assertEquals(24000,granted.expiresAtTick());
  assertTrue(ContractCompanions.revoke(null,permit,"cancelled"));assertFalse(LandApi.permits.containsKey(permit));
 }
}
