package dev.societybots.core;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Shared model, with one queued/running request per actor per lane and a common capacity limit. */
public final class ModelLanes {
    public enum Lane { ACTION, LANGUAGE, SURVIVAL, PLANNER }
    private static final ExecutorService PLANNERS = Executors.newFixedThreadPool(4, task -> {
        var worker = new Thread(task, "societybots-planner");
        worker.setDaemon(true);
        return worker;
    });
    private record Key(UUID actor,Lane lane) {}
    private record Job<T>(Key key,Supplier<CompletableFuture<T>> call,CompletableFuture<T> output,long deadline,
                          CompletableFuture<Void> cancellation) {}
    private final int limit,capacity;
    private final long waitMillis;
    private final Deque<Job<?>> queue=new ArrayDeque<>();
    private final Map<Key,Job<?>> admitted=new HashMap<>();
    private int running;
    public ModelLanes(int limit,int capacity,long waitMillis) {
        if(limit<1 || limit>4 || capacity<0 || capacity>16 || waitMillis<1 || waitMillis>8000)
            throw new IllegalArgumentException("invalid model lane configuration");
        this.limit=limit; this.capacity=capacity; this.waitMillis=waitMillis;
    }
    public <T> Optional<CompletableFuture<T>> submit(UUID actor,Supplier<CompletableFuture<T>> call) {
        return submit(actor,Lane.ACTION,call);
    }
    public <T> Optional<CompletableFuture<T>> submit(UUID actor,Lane lane,Supplier<CompletableFuture<T>> call) {
        var key=new Key(Objects.requireNonNull(actor),Objects.requireNonNull(lane));
        var job=new Job<T>(key,Objects.requireNonNull(call),new CompletableFuture<>(),
                System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(waitMillis),new CompletableFuture<>());
        boolean start;
        Job<?> displaced=null,preempt=null;
        synchronized(this) {
            if(admitted.containsKey(key)) return Optional.empty();
            if(running>=limit && queue.size()>=capacity) {
                if(lane!=Lane.SURVIVAL) {
                    var it=queue.iterator();
                    while(it.hasNext()) {
                        var waiting=it.next();
                        if(waiting.key().lane()==Lane.SURVIVAL) {
                            displaced=waiting; it.remove(); admitted.remove(waiting.key(),waiting); break;
                        }
                    }
                }
                if(displaced==null) return Optional.empty();
            }
            admitted.put(key,job);
            start=running<limit;
            if(start) running++;
            else {
                queue.addLast(job);
                if(lane==Lane.ACTION) preempt=admitted.values().stream()
                        .filter(j->j.key().lane()==Lane.SURVIVAL && !queue.contains(j)).findFirst().orElse(null);
            }
        }
        if(displaced!=null) displaced.output().completeExceptionally(new CancellationException("explicit model priority"));
        if(preempt!=null) preempt.cancellation().complete(null);
        if(start) launch(job);
        else CompletableFuture.delayedExecutor(waitMillis,TimeUnit.MILLISECONDS).execute(()->expire(job));
        return Optional.of(job.output());
    }
    /** Explicit orders may release a queued/running survival request before claiming the action lane. */
    public void cancel(UUID actor,Lane lane) {
        Job<?> job;
        boolean queued;
        synchronized(this) {
            job=admitted.get(new Key(actor,lane));
            if(job==null) return;
            queued=queue.remove(job);
            if(queued) admitted.remove(job.key(),job);
        }
        if(queued) job.output().cancel(false);
        else job.cancellation().complete(null);
    }
    private Job<?> next() {
        var it=queue.iterator();
        while(it.hasNext()) {
            var job=it.next();
            if(job.key().lane()!=Lane.SURVIVAL) { it.remove(); return job; }
        }
        return queue.pollFirst();
    }
    private void expire(Job<?> job) {
        synchronized(this) {
            if(!queue.remove(job)) return;
            admitted.remove(job.key(),job);
        }
        job.output().completeExceptionally(new TimeoutException("model queue deadline"));
    }
    /** Even a blocking planner supplier can never run on the submitting server thread. */
    private <T> void launch(Job<T> job) {
        if (job.key().lane() == Lane.PLANNER) PLANNERS.execute(() -> invoke(job));
        else invoke(job);
    }
    private <T> void invoke(Job<T> job) {
        CompletableFuture<T> task;
        try { task=job.cancellation().isDone()
                ?CompletableFuture.failedFuture(new CancellationException("model request cancelled"))
                :System.nanoTime()-job.deadline()>=0
                ?CompletableFuture.failedFuture(new TimeoutException("model queue deadline"))
                :Objects.requireNonNull(job.call().get()); }
        catch(RuntimeException failure) { task=CompletableFuture.failedFuture(failure); }
        task.whenComplete((result,error)->{
            Job<?> next;
            synchronized(this) {
                admitted.remove(job.key(),job);
                next=next();
                if(next==null) running--;
            }
            if(next!=null) launch(next);
            if(error==null) job.output().complete(result);
            else job.output().completeExceptionally(error);
        });
        CompletableFuture<T> active=task;
        job.cancellation().thenRun(()->active.cancel(true));
    }
}
