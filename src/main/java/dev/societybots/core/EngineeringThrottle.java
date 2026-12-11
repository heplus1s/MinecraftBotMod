package dev.societybots.core;
/** One shared server-tick budget for all engineering projects and workers. */
public final class EngineeringThrottle {
    public enum Action { PLACE, DIG }
    private final int placeLimit, digLimit;
    private long tick=Long.MIN_VALUE;
    private int placed, dug;
    public EngineeringThrottle(int placeLimit,int digLimit) {
        if(placeLimit<1||digLimit<1) throw new IllegalArgumentException("limits");
        this.placeLimit=placeLimit;this.digLimit=digLimit;
    }
    public boolean take(long now,Action action,int blocks) {
        if(blocks<1) return false;
        if(now!=tick) { tick=now;placed=0;dug=0; }
        if(action==Action.PLACE) { if(blocks>placeLimit-placed) return false;placed+=blocks; }
        else { if(blocks>digLimit-dug) return false;dug+=blocks; }
        return true;
    }
}
