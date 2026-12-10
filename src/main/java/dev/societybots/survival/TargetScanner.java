package dev.societybots.survival;
import java.util.*;
import java.util.function.*;
/** Progressive bot-centered rings. Incremental union/find verifies six-connected natural crowns. */
public final class TargetScanner {
    public enum Kind { AIR, OTHER, ROOT, LOG, NATURAL_LEAF, PERSISTENT_LEAF, ORE, FARMLAND, FOOD }
    public record Sample(Kind kind,String family,boolean approach) {}
    public record Target(CellPos pos,Kind kind,double rank) {}
    private static final int[] RINGS={8,16,32,64};
    private static final class Component { CellPos parent;int size=1;boolean rooted,leaf;Component(CellPos p) { parent=p; } }
    private final Map<CellPos,Sample> seen=new HashMap<>();
    private final Map<CellPos,Component> components=new HashMap<>();
    private final Map<CellPos,Sample> candidates=new LinkedHashMap<>();
    private final Set<CellPos> emitted=new HashSet<>();
    private CellPos center;private int ring,x,z,y;private boolean done;
    public void reset(CellPos at) { center=at;ring=0;x=z=-8;y=-4;done=false;seen.clear();components.clear();candidates.clear();emitted.clear(); }
    public boolean done() { return done; }
    public int radius() { return RINGS[ring]; }
    public List<Target> step(CellPos at,Function<CellPos,Sample> read,Predicate<CellPos> blocked,TickBudget budget,int limit) {
        return step(at,read,blocked,budget,limit,EnumSet.allOf(Kind.class));
    }
    public List<Target> step(CellPos at,Function<CellPos,Sample> read,Predicate<CellPos> blocked,TickBudget budget,int limit,Set<Kind> wanted) {
        if(center==null || Math.abs(at.x()-center.x())>4 || Math.abs(at.z()-center.z())>4 || Math.abs(at.y()-center.y())>4) reset(at);
        int reads=0;
        while(!done && reads<limit && budget.scan()) {
            CellPos p=center.add(x,y,z);accept(p,read.apply(p));reads++;advance();
        }
        var targets=new PriorityQueue<Target>(Comparator.comparingDouble(Target::rank).reversed());
        for(var e:candidates.entrySet()) {
            Sample s=e.getValue();CellPos p=e.getKey();
            if(!wanted.contains(s.kind) || emitted.contains(p) || blocked.test(p)) continue;
            if(s.kind==Kind.LOG && !naturalTree(p)) continue;
            targets.add(new Target(p,s.kind,p.distanceSquared(at)+(s.approach?0:256)));
            if(targets.size()>8) targets.remove();
        }
        return targets.stream().sorted(Comparator.comparingDouble(Target::rank).thenComparingInt(t->t.pos.x()).thenComparingInt(t->t.pos.y()).thenComparingInt(t->t.pos.z())).toList();
    }
    private void accept(CellPos p,Sample sample) {
        Kind kind=sample.kind;
        if(kind==Kind.LOG || kind==Kind.ORE || kind==Kind.FARMLAND || kind==Kind.FOOD) candidates.put(p,sample);
        if(kind==Kind.LOG || kind==Kind.NATURAL_LEAF || kind==Kind.ROOT) seen.put(p,sample);
        if(kind==Kind.LOG || kind==Kind.NATURAL_LEAF) {
            Component c=new Component(p);c.leaf=kind==Kind.NATURAL_LEAF;
            Sample below=seen.get(p.add(0,-1,0));c.rooted=kind==Kind.LOG && below!=null && below.kind==Kind.ROOT;
            components.put(p,c);
            for(CellPos n:p.neighbors()) if(components.containsKey(n)) union(p,n);
        } else if(kind==Kind.ROOT) {
            CellPos above=p.add(0,1,0);Sample trunk=seen.get(above);
            if(trunk!=null && trunk.kind==Kind.LOG) components.get(root(above)).rooted=true;
        }
    }
    private CellPos root(CellPos p) {
        Component c=components.get(p);
        if(!c.parent.equals(p)) c.parent=root(c.parent);
        return c.parent;
    }
    private void union(CellPos a,CellPos b) {
        CellPos ra=root(a),rb=root(b);if(ra.equals(rb)) return;
        Component ca=components.get(ra),cb=components.get(rb);
        if(ca.size<cb.size) { CellPos tmp=ra;ra=rb;rb=tmp;Component t=ca;ca=cb;cb=t; }
        cb.parent=ra;ca.size+=cb.size;ca.rooted|=cb.rooted;ca.leaf|=cb.leaf;
    }
    public void consumed(CellPos p) { emitted.add(p); }
    public boolean naturalTree(CellPos seed) {
        Sample s=seen.get(seed);if(s==null || s.kind!=Kind.LOG || !components.containsKey(seed)) return false;
        Component c=components.get(root(seed));return c.rooted && c.leaf;
    }
    private void advance() {
        int r=RINGS[ring],inner=ring==0?-1:RINGS[ring-1];
        do {
            if(++y>20) { y=-4;if(++x>r) { x=-r;if(++z>r) {
                if(ring==RINGS.length-1) { done=true;return; } ring++;r=RINGS[ring];inner=RINGS[ring-1];x=z=-r;
            } } }
        } while(Math.max(Math.abs(x),Math.abs(z))<=inner);
    }
}
