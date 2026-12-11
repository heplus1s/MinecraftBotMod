package dev.societybots.core;
import java.util.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;import static dev.societybots.core.ExcavationPlan.*;
class ExcavationPlanTest {
 @Test void largeRegionIsLazyTopDownShardedAndResumable() {
  var r=new ExcavationPlan(new Bounds(new Point(-50,50,-50),new Point(50,70,50)),Set.of(),new BitSet());assertEquals(214221,r.size());assertEquals(new Point(-50,70,-50),r.point(0));
  assertEquals(new Point(50,70,50),r.point(10200));assertEquals(69,r.point(10201).y());
  assertFalse(r.queue().ready(10201));for(int i=0;i<10201;i++)r.queue().complete(i);
  var reload=new ExcavationPlan(r.bounds(),r.whitelist(),r.queue().completed());assertTrue(reload.queue().ready(10201));assertEquals(10201,reload.queue().first());
 }
 @Test void designatedClearingOnlyTouchesWhitelistedSolidSafeBlocks() {
  var r=new ExcavationPlan(new Bounds(new Point(0,0,0),new Point(0,0,0)),Set.of("minecraft:scaffolding","minecraft:oak_log"),new BitSet());
  assertTrue(r.mayDig("minecraft:scaffolding",false,false,false));assertFalse(r.mayDig("minecraft:diamond_block",false,false,false));
  assertFalse(r.mayDig("minecraft:scaffolding",false,true,false));assertFalse(r.mayDig("minecraft:oak_log",false,false,true));assertFalse(r.mayDig("minecraft:oak_log",true,false,false));
 }
}
