package dev.societybots.survival;
/** One server-wide pool. Worker threads spend actual expansion tokens; world scans stay on server thread. */
public final class TickBudget {
    public static final int SCANS=1500,NODES=2000,ACTIONS=60;
    private final java.util.Set<Object> actors=new java.util.HashSet<>();
    private long tick=Long.MIN_VALUE; private int scans,nodes,actions;
    private int peakScans,peakNodes,peakActions;
    public synchronized void begin(long now) { if(tick!=now) { tick=now;scans=nodes=actions=0;actors.clear(); } }
    public synchronized boolean scan() { if(scans>=SCANS) return false; scans++;peakScans=Math.max(peakScans,scans);return true; }
    public synchronized boolean node() { if(nodes>=NODES) return false;nodes++;peakNodes=Math.max(peakNodes,nodes);return true; }
    public synchronized boolean action() { if(actions>=ACTIONS) return false;actions++;peakActions=Math.max(peakActions,actions);return true; }
    public synchronized boolean action(Object actor) { if(actors.contains(actor) || actions>=ACTIONS) return false;actors.add(actor);actions++;peakActions=Math.max(peakActions,actions);return true; }
    public synchronized int scans() { return scans; }
    public synchronized int nodes() { return nodes; }
    public synchronized int actions() { return actions; }
    /** Maximum per-tick usage observed since the last drain; tick resets retain these peaks. */
    public synchronized int drainPeakScans() { int peak=peakScans;peakScans=0;return peak; }
    public synchronized int drainPeakNodes() { int peak=peakNodes;peakNodes=0;return peak; }
    public synchronized int drainPeakActions() { int peak=peakActions;peakActions=0;return peak; }
}
