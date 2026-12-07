package dev.societybots.core;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Random;
import java.math.BigDecimal;
class PackageSixPolicyTest {
 @Test void seededSaleProbabilityAndChunkBoundaries() {
  assertEquals(0.25,OldHousePolicy.AUTO_SALE_PROBABILITY);
  Random actual=new Random(817), expected=new Random(817); int offers=0;
  for(int i=0;i<1000;i++) { boolean value=OldHousePolicy.offer(actual); assertEquals(expected.nextDouble()<0.25,value); if(value) offers++; }
  assertTrue(offers>200&&offers<300);
  assertTrue(OldHousePolicy.singleChunk(-16,-16,-1,-1));
  assertFalse(OldHousePolicy.singleChunk(15,0,16,1));
  assertFalse(OldHousePolicy.singleChunk(0,0,31,31));
 }
 @Test void proportionalPayoutMatchesExactIntegerDivision() {
  assertEquals(new BigDecimal("0.333333333333333333333333333333333334"),ProjectSettlement.ratio(1,3));
  assertEquals(0,ProjectSettlement.ratio(0,20).compareTo(BigDecimal.ZERO));
  assertEquals(0,ProjectSettlement.ratio(20,20).compareTo(BigDecimal.ONE));
  assertThrows(IllegalArgumentException.class,()->ProjectSettlement.ratio(21,20));
  for(int total=1;total<=80;total++) for(int done=0;done<=total;done++) for(long frozen:new long[]{3,101,Long.MAX_VALUE}) {
   var exact=java.math.BigInteger.valueOf(frozen).multiply(java.math.BigInteger.valueOf(done)).divide(java.math.BigInteger.valueOf(total));
   var paid=BigDecimal.valueOf(frozen).multiply(ProjectSettlement.ratio(done,total)).toBigInteger();
   assertEquals(exact,paid,"frozen="+frozen+" done="+done+" total="+total);
  }
 }
}
