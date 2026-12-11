package dev.societybots.survival;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import static dev.societybots.survival.TargetScanner.Kind.*;

/** Bounded local admission: soil-rooted log components with a directly witnessed natural crown.
 * Unlike forest-wide leaf connectivity, a neighboring crown cannot turn a floating branch into a root.
 * The complete local pass is ranked before admission, so scan order cannot choose another tree first.
 */
public final class GroundTreeScanner {
    public record Tree(CellPos root,List<CellPos> logs) {
        public Tree { logs=List.copyOf(logs); }
    }
    private CellPos anchor;
    private final Map<CellPos,TargetScanner.Sample> samples=new HashMap<>();
    private List<CellPos> roots=List.of();
    private final List<Tree> trees=new ArrayList<>();
    private int index;
    private boolean done;

    public void reset(CellPos at) {
        anchor=at;samples.clear();trees.clear();index=0;done=false;
        var positions=new ArrayList<CellPos>();
        for(int x=-8;x<=8;x++) for(int z=-8;z<=8;z++) if(x*x+z*z<=64)
            for(int y=-1;y<=1;y++) positions.add(at.add(x,y,z));
        positions.sort(Comparator.comparingDouble(p->p.distanceSquared(at)));
        roots=List.copyOf(positions);
    }
    public boolean done() { return done; }
    public Optional<Tree> tree() { return tree(p->false); }
    public Optional<Tree> tree(Predicate<CellPos> blocked) {
        return done?trees.stream().filter(t->!blocked.test(t.root) && t.logs.stream().noneMatch(blocked))
            .min(Comparator.comparingDouble(t->t.root.distanceSquared(anchor))):Optional.empty();
    }
    public void step(CellPos at,Function<CellPos,TargetScanner.Sample> read,TickBudget budget,int limit) {
        if(anchor==null || Math.abs(at.y()-anchor.y())>1 || at.distanceSquared(anchor)>64) reset(at);
        int[] remaining={limit};
        Function<CellPos,TargetScanner.Sample> sample=p->{
            var cached=samples.get(p);if(cached!=null) return cached;
            if(remaining[0]<=0 || !budget.scan()) return null;
            remaining[0]--;var value=read.apply(p);samples.put(p,value);return value;
        };
        while(index<roots.size()) {
            var root=roots.get(index);var base=sample.apply(root);
            if(base==null) return;
            if(base.kind()!=LOG) { index++;continue; }
            var soil=sample.apply(root.add(0,-1,0));if(soil==null) return;
            if(soil.kind()!=ROOT) { index++;continue; }
            var above=sample.apply(root.add(0,1,0));if(above==null) return;
            if(above.kind()!=LOG) { index++;continue; }
            var queue=new ArrayDeque<CellPos>();var visited=new HashSet<CellPos>();var logs=new ArrayList<CellPos>();
            boolean leaf=false,oversize=false;queue.add(root);
            while(!queue.isEmpty()) {
                var p=queue.removeFirst();if(!visited.add(p)) continue;
                var state=sample.apply(p);if(state==null) return; // Cached prefix resumes next tick.
                if(state.kind()==NATURAL_LEAF) { leaf=true;continue; }
                if(state.kind()!=LOG) continue;
                if(logs.size()>=64 || Math.abs(p.x()-root.x())>5 || Math.abs(p.z()-root.z())>5 || Math.abs(p.y()-root.y())>16) { oversize=true;break; }
                logs.add(p);queue.addAll(p.neighbors());
            }
            if(leaf && !oversize) trees.add(new Tree(root,logs));
            index++;
        }
        done=true;
    }
}
