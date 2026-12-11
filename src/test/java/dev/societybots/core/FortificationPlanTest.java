package dev.societybots.core;
import static dev.societybots.core.FortificationPlan.*;
import java.math.*;import java.util.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.params.ParameterizedTest;import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;
class FortificationPlanTest {
 @ParameterizedTest @CsvSource({"0,0","499,0","500,1","2000,2","10000,3","50000,4"})
 void wealthSelectsFiveTiers(long wealth,int tier) { assertEquals(tier,FortificationPlan.tier(BigDecimal.valueOf(wealth),new Preference(null,null))); }
 @Test void playerPreferenceOverridesWealth() {
  assertEquals(0,FortificationPlan.tier(BigDecimal.valueOf(9999999),new Preference(0,null)));
  assertEquals(1,FortificationPlan.tier(BigDecimal.valueOf(9999999),new Preference(null,BigDecimal.valueOf(600))));
  assertEquals(4,FortificationPlan.tier(BigDecimal.ZERO,new Preference(4,BigDecimal.valueOf(90000))));
 }
 @Test void richLordsAndKingsPreferFullCityOrdinaryLordsFortressFirst() {
  assertFalse(fullCity(BigDecimal.valueOf(500),false));assertTrue(fullCity(BigDecimal.valueOf(10000),false));assertTrue(fullCity(BigDecimal.ZERO,true));
 }
 @Test void derivesRectangularRingFromExistingAndPlannedBuildingEnvelopes() {
  var r=FortificationPlan.envelope(List.of(new Rect(10,20,20,30),new Rect(-30,40,-20,50)),10);
  var p=ring(r,9,7,3,8,b->64);
  assertTrue(p.nx()>1);assertTrue(p.nz()>1);assertEquals(4+2*p.nx()+2*p.nz()+1,p.modules().size());
  assertEquals(1,p.modules().stream().filter(m->m.part().equals("gatehouse")).count());assertEquals(p.polyline().get(0),p.polyline().get(4));
 }
 @Test void obstacleDetourIsOrthogonalClosedAndAvoidsCrossing() {
  var obstacle=new Rect(25,5,40,14);var r=avoid(new Rect(0,0,30,30),List.of(obstacle),2);
  var plan=ring(r,9,7,3,8,b->64);assertTrue(plan.bounds().contains(42,16));
  var points=plan.polyline();for(int i=1;i<points.size();i++)assertTrue(points.get(i).x()==points.get(i-1).x()||points.get(i).z()==points.get(i-1).z());
 }
 @Test void northStairsAllowedButSouthGateInnerStairsFailClosed() {
  var plan=ring(new Rect(0,0,40,40),9,7,3,8,b->64);var b=plan.bounds();var stairs=plan.modules().get(plan.modules().size()-1);
  assertTrue(stairsAllowed(b,stairs,new Rect(stairs.x(),stairs.z(),stairs.x()+2,stairs.z()+7),3));
  assertFalse(stairsAllowed(b,new Placement("wall_stairs",10,64,3,180),new Rect(10,3,12,10),3));
  assertFalse(stairsAllowed(b,new Placement("wall_stairs",10,64,3,0),new Rect(10,3,12,10),3));
 }
 @Test void skirtsFillSlopesWithoutFlattening() {
  var blocks=skirt(new Rect(0,0,1,1),67,p->p.x()==0?64:66);assertEquals(8,blocks.size());
  assertTrue(blocks.contains(new Voxel(0,64,0)));assertFalse(blocks.contains(new Voxel(1,65,0)));
 }
 @Test void parapetHasOneRisePerBlockAndRejectsImpossibleSlope() {
  var stairs=parapet(new Point(10,20),70,new Point(1,0),73,7);
  assertEquals(List.of(new Voxel(10,71,20),new Voxel(11,72,20),new Voxel(12,73,20)),stairs);
  assertThrows(IllegalArgumentException.class,()->parapet(new Point(0,0),64,new Point(1,1),68,9));
  assertThrows(IllegalArgumentException.class,()->parapet(new Point(0,0),64,new Point(1,0),80,9));
 }
 @Test void elevationTransitionsIncludeGateRoofTowerAndEveryWallOrientation() {
  var gate=new Rect(7,0,15,2);var tower=new Rect(0,0,6,6);
  assertFalse(transition(tower,70,gate,72).isEmpty());assertFalse(transition(gate,70,tower,72).isEmpty());
  var north=new Rect(0,7,2,15);assertFalse(transition(tower,70,north,72).isEmpty());assertFalse(transition(north,70,tower,72).isEmpty());
  assertTrue(transition(tower,70,new Rect(20,20,25,25),72).isEmpty());
 }
}
