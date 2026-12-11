package dev.societybots.core;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class TributeSnapshotsTest {
 @ParameterizedTest @CsvSource({"100,160,60","100,100,0","100,30,0","0,12.75,12.75"})
 void completedPeriodsUseNonnegativeObservedDelta(String opening,String closing,String net){
  var snapshots=new TributeSnapshots();snapshots.capture(3,new BigDecimal(opening));snapshots.capture(13,new BigDecimal(closing));
  assertEquals(0,new BigDecimal(net).compareTo(snapshots.netInflow(3,13,13).orElseThrow()));
 }
 @Test void missingEitherBoundaryAndIncompletePeriodAreUnavailable(){
  var snapshots=new TributeSnapshots();assertTrue(snapshots.netInflow(3,13,13).isEmpty());
  snapshots.capture(3,BigDecimal.ZERO);assertTrue(snapshots.netInflow(3,13,13).isEmpty());
  var closingOnly=new TributeSnapshots();closingOnly.capture(13,BigDecimal.TEN);assertTrue(closingOnly.netInflow(3,13,13).isEmpty());
  snapshots.capture(13,BigDecimal.TEN);assertTrue(snapshots.netInflow(3,13,12).isEmpty());
  assertTrue(snapshots.netInflow(13,3,20).isEmpty());
 }
 @Test void repeatedBoundaryObservationsCannotChangeAnAlreadyDueAmount(){
  var snapshots=new TributeSnapshots();snapshots.capture(3,BigDecimal.TEN);snapshots.capture(13,BigDecimal.valueOf(110));
  snapshots.capture(13,BigDecimal.valueOf(1000));
  assertEquals(BigDecimal.valueOf(100),snapshots.netInflow(3,13,30).orElseThrow());
  assertThrows(IllegalArgumentException.class,()->snapshots.capture(23,BigDecimal.valueOf(-1)));
 }
 @ParameterizedTest @CsvSource({"5,19.99,0","5,20,1","10,19.99,1","15,19.99,2","15,100,15"})
 void snapshotDeltaUsesMandatePercentAndFloorsWholeNotes(int percent,String increase,int expected){
  var snapshots=new TributeSnapshots();snapshots.capture(3,BigDecimal.valueOf(100));snapshots.capture(13,BigDecimal.valueOf(100).add(new BigDecimal(increase)));
  var mandate=LordEconomy.pledge(UUID.randomUUID(),UUID.randomUUID(),percent,10,3).status(LordEconomy.Status.ACTIVE);
  var bank=new LordEconomy.Bank(){
   public boolean create(LordEconomy.Mandate m){return true;}
   public boolean revoke(LordEconomy.Mandate m){return true;}
   public Optional<BigDecimal> netInflow(UUID account,long start,long end){return snapshots.netInflow(start,end,13);}
   public LordEconomy.Receipt receipt(LordEconomy.Due due){return LordEconomy.Receipt.UNKNOWN;}
   public LordEconomy.Receipt pay(LordEconomy.Due due){fail("due calculation must not debit");return LordEconomy.Receipt.UNKNOWN;}
  };
  var due=LordEconomy.due(mandate,3,13,bank);
  if(expected==0)assertTrue(due.isEmpty());else assertEquals(BigDecimal.valueOf(expected),due.orElseThrow().amount());
 }
}
