package dev.societybots.core;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Shared model, with one queued/running request per actor per lane and a common capacity limit. */
public final class ModelLanes {
    public enum Lane { ACTION, LANGUAGE }
    private record Key(UUID actor,Lane lane) {}
    private record Job<T>(Key key,Supplier<CompletableFuture<T>> call,CompletableFuture<T> output,long deadline) {}
    private final int limit,capacity;
    private final long waitMillis;
    private final Deque<Job<?>> queue=new ArrayDeque<>();
    private final Set<Key> admitted=new HashSet<>();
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
                System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(waitMillis));
        boolean start;
        synchronized(this) {
            if(admitted.contains(key) || (running>=limit && queue.size()>=capacity)) return Optional.empty();
            admitted.add(key);
            start=running<limit;
            if(start) running++;
            else queue.addLast(job);
        }
        if(start) launch(job);
        else CompletableFuture.delayedExecutor(waitMillis,TimeUnit.MILLISECONDS).execute(()->expire(job));
        return Optional.of(job.output());
    }
    private void expire(Job<?> job) {
        synchronized(this) {
            if(!queue.remove(job)) return;
            admitted.remove(job.key());
        }
        job.output().completeExceptionally(new TimeoutException("model queue deadline"));
    }
    private <T> void launch(Job<T> job) {
        CompletableFuture<T> task;
        try { task=System.nanoTime()-job.deadline()>=0
                ?CompletableFuture.failedFuture(new TimeoutException("model queue deadline"))
                :Objects.requireNonNull(job.call().get()); }
        catch(RuntimeException failure) { task=CompletableFuture.failedFuture(failure); }
        task.whenComplete((result,error)->{
            Job<?> next;
            synchronized(this) {
                admitted.remove(job.key());
                next=queue.pollFirst();
                if(next==null) running--;
            }
            if(next!=null) launch(next);
            if(error==null) job.output().complete(result);
            else job.output().completeExceptionally(error);
        });
    }
}
