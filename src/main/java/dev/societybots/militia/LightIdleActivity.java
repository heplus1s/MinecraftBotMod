package dev.societybots.militia;

/** Pure light-worker policy; no advanced resident planner or profession execution. */
public final class LightIdleActivity {
    private LightIdleActivity() {}
    public enum Activity { HOLD, WANDER, EAT, REST }
    public record Context(boolean ownedWorker, LightUnitRecord.Status campaign, WorkerWork.Kind work,
                          WorkerWork.State state, int hunger, float health, float maxHealth,
                          boolean recovering, boolean trading, boolean wageDue, boolean occupied,
                          boolean standbyPending) {}
    public static Activity choose(Context c) {
        if (!c.ownedWorker() || c.campaign() != LightUnitRecord.Status.OWNED || c.trading()) return Activity.HOLD;
        if (WorkerWork.needsRecovery(c.health(), c.maxHealth(), c.recovering())) return Activity.REST;
        if (c.hunger() < WorkerWork.STOP_BELOW || c.state() == WorkerWork.State.NO_FOOD) return Activity.EAT;
        if (c.occupied() || c.work() != WorkerWork.Kind.IDLE || c.wageDue() || c.standbyPending()
                || c.state() != WorkerWork.State.IDLE) return Activity.HOLD;
        return Activity.WANDER;
    }
}
