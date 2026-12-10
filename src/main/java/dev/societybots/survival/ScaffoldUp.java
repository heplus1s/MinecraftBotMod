package dev.societybots.survival;
public final class ScaffoldUp extends TaskNode<ScaffoldUp.Context> {
    public interface Context { int height(); boolean pillar(); boolean tearLast(); boolean hasDebt(); }
    private final int y;
    public ScaffoldUp(int y) { this.y=y; }
    @Override protected boolean isDone(Context c) { return c.height()>=y; }
    @Override protected TaskNode<Context> onTick(Context c) { c.pillar();return null; }
}
