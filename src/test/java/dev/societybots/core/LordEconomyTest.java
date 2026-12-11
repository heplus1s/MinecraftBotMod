package dev.societybots.core;
import static dev.societybots.core.LordEconomy.*;import java.math.*;import java.util.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.params.ParameterizedTest;import org.junit.jupiter.params.provider.ValueSource;import static org.junit.jupiter.api.Assertions.*;
class LordEconomyTest {
 final UUID vassal=UUID.randomUUID(),lord=UUID.randomUUID();
 class Bank implements LordEconomy.Bank {
  BigDecimal net=BigDecimal.valueOf(100),cash=BigDecimal.valueOf(100),received=BigDecimal.ZERO;int creates,revokes,posts;boolean ready=true;
  final Map<UUID,Receipt> receipts=new HashMap<>();
  public boolean create(Mandate m){creates++;return ready;}public boolean revoke(Mandate m){revokes++;return ready;}
  public Optional<BigDecimal> netInflow(UUID account,long start,long end){return ready?Optional.of(net):Optional.empty();}
  public Receipt receipt(Due d){return receipts.getOrDefault(d.operation(),Receipt.NOT_FOUND);}
  public Receipt pay(Due d){posts++;if(cash.compareTo(d.amount())<0){receipts.put(d.operation(),Receipt.DECLINED);return Receipt.DECLINED;}cash=cash.subtract(d.amount());received=received.add(d.amount());receipts.put(d.operation(),Receipt.PAID);return Receipt.PAID;}
 }
 @Test void pledgeCreatesMandateAndLeaveRevokesIt() {
  var bank=new Bank();var m=pledge(vassal,lord,10,24000,0);assertEquals(Status.PENDING,m.status());m=activate(m,bank);assertEquals(Status.ACTIVE,m.status());assertEquals(1,bank.creates);
  m=activate(m,bank);assertEquals(1,bank.creates);m=leave(m,bank);assertEquals(Status.REVOKED,m.status());leave(m,bank);assertEquals(1,bank.revokes);
  assertTrue(due(m,0,24000,bank).isEmpty());
 }
 @ParameterizedTest @ValueSource(ints={-1,0,4,16,100}) void ratesOutsideFiveToFifteenFailClosed(int rate){assertThrows(IllegalArgumentException.class,()->pledge(vassal,lord,rate,10,0));}
 @ParameterizedTest @ValueSource(ints={5,10,15}) void ratesUseActualPeriodNetInflowAndNeverMint(int rate){
  var bank=new Bank();var m=activate(pledge(vassal,lord,rate,24000,0),bank);var d=due(m,0,24000,bank).orElseThrow();
  assertEquals(BigDecimal.valueOf(rate),d.amount());var before=bank.cash.add(bank.received);assertEquals(Receipt.PAID,settle(d,bank));assertEquals(before,bank.cash.add(bank.received));assertEquals(Receipt.PAID,settle(d,bank));assertEquals(1,bank.posts);
 }
 @ParameterizedTest @ValueSource(ints={-100,0,1,6}) void emptyNegativeAndSubUnitNetInflowNeverPosts(int net){var bank=new Bank();bank.net=BigDecimal.valueOf(net);var m=activate(pledge(vassal,lord,10,10,0),bank);assertTrue(due(m,0,10,bank).isEmpty());assertEquals(0,bank.posts);}
 @Test void missingBankDoesNotActivateInventAnIncomeOrPretendRevocationSucceeded(){var bank=new Bank();bank.ready=false;var m=pledge(vassal,lord,10,10,0);assertEquals(Status.PENDING,activate(m,bank).status());assertEquals(Status.REVOKING,leave(m,bank).status());assertTrue(due(m.status(Status.ACTIVE),0,10,bank).isEmpty());}
 @Test void unknownReceiptAndDeclineNeverRetriesDebit(){var bank=new Bank();var m=activate(pledge(vassal,lord,10,10,0),bank);var d=due(m,0,10,bank).orElseThrow();for(var receipt:List.of(Receipt.UNKNOWN,Receipt.DECLINED,Receipt.PAID)){bank.receipts.put(d.operation(),receipt);assertEquals(receipt,settle(d,bank));}assertEquals(0,bank.posts);}
 @Test void periodsMustBeCompleteAndAlignedAndReplayKeepsSamePaymentId(){var bank=new Bank();var m=activate(pledge(vassal,lord,10,10,3),bank);assertTrue(due(m,3,12,bank).isEmpty());assertTrue(due(m,4,14,bank).isEmpty());assertTrue(due(m,0,10,bank).isEmpty());assertEquals(due(m,3,13,bank),due(m,3,20,bank));assertNotEquals(due(m,3,13,bank).orElseThrow().operation(),due(m,13,23,bank).orElseThrow().operation());}
 @Test void bucketPriorityAndSumAlwaysMatchActualBankCash(){for(int cash=0;cash<250;cash++){var b=buckets(BigDecimal.valueOf(cash),BigDecimal.valueOf(50),BigDecimal.valueOf(100));assertEquals(BigDecimal.valueOf(cash),b.total());assertEquals(BigDecimal.valueOf(Math.min(50,cash)),b.payrollReserve());assertEquals(BigDecimal.valueOf(Math.min(100,Math.max(0,cash-50))),b.expansion());assertEquals(BigDecimal.valueOf(Math.max(0,cash-150)),b.fortification());}}
 @Test void selfUseAndCommittedStockAreReservedBeforeSurplusSale(){assertEquals(8,surplus(64,32,16,8));assertEquals(0,surplus(30,32,0,8));assertEquals(0,surplus(64,32,32,8));assertThrows(IllegalArgumentException.class,()->surplus(3,-1,0,8));}
 @Test void scheduleRotatesAllThreeProductionKinds(){assertEquals(Set.of(Work.MINING,Work.LUMBER,Work.FARMING),Set.of(schedule(4,0),schedule(4,1),schedule(4,2)));}
}
