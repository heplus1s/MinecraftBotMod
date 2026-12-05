package dev.societybots.fabric;

import java.math.BigInteger;
import java.util.*;
import dev.jdguo.bank.api.MarketSettlement;
import dev.jdguo.land.api.LandApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class OldHomeSettlementTest {
 final UUID id=UUID.randomUUID(),seller=UUID.randomUUID(),buyer=UUID.randomUUID();
 final String dimension="minecraft:overworld";
 final List<OldHomeSettlement.Phase> phases=new ArrayList<>();
 @BeforeEach void reset() { MarketSettlement.reset();LandApi.reset();LandApi.claim(dimension,0,0,seller); }
 String sell(String blocked) throws Exception {
  return OldHomeSettlement.sell(id,seller,buyer,ClaimPrices.singleChunk(new Properties()),()->blocked,
   ()->OldHomeDeeds.transfer(null,dimension,seller,buyer,"buyer",0,0,id),phases::add);
 }
 @Test void usesExactlyOneConfiguredChunkAtDefault32(@TempDir Path config) throws Exception {
  assertEquals(BigInteger.valueOf(32),ClaimPrices.singleChunk(ClaimPrices.settings(config)));
  Files.writeString(config.resolve("societybots-homestead.properties"),"initialClaimPricePerChunk=47\n");
  assertEquals(BigInteger.valueOf(47),ClaimPrices.singleChunk(ClaimPrices.settings(config)));
 }
 @Test void invalidPricesFailClosed() {
  for(String price:List.of("0","-1","abc","99999999999999999999")) {
   var settings=new Properties();settings.setProperty("initialClaimPricePerChunk",price);
   assertThrows(java.io.IOException.class,()->ClaimPrices.singleChunk(settings));
  }
 }
 @Test void configuredSingleChunkAmountIsPassedUnmultipliedToBank() throws Exception {
  var settings=new Properties();settings.setProperty("initialClaimPricePerChunk","47");
  assertEquals("SOLD",OldHomeSettlement.sell(id,seller,buyer,ClaimPrices.singleChunk(settings),()->"OK",()->true,phases::add));
  assertEquals(BigInteger.valueOf(47),MarketSettlement.movements.get(0).amount());
 }
 @Test void paymentPrecedesLandAndSold() throws Exception {
  assertEquals("SOLD",sell("OK"));
  assertEquals(List.of("bank","land"),MarketSettlement.events);
  var pay=MarketSettlement.movements.get(0);
  assertEquals(buyer,pay.from());assertEquals(seller,pay.to());assertEquals("note",pay.currency());
  assertEquals(BigInteger.valueOf(32),pay.amount());assertEquals(OldHomeSettlement.payRef(id),pay.reference());
  assertEquals(List.of(OldHomeSettlement.Phase.PAYING,OldHomeSettlement.Phase.PAID,OldHomeSettlement.Phase.SOLD),phases);
  assertEquals(buyer,LandApi.claimAt(null,dimension,0,0).owner());
 }
 @Test void failedBankDoesNotCallLandOrMarkSold() throws Exception {
  MarketSettlement.paySucceeds=false;
  assertEquals("PAYMENT_FAILED",sell("OK"));assertEquals(0,LandApi.transfers);
  assertEquals(seller,LandApi.claimAt(null,dimension,0,0).owner());
  assertFalse(phases.contains(OldHomeSettlement.Phase.SOLD));assertNull(phases.get(phases.size()-1));
 }
 @Test void allBlockedKindsMoveNoMoney() throws Exception {
  for(String blocked:List.of("CONTIGUOUS_HOMESTEAD","NOT_SINGLE_CHUNK","CURRENT_HOME_SHARES_CHUNK","NOT_LOW_LEVEL"))
   assertEquals(blocked,sell(blocked));
  assertTrue(MarketSettlement.movements.isEmpty());assertEquals(0,LandApi.transfers);assertTrue(phases.isEmpty());
 }
 @Test void homesteadOrFourAdjacentIsRejectedBeforePayment() throws Exception {
  for(int[] offset:new int[][]{{-1,0},{1,0},{0,-1},{0,1}}) LandApi.claim(dimension,offset[0],offset[1],seller);
  assertEquals("CONTIGUOUS_HOMESTEAD",sell(OldHomeDeeds.check(null,dimension,seller,0,0)));
  assertTrue(MarketSettlement.movements.isEmpty());assertEquals(0,LandApi.transfers);
 }
 @Test void eachCardinalNeighborAndFourTogetherLeaveBothBalancesUnchanged() throws Exception {
  int[][] offsets={{-1,0},{1,0},{0,-1},{0,1}};
  for(int scenario=0;scenario<=4;scenario++) {
   reset(); MarketSettlement.balances.put(seller,BigInteger.valueOf(7)); MarketSettlement.balances.put(buyer,BigInteger.valueOf(100));
   var before=Map.copyOf(MarketSettlement.balances);
   for(int i=0;i<4;i++) if(scenario==4 || scenario==i) LandApi.claim(dimension,offsets[i][0],offsets[i][1],seller);
   assertEquals("CONTIGUOUS_HOMESTEAD",sell(OldHomeDeeds.check(null,dimension,seller,0,0)));
   assertEquals(before,MarketSettlement.balances); assertTrue(MarketSettlement.movements.isEmpty()); assertEquals(0,LandApi.transfers);
   assertEquals(seller,LandApi.claimAt(null,dimension,0,0).owner());
  }
 }
 @Test void landFailureRefundsSamePriceAndNeverSells() throws Exception {
  LandApi.transferSucceeds=false;
  assertEquals("LAND_FAILED_REFUNDED",sell("OK"));
  assertEquals(List.of("bank","land","refund"),MarketSettlement.events);
  var refund=MarketSettlement.movements.get(1);
  assertEquals(seller,refund.from());assertEquals(buyer,refund.to());assertEquals("note",refund.currency());
  assertEquals(MarketSettlement.movements.get(0).amount(),refund.amount());assertEquals(OldHomeSettlement.refundRef(id),refund.reference());
  assertFalse(phases.contains(OldHomeSettlement.Phase.SOLD));
 }
 @Test void unconfirmedBuyerTitleRefundsEvenWithSuccessReply() throws Exception {
  LandApi.recordsBuyer=false;
  assertEquals("LAND_FAILED_REFUNDED",sell("OK"));
  assertEquals(List.of("bank","land","refund"),MarketSettlement.events);
  assertEquals(seller,LandApi.claimAt(null,dimension,0,0).owner());
 }
 @Test void unreadableNeighborTitleBlocksBeforeAnyPayment() throws Exception {
  LandApi.claim(dimension,1,0,null);
  assertEquals("API_UNAVAILABLE_OR_UNCERTAIN",sell(OldHomeDeeds.check(null,dimension,seller,0,0)));
  assertTrue(MarketSettlement.movements.isEmpty());assertEquals(0,LandApi.transfers);
 }
 @Test void failedRefundRemainsPendingAndRetriesOnlyRefund() throws Exception {
  LandApi.transferSucceeds=false;MarketSettlement.refundSucceeds=false;
  assertEquals("REFUND_PENDING",sell("OK"));
  assertEquals(OldHomeSettlement.Phase.REFUND_PENDING,phases.get(phases.size()-1));
  MarketSettlement.refundSucceeds=true;
  assertEquals("LAND_FAILED_REFUNDED",OldHomeSettlement.refund(id,seller,buyer,BigInteger.valueOf(32),phases::add));
  assertEquals(List.of("bank","land","refund","refund"),MarketSettlement.events);assertEquals(1,LandApi.transfers);
 }
 @Test void uncertainBankDoesNotTransferDeed() throws Exception {
  MarketSettlement.unknownPayment=true;
  assertEquals("PAYMENT_UNCERTAIN",sell("OK"));assertEquals(0,LandApi.transfers);
  assertEquals(List.of(OldHomeSettlement.Phase.PAYING),phases);
 }
}
