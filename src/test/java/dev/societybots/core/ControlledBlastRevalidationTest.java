package dev.societybots.core;

import dev.societybots.core.ControlledBlast.*;
import dev.societybots.core.ExcavationPlan.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControlledBlastRevalidationTest {
 final UUID owner=UUID.randomUUID();final Authority order=new Authority(owner,true,true);
 final Point point=new Point(0,64,0);
 static class Port implements ControlledBlast.Port {
  boolean safe=true,land=true,stock=true,placed=true;int placements,ignitions,clears;
  public boolean land(Point p){return land;}
  public boolean survivalConsumables(int count){return stock;}
  public boolean place(List<Point> points){placements++;return placed;}
  public boolean retreated(List<Point> points){return safe;}
  public boolean detonate(List<Point> points){ignitions++;return true;}
  public boolean cleared(List<Point> points){clears++;return false;}
 }
 ControlledBlast confirmed() {
  var blast=new ControlledBlast(order,"overworld",new Bounds(point,point),List.of(point),1,1000,p->true);
  blast.echo();assertTrue(blast.confirm(order,"overworld",blast.quote().code(),0,p->true));return blast;
 }
 @Test void returningInsideRetreatDistanceAfterRetreatedBlocksIgnition() {
  var blast=confirmed();var port=new Port();blast.tick(order,1,10,port);blast.tick(order,2,10,port);
  assertEquals(Phase.RETREATED,blast.phase());port.safe=false;
  assertFalse(blast.tick(order,3,10,port));assertEquals(0,port.ignitions);
  port.safe=true;assertTrue(blast.tick(order,4,10,port));assertEquals(1,port.ignitions);
 }
 @Test void insetLossAfterPhysicalPlacementRevokesBeforeIgnition() {
  var blast=confirmed();var port=new Port();blast.tick(order,1,10,port);port.land=false;
  assertFalse(blast.tick(order,2,10,port));assertEquals(Phase.REVOKED,blast.phase());assertEquals(0,port.ignitions);
 }
 @Test void partialPhysicalPlacementCannotAdvanceUntilPortReportsTheWholeBatch() {
  var blast=confirmed();var port=new Port();port.placed=false;
  assertFalse(blast.tick(order,1,10,port));assertEquals(Phase.CONFIRMED,blast.phase());
  port.stock=false;blast.tick(order,2,10,port);assertEquals(1,port.placements);assertEquals(0,port.ignitions);
  port.stock=true;port.placed=true;assertTrue(blast.tick(order,3,10,port));assertEquals(Phase.PLACED,blast.phase());
 }
 @Test void expiryAfterPlacementAndExplicitRevokeCannotIgniteOrReportClear() {
  for(boolean expired:List.of(true,false)) {
   var blast=confirmed();var port=new Port();blast.tick(order,1,10,port);
   if(!expired)blast.revoke();blast.tick(order,expired?1000:2,10,port);
   assertEquals(Phase.REVOKED,blast.phase());assertEquals(0,port.ignitions);assertEquals(0,port.clears);
  }
 }
}
