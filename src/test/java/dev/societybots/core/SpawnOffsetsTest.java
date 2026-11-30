package dev.societybots.core;

import java.util.HashSet;

/** Focused deterministic scan contract without Minecraft runtime. */
public final class SpawnOffsetsTest {
    public static void main(String[] args) {
        var candidates = SpawnOffsets.near();
        require(candidates.get(0).equals(new SpawnOffsets.Offset(0,0,0)));
        require(candidates.get(1).distanceSquared()==1);
        require(candidates.contains(new SpawnOffsets.Offset(0,2,0)));
        require(candidates.contains(new SpawnOffsets.Offset(3,0,0)));
        require(!candidates.contains(new SpawnOffsets.Offset(3,0,1)));
        require(new HashSet<>(candidates).size()==candidates.size());
        int previous=-1;
        for(var candidate:candidates) {
            require(candidate.distanceSquared()>=previous && candidate.distanceSquared()<=9);
            previous=candidate.distanceSquared();
        }
        System.out.println("SpawnOffsetsTest passed");
    }

    private static void require(boolean condition) {
        if(!condition) throw new AssertionError("invalid bounded spawn candidate order");
    }
}
