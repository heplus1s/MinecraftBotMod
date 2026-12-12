package dev.societybots.core;

import java.util.*;
import java.util.function.IntUnaryOperator;

/** Shards share a barrier on the preceding height layer, forming a compact DAG.
 * Indexes are stable for the life of a revision. Leases belong to the runtime, never the save. */
public final class LayeredWorkQueue {
    public static final int SHARD_SIZE = 256;
    public record Shard(int id, int from, int to, int layer, int predecessorEnd) {}
    private final List<Shard> shards;
    private final BitSet done;
    private final int size;
    private int cursor;
    public LayeredWorkQueue(int size, IntUnaryOperator height, boolean topDown, BitSet completed) {
        if(size < 0 || completed.length() > size) throw new IllegalArgumentException("progress");
        this.size=size; this.done=(BitSet)completed.clone();
        var result=new ArrayList<Shard>(); int previousEnd=0;
        for(int start=0;start<size;) {
            int y=height.applyAsInt(start), end=start+1;
            while(end<size && height.applyAsInt(end)==y) end++;
            if(end<size && (topDown ? height.applyAsInt(end)>=y : height.applyAsInt(end)<=y))
                throw new IllegalArgumentException("unsorted layers");
            for(int from=start;from<end;from+=SHARD_SIZE)
                result.add(new Shard(result.size(),from,Math.min(from+SHARD_SIZE,end),y,previousEnd));
            previousEnd=end; start=end;
        }
        shards=List.copyOf(result);
    }
    public List<Shard> shards() { return shards; }
    public BitSet completed() { return (BitSet)done.clone(); }
    public boolean isDone(int index) { return done.get(index); }
    public void complete(int index) { if(index<0 || index>=size) throw new IllegalArgumentException("index");done.set(index); }
    public int first() { return done.nextClearBit(0); }
    public boolean ready(int index) {
        if(index<0 || index>=size || done.get(index)) return false;
        var shard=shards.get(findShard(index));
        return first()>=shard.predecessorEnd();
    }
    private int findShard(int index) {
        int lo=0,hi=shards.size()-1;
        while(lo<hi) { int mid=(lo+hi)/2;if(shards.get(mid).to()<=index) lo=mid+1;else hi=mid; }return lo;
    }
    /** First unfinished shard's cells, followed by a rotating same-layer peer to prevent starvation. */
    public List<Integer> candidates() {
        int first=first(); if(first>=size) return List.of();
        int firstShard=findShard(first), end=firstShard+1;
        while(end<shards.size() && shards.get(end).layer()==shards.get(firstShard).layer()) end++;
        var indexes=new ArrayList<Integer>(); var primary=shards.get(firstShard);
        for(int i=done.nextClearBit(primary.from());i<primary.to();i=done.nextClearBit(i+1)) indexes.add(i);
        if(end-firstShard>1) {
            int selected=firstShard+1+Math.floorMod(cursor++,end-firstShard-1);
            var s=shards.get(selected);
            for(int i=done.nextClearBit(s.from());i<s.to();i=done.nextClearBit(i+1)) indexes.add(i);
        }
        return indexes;
    }
}
