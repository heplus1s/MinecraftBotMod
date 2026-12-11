package dev.societybots.core;
import static dev.societybots.core.ControlledBlast.*;import static dev.societybots.core.ExcavationPlan.*;
import java.util.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class ControlledBlastTest {
 final UUID lord=UUID.randomUUID();final Authority order=new Authority(lord,true,true);
 final Point point=new Point(10,64,10);final Bounds bounds=new Bounds(new Point(0,60,0),new Point(30,80,30));
 ControlledBlast blast(int count,int batch) { return new ControlledBlast(order,"overworld",bounds,Collections.nCopies(count,point),batch,1000,p->p.x()>=0&&p.x()<=30&&p.z()>=0&&p.z()<=30); }
 class Port implements ControlledBlast.Port {
  boolean stock=true,safe=true,clear=true;final List<String> calls=new ArrayList<>();int max;
  public boolean land(Point p){return true;} public boolean survivalConsumables(int n){calls.add("stock");return stock;}
  public boolean place(List<Point> p){max=Math.max(max,p.size());calls.add("place");return true;}
  public boolean retreated(List<Point> p){calls.add("retreat");return safe;}
  public boolean detonate(List<Point> p){calls.add("detonate");return true;}
  public boolean cleared(List<Point> p){calls.add("clear");return clear;}
 }
 @Test void lockOneBotsNeverSelfInitiateAndUnauthorizedHumansCannotBlast() {
  for(var a:List.of(new Authority(lord,false,true),new Authority(lord,true,false),new Authority(null,true,true)))assertThrows(IllegalArgumentException.class,()->new ControlledBlast(a,"overworld",bounds,List.of(point),1,1000,p->true));
 }
 @Test void lockTwoRequiresEchoSecondMatchingConfirmationAndLiveIssuerDimensionExpiry() {
  var b=blast(1,1);var port=new Port();assertFalse(b.tick(order,1,20,port));assertTrue(port.calls.isEmpty());
  assertFalse(b.confirm(order,"overworld",b.quote().code(),1,p->true));var echo=b.echo();assertTrue(echo.contains("estimatedTNT=1"));assertTrue(echo.contains("bounds="));assertTrue(echo.contains(b.quote().code()));
  assertFalse(b.confirm(order,"overworld","bad",1,p->true));assertFalse(b.confirm(new Authority(UUID.randomUUID(),true,true),"overworld",b.quote().code(),1,p->true));
  assertFalse(b.confirm(order,"nether",b.quote().code(),1,p->true));assertFalse(b.confirm(order,"overworld",b.quote().code(),1000,p->true));
  assertTrue(b.confirm(order,"overworld",b.quote().code(),1,p->true));assertFalse(b.confirm(order,"overworld",b.quote().code(),1,p->true));
 }
 @Test void lockThreeSixBlockInsetIncludesHolesCornersAndBoundaryRecheck() {
  assertFalse(inset(point,p->p.x()>4));assertTrue(inset(point,p->p.x()>=4));assertFalse(inset(point,p->p.x()!=16||p.z()!=16));
  assertThrows(IllegalArgumentException.class,()->new ControlledBlast(order,"overworld",bounds,List.of(point),1,1000,p->p.z()>4));
  var b=blast(1,1);b.echo();assertFalse(b.confirm(order,"overworld",b.quote().code(),1,p->p.x()!=10));
  assertTrue(b.confirm(order,"overworld",b.quote().code(),1,p->true));var port=new Port(){public boolean land(Point p){return p.x()<16;}};
  assertFalse(b.tick(order,1,10,port));assertEquals(Phase.REVOKED,b.phase());assertTrue(port.calls.isEmpty());
 }
 @Test void lockFourNoStockNoPlacementAndRetreatMustPrecedeDetonation() {
  var b=blast(1,1);b.echo();b.confirm(order,"overworld",b.quote().code(),1,p->true);var port=new Port();port.stock=false;
  assertFalse(b.tick(order,1,20,port));assertEquals(List.of("stock"),port.calls);port.stock=true;assertTrue(b.tick(order,2,20,port));
  port.safe=false;assertFalse(b.tick(order,3,20,port));assertFalse(port.calls.contains("detonate"));port.safe=true;
  assertTrue(b.tick(order,4,20,port));assertEquals(Phase.RETREATED,b.phase());assertTrue(b.tick(order,5,20,port));assertEquals(Phase.DETONATED,b.phase());
 }
 @Test void lockFourBatchesOneToFourSerialClearingAndTickHealth() {
  assertThrows(IllegalArgumentException.class,()->blast(8,0));assertThrows(IllegalArgumentException.class,()->blast(8,5));
  var b=blast(9,4);b.echo();b.confirm(order,"overworld",b.quote().code(),1,p->true);var port=new Port();
  assertFalse(b.tick(order,1,50,port));assertFalse(b.tick(order,1,Double.NaN,port));assertTrue(port.calls.isEmpty());
  b.tick(order,2,20,port);b.tick(order,3,20,port);b.tick(order,4,20,port);b.tick(order,5,20,port);port.clear=false;
  for(int i=0;i<10;i++)assertFalse(b.tick(order,6,20,port));assertEquals(1,port.calls.stream().filter("place"::equals).count());
  port.clear=true;for(int i=0;i<20;i++)b.tick(order,7,20,port);assertEquals(Phase.DONE,b.phase());assertEquals(9,b.completed());assertEquals(4,port.max);
 }
 @Test void revocationOrLossOfAuthorityStopsEveryPhase() {
  var b=blast(1,1);b.echo();b.confirm(order,"overworld",b.quote().code(),1,p->true);
  assertFalse(b.tick(new Authority(lord,false,true),1,20,new Port()));assertEquals(Phase.REVOKED,b.phase());
 }
}
