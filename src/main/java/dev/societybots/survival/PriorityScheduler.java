package dev.societybots.survival;
import java.util.*;
import java.util.function.Predicate;
public final class PriorityScheduler<C> {
    public enum Chain { SAFETY(100), FLEE(80), FOOD(60), WORK(40), IDLE_SCOUT(10); public final int priority; Chain(int p) { priority=p; } }
    public record Slot<C>(Chain chain,Predicate<C> active,TaskNode<C> task) {}
    private final List<Slot<C>> slots;private Slot<C> current;
    public PriorityScheduler(List<Slot<C>> slots) { this.slots=slots.stream().sorted(Comparator.<Slot<C>>comparingInt(s->s.chain.priority).reversed()).toList(); }
    public void tick(C context) {
        Slot<C> best=slots.stream().filter(s->s.active.test(context)).findFirst().orElse(null);
        if(best!=current) { if(current!=null) current.task.suspend(context);current=best;if(current!=null) current.task.resume(context); }
        if(current!=null) current.task.tickTree(context);
    }
    public Chain current() { return current==null?null:current.chain; }
    public void suspend(C context) { if(current!=null) current.task.suspend(context);current=null; }
}
