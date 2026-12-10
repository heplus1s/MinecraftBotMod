package dev.societybots.survival;
/** Recursive deterministic tree. Suspension retains the child and its state. */
public abstract class TaskNode<C> {
    private TaskNode<C> child; private boolean suspended;
    protected abstract TaskNode<C> onTick(C context);
    protected abstract boolean isDone(C context);
    protected boolean sameTask(TaskNode<C> other) { return this==other; }
    protected void onSuspend(C context) {}
    protected void onResume(C context) {}
    public final boolean tickTree(C context) {
        if(isDone(context)) return true;
        if(suspended) resume(context);
        TaskNode<C> next=onTick(context);
        if(next!=null) {
            if(child==null || !child.sameTask(next)) { if(child!=null) child.suspend(context);child=next; }
            child.tickTree(context);
        } else if(child!=null) { child.suspend(context);child=null; }
        return isDone(context);
    }
    public final void suspend(C context) { if(!suspended) { suspended=true;if(child!=null) child.suspend(context);onSuspend(context); } }
    public final void resume(C context) { if(suspended) { suspended=false;onResume(context);if(child!=null) child.resume(context); } }
    public final TaskNode<C> child() { return child; }
}
