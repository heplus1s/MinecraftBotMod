package dev.societybots.core;
import java.util.*;
/** Lazy AABB indexing keeps the region independent of in-memory block observations. */
public final class ExcavationPlan {
 public record Point(int x,int y,int z) {}
 public record Bounds(Point min,Point max) {
  public Bounds { if(min.x>max.x||min.y>max.y||min.z>max.z) throw new IllegalArgumentException("bounds"); }
  public boolean contains(Point p) { return p.x>=min.x&&p.x<=max.x&&p.y>=min.y&&p.y<=max.y&&p.z>=min.z&&p.z<=max.z; }
  public long volume() { return Math.multiplyExact(Math.multiplyExact((long)max.x-min.x+1,(long)max.y-min.y+1),(long)max.z-min.z+1); }
 }
 private final Bounds bounds; private final int width,depth,size; private final Set<String> whitelist;
 private final LayeredWorkQueue queue;
 public ExcavationPlan(Bounds bounds,Set<String> whitelist,BitSet completed) {
  this.bounds=bounds;this.width=Math.toIntExact((long)bounds.max.x-bounds.min.x+1);this.depth=Math.toIntExact((long)bounds.max.z-bounds.min.z+1);
  this.size=Math.toIntExact(bounds.volume());this.whitelist=Set.copyOf(whitelist);
  this.queue=new LayeredWorkQueue(size,i->point(i).y,true,completed);
 }
 public Point point(int index) {
  if(index<0||index>=size) throw new IllegalArgumentException("index");
  long area=(long)width*depth;return new Point(bounds.min.x+index%width,bounds.max.y-(int)(index/area),bounds.min.z+(int)(index%area/width));
 }
 public int size() { return size; } public Bounds bounds() { return bounds; } public LayeredWorkQueue queue() { return queue; }
 public Set<String> whitelist() { return whitelist; }
 public boolean mayDig(String kind,boolean air,boolean fluid,boolean protectedBlock) { return !air&&!fluid&&!protectedBlock&&(whitelist.isEmpty()||whitelist.contains(kind)); }
}
