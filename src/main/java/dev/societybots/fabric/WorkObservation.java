package dev.societybots.fabric;

import dev.societybots.core.WorkProgress;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.LoggerFactory;

/** Read-only, locale-independent server diagnostics. Positions are x,y,z tuples. */
public final class WorkObservation {
    private record Movement(String status, String reason, BlockPos target, long tick, WalkTerrain.Failure failure) {}
    private static final java.util.Map<Entity, Movement> MOVEMENT = new java.util.WeakHashMap<>();
    private WorkObservation() {}
    public static void movement(Entity bot, String status, String reason, BlockPos target) {
        movement(bot, status, reason, target, null);
    }
    public static void movement(Entity bot, String status, String reason, BlockPos target, WalkTerrain.Failure failure) {
        MOVEMENT.put(bot, new Movement(status, reason, target == null ? null : target.toImmutable(), bot.getWorld().getTime(), failure));
    }
    public static String movementInfo(Entity bot) {
        Movement last = MOVEMENT.get(bot);
        return last == null ? "movement=unobserved stuck_reason=unknown"
            : "movement=" + last.status + " stuck_reason=" + last.reason + " target=" + last.target
                + failureInfo(last.failure)
                + " observation_age_ticks=" + (bot.getWorld().getTime() - last.tick);
    }
    static String failureInfo(WalkTerrain.Failure failure) {
        if (failure == null) return "";
        BlockPos p = failure.cell();
        return " failing_cell=" + p.getX() + "," + p.getY() + "," + p.getZ() + " failed_gate=" + failure.gate();
    }
    public static String pos(Vec3d p) { return p.x + "," + p.y + "," + p.z; }
    public static void arrival(String source, String status, Entity bot, Vec3d start, BlockPos target) {
        if (target == null) return;
        BlockPos p = bot.getBlockPos();
        double dx = bot.getX() - (target.getX() + 0.5), dz = bot.getZ() - (target.getZ() + 0.5);
        LoggerFactory.getLogger("societybots.observation").info(
            "SB_ARRIVAL source={} status={} bot={} uuid={} tick={} start={} current={} target_cell={} horizontal={} chebyshev_cells={} arrived={}",
            source, status, bot.getName().getString(), bot.getUuid(), bot.getWorld().getTime(), pos(start), pos(bot.getPos()),
            target.getX() + "," + target.getY() + "," + target.getZ(), Math.hypot(dx, dz),
            Math.max(Math.abs((long)p.getX()-target.getX()), Math.max(Math.abs((long)p.getY()-target.getY()), Math.abs((long)p.getZ()-target.getZ()))),
            WorkProgress.arrived(p.getX(), p.getY(), p.getZ(), target.getX(), target.getY(), target.getZ()));
    }
    public static void supply(Entity bot, String source, String status, WorkProgress preparation, String detail) {
        long tick = bot.getWorld().getTime();
        LoggerFactory.getLogger("societybots.observation").info(
            "SB_SUPPLY source={} status={} bot={} uuid={} tick={} entity_age={} preparation_age={} limit_ticks={} detail={}",
            source, status, bot.getName().getString(), bot.getUuid(), tick, bot.age, preparation.age(tick), WorkProgress.PREPARATION_TICKS, detail);
    }
}
