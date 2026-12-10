package dev.societybots.survival;
import java.util.*;
import java.util.function.Function;
/** Server-thread failure generations; flood work is incremental and charged to the scan budget. */
public final class FailureBlacklist {
    public enum Reason { PROGRESS_TIMEOUT, PATH_FAIL, INTERACT_FAIL, UNSAFE }
    public record Entry(int fails,long firstFailTick,long lastFailTick,long expiresAt,Reason reason) {}
    private final Map<CellPos,Entry> entries=new HashMap<>();
    private final Set<CellPos> visited=new HashSet<>();
    private final ArrayDeque<CellPos> flood=new ArrayDeque<>();
    private final int threshold; private final long ttl;
    private CellPos seed; private String kind; private long generation;
    public FailureBlacklist() { this(1,400); }
    public FailureBlacklist(int threshold,long ttl) {
        if(threshold<1 || ttl<1) throw new IllegalArgumentException();
        this.threshold=threshold; this.ttl=ttl;
    }
    public void reportFail(CellPos pos,Reason reason,long now) {
        Entry old=entries.get(pos);
        if(old!=null && old.expiresAt<=now) old=null;
        entries.put(pos,new Entry(old==null?1:old.fails+1,old==null?now:old.firstFailTick,now,now+ttl,reason));
    }
    public boolean isBlocked(CellPos pos,long now) {
        Entry e=entries.get(pos);
        if(e!=null && e.expiresAt<=now) { entries.remove(pos); return false; }
        return e!=null && e.fails>=threshold;
    }
    public Entry entry(CellPos pos) { return entries.get(pos); }
    public void clearExpired(long now) { entries.values().removeIf(e->e.expiresAt<=now); }
    public void resetForBetterTool(CellPos pos) { entries.remove(pos); }
    public void beginFlood(CellPos pos,String sameKind,long now) {
        seed=pos; kind=sameKind; generation=now; visited.clear(); flood.clear(); flood.add(pos);
    }
    public boolean flooding() { return !flood.isEmpty(); }
    public int floodStep(Function<CellPos,String> kinds,int budget) {
        int reads=0;
        while(!flood.isEmpty() && reads<budget) {
            CellPos p=flood.removeFirst();
            if(!visited.add(p) || Math.abs(p.x()-seed.x())>8 || Math.abs(p.z()-seed.z())>8 || Math.abs(p.y()-seed.y())>32) continue;
            reads++;
            if(!Objects.equals(kind,kinds.apply(p))) continue;
            reportFail(p,Reason.PATH_FAIL,generation);
            // A bounded connected component, with one shared TTL generation.
            if(visited.size()<8192) flood.addAll(p.neighbors());
        }
        return reads;
    }
}
