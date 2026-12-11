package dev.societybots.core;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class LayeredWorkQueueTest {
 @Test void acceptsLargeProjectsAndCreatesBoundedShards() {
  var q=new LayeredWorkQueue(32768,i->i/8192,false,new BitSet());
  assertEquals(128,q.shards().size());assertTrue(q.shards().stream().allMatch(s->s.to()-s.from()<=256));
  assertEquals(256,q.candidates().size());assertTrue(q.ready(8191));assertFalse(q.ready(8192));
 }
 @Test void layerBarrierSurvivesReloadWithPartialShards() {
  var q=new LayeredWorkQueue(18000,i->i/9000,false,new BitSet());
  for(int i=0;i<8999;i++) q.complete(i);
  var restored=new LayeredWorkQueue(18000,i->i/9000,false,BitSet.valueOf(q.completed().toLongArray()));
  assertEquals(8999,restored.first());assertFalse(restored.ready(9000));restored.complete(8999);assertTrue(restored.ready(9000));
 }
 @Test void bottomUpAndTopDownRejectUnsortedLayers() {
  assertThrows(IllegalArgumentException.class,()->new LayeredWorkQueue(3,i->2-i,false,new BitSet()));
  assertThrows(IllegalArgumentException.class,()->new LayeredWorkQueue(3,i->i,true,new BitSet()));
  var q=new LayeredWorkQueue(3,i->2-i,true,new BitSet());assertFalse(q.ready(1));q.complete(0);assertTrue(q.ready(1));
 }
 @Test void blockedShardsDoNotStarveOtherShards() {
  var q=new LayeredWorkQueue(800,i->64,false,new BitSet());var first=new HashSet<Integer>();
  for(int i=0;i<4;i++) first.add(q.candidates().get(0));assertEquals(Set.of(0,256,512,768),first);
 }
 @Test void allWorkersSharePlaceAndDigTickBounds() {
  var t=new EngineeringThrottle(8,4);
  for(int i=0;i<4;i++) assertTrue(t.take(1,EngineeringThrottle.Action.PLACE,2));
  assertFalse(t.take(1,EngineeringThrottle.Action.PLACE,1));
  for(int i=0;i<4;i++) assertTrue(t.take(1,EngineeringThrottle.Action.DIG,1));
  assertFalse(t.take(1,EngineeringThrottle.Action.DIG,1));assertTrue(t.take(2,EngineeringThrottle.Action.DIG,4));
  assertFalse(t.take(2,EngineeringThrottle.Action.PLACE,9));assertFalse(t.take(2,EngineeringThrottle.Action.PLACE,0));
 }
 @Test void settlementSupportsLargeProjectCountsWithoutRoundingAwayExactPayout() {
  assertEquals(0,new java.math.BigDecimal("3").multiply(ProjectSettlement.ratio(50000,150000)).setScale(0,java.math.RoundingMode.DOWN).compareTo(java.math.BigDecimal.ONE));
  assertThrows(IllegalArgumentException.class,()->ProjectSettlement.ratio(3,2));
 }
}
