package dev.societybots.survival;
/** One server-wide pool. Worker threads spend actual expansion tokens; world scans stay on server thread. */
public final class TickBudget {
    public static final int SCANS=1500,NODES=2000,ACTIONS=60;
    private final java.util.Set<Object> actors=new java.util.HashSet<>();
    private long tick=Long.MIN_VALUE; private int scans,nodes,actions;
    public synchronized void begin(long now) { if(tick!=now) { tick=now;scans=nodes=actions=0;actors.clear(); } }
    public synchronized boolean scan() { if(scans>=SCANS) return false; scans++;return true; }
    public synchronized boolean node() { if(nodes>=NODES) return false;nodes++;return true; }
    public synchronized boolean action() { if(actions>=ACTIONS) return false;actions++;return true; }
    public synchronized boolean action(Object actor) { if(actors.contains(actor) || actions>=ACTIONS) return false;actors.add(actor);actions++;return true; }
    public synchronized int scans() { return scans; }
    public synchronized int nodes() { return nodes; }
    public synchronized int actions() { return actions; }
}
