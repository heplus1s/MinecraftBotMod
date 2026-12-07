package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import java.math.*;
import dev.jdguo.bank.api.ContractEscrow;
import dev.societybots.core.ProjectSettlement;
class HostedEscrowTest {
 @Test void resumeUsesSameReceiptAndCancellationRefundsRemainder() {
  var payer=UUID.randomUUID();var payee=UUID.randomUUID();var id="project:"+UUID.randomUUID();
  assertEquals("NONE",ContractCompanions.escrow(id));
  ContractCompanions.freeze(payer,payee,"note",BigInteger.valueOf(101),id);
  ContractCompanions.freeze(payer,payee,"note",BigInteger.valueOf(101),id);
  assertTrue(ContractCompanions.frozen(id,payer,payee,"note",BigInteger.valueOf(101)));
  assertFalse(ContractCompanions.frozen(id,UUID.randomUUID(),payee,"note",BigInteger.valueOf(101)));
  ContractCompanions.finish(id,false,ProjectSettlement.ratio(1,3));
  ContractCompanions.finish(id,false,ProjectSettlement.ratio(1,3));
  assertEquals("SETTLED",ContractCompanions.escrow(id));
  assertEquals(BigInteger.valueOf(33),ContractEscrow.status(id).released());
  assertEquals(BigInteger.valueOf(68),ContractEscrow.status(id).refunded());
 }
 @Test void completionReleasesFullAmount() {
  String id="project:"+UUID.randomUUID();ContractCompanions.freeze(UUID.randomUUID(),UUID.randomUUID(),"note",BigInteger.TEN,id);
  ContractCompanions.finish(id,true,BigDecimal.ONE);
  assertEquals("RELEASED",ContractCompanions.escrow(id));assertEquals(BigInteger.TEN,ContractEscrow.status(id).released());
 }
}
