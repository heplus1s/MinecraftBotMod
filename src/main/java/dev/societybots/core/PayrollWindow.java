package dev.societybots.core;

/** All dates are active server game days, not the visible day/night clock or wall time. */
public final class PayrollWindow {
    public static final int DAYS=5;
    public static final int OFF=99;
    public static final long DAY=WagePricing.GAME_DAY_TICKS;
    public enum Status { TOO_EARLY, EARLY, DUE, GRACE, OVERDUE }
    private PayrollWindow() {}
    public static Status status(long now,long due) {
        if(now<0 || due<1) throw new IllegalArgumentException("invalid pay date");
        long delta=now-due, window=DAYS*DAY;
        if(delta< -window) return Status.TOO_EARLY;
        if(delta<0) return Status.EARLY;
        if(delta==0) return Status.DUE;
        return delta<=window?Status.GRACE:Status.OVERDUE;
    }
    public static boolean automatic(long now,long due,int offset) {
        return offset>=-DAYS && offset<=DAYS && now>=0 && due>0 && now-due>=offset*DAY;
    }
    public static boolean valid(int offset) { return offset==OFF || offset>=-DAYS && offset<=DAYS; }
}
