package dev.societybots.core;
import java.util.*;
import java.util.function.Predicate;
import dev.societybots.core.ExcavationPlan.*;

/** Four fail-closed locks, immutable quote and a serial survival-consumable execution contract.
 * A Port must provide actual physical placement, remote ignition and a safe retreat; this class grants no world permissions. */
public final class ControlledBlast {
 public enum Phase { QUOTED, CONFIRMED, PLACED, RETREATED, DETONATED, CLEARING, DONE, REVOKED }
 public record Authority(UUID issuer,boolean explicitHumanOrder,boolean lordOrOperator) {
  public boolean allowed() { return issuer!=null&&explicitHumanOrder&&lordOrOperator; }
 }
 public record Quote(UUID issuer,String dimension,Bounds bounds,List<Point> points,int batch,String code,long expires) {
  public Quote { points=List.copyOf(points);if(batch<1||batch>4||points.isEmpty()||code==null||!code.matches("[0-9a-f]{8}")) throw new IllegalArgumentException("blast terms"); }
  public String echo() { return "Blast bounds="+bounds+" estimatedTNT="+points.size()+" batch="+batch+" confirm="+code; }
 }
 public interface Port {
  boolean land(Point point); boolean survivalConsumables(int count); boolean place(List<Point> points);
  boolean retreated(List<Point> points); boolean detonate(List<Point> points); boolean cleared(List<Point> points);
 }
 private final Quote quote; private Phase phase=Phase.QUOTED; private int cursor; private boolean echoed;
 public ControlledBlast(Authority authority,String dimension,Bounds bounds,List<Point> points,int batch,long expires,Predicate<Point> land) {
  if(!authority.allowed())throw new IllegalArgumentException("explicit lord/OP order required");
  if(dimension==null||points.isEmpty()||points.stream().anyMatch(p->!bounds.contains(p)||!inset(p,land))) throw new IllegalArgumentException("blast point outside inset authorized land");
  quote=new Quote(authority.issuer(),dimension,bounds,points,batch,UUID.randomUUID().toString().substring(0,8),expires);
 }
 public Quote quote() { return quote; } public Phase phase() { return phase; } public int completed() { return cursor; }
 public String echo() { echoed=true;return quote.echo(); }
 public boolean confirm(Authority actor,String dimension,String code,long now,Predicate<Point> land) {
  if(phase!=Phase.QUOTED||!echoed||!actor.allowed()||!quote.issuer.equals(actor.issuer)||!quote.dimension.equals(dimension)
    ||!quote.code.equals(code)||now>=quote.expires||quote.points.stream().anyMatch(p->!inset(p,land))) return false;
  phase=Phase.CONFIRMED;return true;
 }
 /** Check every column in the six-block horizontal inset, including diagonal corners and holes. */
 public static boolean inset(Point point,Predicate<Point> land) {
  for(int x=-6;x<=6;x++)for(int z=-6;z<=6;z++) if(!land.test(new Point(Math.addExact(point.x(),x),point.y(),Math.addExact(point.z(),z))))return false;
  return true;
 }
 public void revoke() { phase=Phase.REVOKED; }
 public boolean tick(Authority authority,long now,double tickMillis,Port port) {
  if(phase==Phase.QUOTED||phase==Phase.DONE||phase==Phase.REVOKED)return false;
  if(!authority.allowed()||!quote.issuer.equals(authority.issuer)||now>=quote.expires) { revoke();return false; }
  var batch=quote.points.subList(cursor,Math.min(cursor+quote.batch,quote.points.size()));
  if(batch.stream().anyMatch(p->!inset(p,port::land))) { revoke();return false; }
  if(!Double.isFinite(tickMillis)||tickMillis<0||tickMillis>45) return false;
  switch(phase) {
   case CONFIRMED -> { if(port.survivalConsumables(batch.size())&&port.place(batch)) { phase=Phase.PLACED;return true; } }
   case PLACED -> { if(port.retreated(batch)) { phase=Phase.RETREATED;return true; } }
   case RETREATED -> { if(port.retreated(batch)&&port.detonate(batch)) { phase=Phase.DETONATED;return true; } }
   case DETONATED -> { phase=Phase.CLEARING;return true; }
   case CLEARING -> { if(port.cleared(batch)) { cursor+=batch.size();phase=cursor==quote.points.size()?Phase.DONE:Phase.CONFIRMED;return true; } }
   default -> {}
  }
  return false;
 }
}
