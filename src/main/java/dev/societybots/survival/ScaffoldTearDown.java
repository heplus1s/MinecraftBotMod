package dev.societybots.survival;
public final class ScaffoldTearDown extends TaskNode<ScaffoldUp.Context> {
    @Override protected boolean isDone(ScaffoldUp.Context c) { return !c.hasDebt(); }
    @Override protected TaskNode<ScaffoldUp.Context> onTick(ScaffoldUp.Context c) { c.tearLast();return null; }
}
