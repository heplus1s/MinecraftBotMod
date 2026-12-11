package dev.societybots.survival;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
/** Original bounded A*: worker closures contain snapshots and values exclusively. */
public final class PathGateway implements AutoCloseable {
    public enum Status { FOUND, FAIL, BUDGET_EXHAUSTED }
    public record Step(CellPos from,CellPos to,MovePrimitive primitive,List<CellPos> clear,double cost) {
        public Step { clear=List.copyOf(clear); }
    }
    public record Plan(Status status,List<Step> steps,int expansions) { public Plan { steps=List.copyOf(steps); } }
    public record Request(CellPos start,CellPos goal,int nodeLimit,int pillars) {
        public Request { if(nodeLimit<1 || nodeLimit>2048 || pillars<0) throw new IllegalArgumentException(); }
    }
    private record State(CellPos pos,int pillars) {}
    private record Open(State state,double g,double f,long order) {}
    private record Link(State parent,Step step) {}
    private final ThreadPoolExecutor pool;
    private final AtomicInteger peakQueueDepth=new AtomicInteger();
    public PathGateway() {
        int threads=Math.max(2,Math.min(4,Runtime.getRuntime().availableProcessors()-1));
        pool=new ThreadPoolExecutor(threads,threads,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(64),r->{
            Thread t=new Thread(r,"societybots-path");t.setDaemon(true);return t;
        },new ThreadPoolExecutor.AbortPolicy());
    }
    /** Current waiting plus in-flight work; observations also contribute to the sampling peak. */
    public int queueDepth() {
        // Read active first so a queued-to-running transfer is not counted twice.
        int depth=pool.getActiveCount()+pool.getQueue().size();
        peakQueueDepth.accumulateAndGet(depth,Math::max);
        return depth;
    }
    /** Peak since the previous drain, including work still running at this sample. */
    public int drainPeakQueueDepth() {
        queueDepth();
        return peakQueueDepth.getAndSet(0);
    }
    public CompletableFuture<Plan> submit(BlockSnapshot snapshot,Request request,TickBudget budget) {
        return submit(snapshot,request,List.of(request.goal()),budget);
    }
    public CompletableFuture<Plan> submit(BlockSnapshot snapshot,Request request,Collection<CellPos> goals,TickBudget budget) {
        Set<CellPos> copied=Set.copyOf(goals);
        if(copied.isEmpty()) throw new IllegalArgumentException("empty path goals");
        try {
            var future=CompletableFuture.supplyAsync(()->{
                // A short search may finish before the submitting thread observes the executor.
                queueDepth();
                try { return search(snapshot,request,copied,budget); }
                finally { queueDepth(); } // Retain work that continued after the previous drain.
            },pool);
            queueDepth();
            return future;
        }
        catch(RejectedExecutionException busy) { return CompletableFuture.completedFuture(new Plan(Status.BUDGET_EXHAUSTED,List.of(),0)); }
    }
    public static double baseCost(MovePrimitive move) {
        return switch(move) { case WALK->20.0/4.317; case ASCEND->8; case DESCEND->7; case PILLAR->14; };
    }
    public static Step edge(BlockSnapshot s,CellPos from,CellPos to,MovePrimitive move,int pillars) {
        int dy=to.y()-from.y(),horizontal=Math.abs(to.x()-from.x())+Math.abs(to.z()-from.z());
        if(!switch(move) { case WALK->horizontal==1 && dy==0;case ASCEND->horizontal==1 && dy==1;
            case DESCEND->horizontal==1 && dy==-1;case PILLAR->horizontal==0 && dy==1 && pillars>0; }) return null;
        if(!s.stand(from) || move!=MovePrimitive.PILLAR && !s.stand(to)) return null;
        if(move==MovePrimitive.PILLAR && !s.cell(from).placeable()) return null;
        LinkedHashSet<CellPos> body=new LinkedHashSet<>(List.of(to,to.add(0,1,0)));
        if(move==MovePrimitive.ASCEND || move==MovePrimitive.PILLAR) body.add(from.add(0,2,0));
        if(move==MovePrimitive.DESCEND) body.add(to.add(0,2,0));
        double cost=baseCost(move); List<CellPos> clear=new ArrayList<>();
        for(CellPos p:body) {
            double ticks=s.cell(p).clearance();
            if(!Double.isFinite(ticks)) return null;
            if(ticks>0) { cost+=ticks*1.5;clear.add(p); }
        }
        return new Step(from,to,move,clear,cost);
    }
    private static double heuristic(CellPos p,CellPos goal) { return Math.max((Math.abs(p.x()-goal.x())+Math.abs(p.z()-goal.z()))*baseCost(MovePrimitive.WALK),Math.abs(p.y()-goal.y())*7); }
    private static double heuristic(CellPos p,Set<CellPos> goals) {
        double best=Double.POSITIVE_INFINITY;
        for(CellPos goal:goals) best=Math.min(best,heuristic(p,goal));
        return best;
    }
    public static Plan search(BlockSnapshot s,Request req,TickBudget budget) {
        return search(s,req,Set.of(req.goal()),budget);
    }
    private static Plan search(BlockSnapshot s,Request req,Set<CellPos> goals,TickBudget budget) {
        var open=new PriorityQueue<Open>(Comparator.comparingDouble(Open::f).thenComparingLong(Open::order));
        Map<State,Double> scores=new HashMap<>();Map<State,Link> links=new HashMap<>();
        State start=new State(req.start,0),best=start; double bestH=heuristic(start.pos,goals);long order=0;int nodes=0;
        scores.put(start,0d);open.add(new Open(start,0,bestH,order++));Status status=Status.FAIL;
        while(!open.isEmpty() && !Thread.currentThread().isInterrupted()) {
            if(nodes>=req.nodeLimit || !budget.node()) { status=Status.BUDGET_EXHAUSTED;break; }
            Open at=open.remove();if(at.g>scores.getOrDefault(at.state,Double.POSITIVE_INFINITY)) continue;nodes++;
            double h=heuristic(at.state.pos,goals);
            if(h<bestH) { bestH=h;best=at.state; }
            if(goals.contains(at.state.pos)) { best=at.state;status=Status.FOUND;break; }
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{0,0}}) {
                for(MovePrimitive move:MovePrimitive.values()) {
                    boolean pillar=move==MovePrimitive.PILLAR;
                    if(pillar!=(d[0]==0 && d[1]==0)) continue;
                    int dy=move==MovePrimitive.WALK?0:move==MovePrimitive.DESCEND?-1:1;
                    CellPos to=at.state.pos.add(d[0],dy,d[1]);
                    Step edge=edge(s,at.state.pos,to,move,req.pillars-at.state.pillars);
                    // After a pillar the temporary support exists in the executor, not this immutable snapshot.
                    // End this segment there and resnapshot before expanding beyond it.
                    if(edge==null) continue;
                    State next=new State(to,at.state.pillars+(pillar?1:0));double g=at.g+edge.cost;
                    if(g>=scores.getOrDefault(next,Double.POSITIVE_INFINITY)) continue;
                    scores.put(next,g);links.put(next,new Link(at.state,edge));
                    if(pillar) { if(heuristic(to,goals)<bestH) { best=next;bestH=heuristic(to,goals); } if(goals.contains(to)) status=Status.FOUND; }
                    else open.add(new Open(next,g,g+heuristic(to,goals),order++));
                }
            }
            if(goals.contains(best.pos)) { status=Status.FOUND;break; }
        }
        List<Step> path=new ArrayList<>();
        for(State p=best;!p.equals(start);) { Link link=links.get(p);if(link==null) break;path.add(link.step);p=link.parent; }
        Collections.reverse(path);
        if(status==Status.FAIL && !path.isEmpty()) status=Status.BUDGET_EXHAUSTED;
        return new Plan(status,path,nodes);
    }
    @Override public void close() { pool.shutdownNow(); }
}
