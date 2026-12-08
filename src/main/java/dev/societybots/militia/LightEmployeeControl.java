package dev.societybots.militia;

import dev.societybots.core.EmployeeBatch;
import java.io.IOException;
import java.util.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

/** Same ledger, permissions and assignWork path as single-worker interaction. */
public final class LightEmployeeControl {
    private LightEmployeeControl() {}
    public record Row(UUID id, String name, String status) {}
    public static List<Row> listed(ServerPlayerEntity owner) {
        var rows = new ArrayList<Row>();
        try {
            for (var unit : LightUnitEconomy.book(owner.getServer()).entries()) {
                if (!owner.getUuid().equals(unit.owner()) || unit.kind() != LightUnitLedger.Kind.WORKER
                        || unit.funding() == LightUnitLedger.Funding.PERSONAL_BOT) continue;
                var entity = owner.getServerWorld().getEntity(unit.id());
                rows.add(new Row(unit.id(), entity == null ? "领地工人" : entity.getName().getString(),
                        entity instanceof LightUnitEntity light ? light.statusLine() : "未加载或不在本维度"));
                if (rows.size() == EmployeeBatch.MAX) break;
            }
        } catch (IOException unavailable) { return List.of(); }
        return List.copyOf(rows);
    }
    public static boolean authorized(ServerPlayerEntity owner, UUID id) {
        var unit = LightUnitEconomy.unit(owner.getServer(), id);
        return unit != null && unit.kind() == LightUnitLedger.Kind.WORKER
                && unit.funding() != LightUnitLedger.Funding.PERSONAL_BOT
                && LightUnitEconomy.ownedBy(owner.getServer(), id, owner.getUuid())
                && owner.getServerWorld().getEntity(id) instanceof LightUnitEntity light && light.isAlive();
    }
    /** Chat grants no administrator bypass and cannot direct neutral, traded or Bot-owned workers. */
    public static boolean taskAuthorized(LightUnitLedger.Unit unit, UUID actor) {
        return unit != null && actor != null && actor.equals(unit.owner())
                && unit.kind() == LightUnitLedger.Kind.WORKER
                && unit.funding() != LightUnitLedger.Funding.PERSONAL_BOT
                && unit.campaign().status() == LightUnitRecord.Status.OWNED
                && unit.campaign().departingTo() == null && !unit.listed() && unit.sale() == null;
    }
    /** Only the direct household owner can opt a light unit into delegation. */
    public static boolean direct(LightUnitLedger.Unit unit, UUID owner) {
        return unit != null && owner != null && owner.equals(unit.owner())
                && unit.funding() == LightUnitLedger.Funding.HOUSEHOLD
                && unit.campaign().status() == LightUnitRecord.Status.OWNED
                && unit.campaign().departingTo() == null && !unit.listed() && unit.sale() == null;
    }
    public static LightUnitLedger.Unit managedUnit(ServerPlayerEntity owner, UUID id) {
        var unit = LightUnitEconomy.unit(owner.getServer(), id);
        return direct(unit, owner.getUuid()) && owner.getServerWorld().getEntity(id) instanceof LightUnitEntity light
                && light.isAlive() ? unit : null;
    }
    public static List<Row> managedListed(ServerPlayerEntity owner) {
        try {
            return LightUnitEconomy.book(owner.getServer()).entries().stream()
                .filter(unit -> direct(unit,owner.getUuid())).limit(EmployeeBatch.MAX)
                .map(unit -> new Row(unit.id(),unit.kind()==LightUnitLedger.Kind.WORKER?"领地工人":"领地卫兵",unit.kind().name())).toList();
        } catch (IOException unavailable) { return List.of(); }
    }
    public static boolean apply(ServerPlayerEntity owner, UUID id, EmployeeBatch.Command command, BlockPos source, BlockPos target) {
        if (!authorized(owner, id)) return false;
        var light = (LightUnitEntity) owner.getServerWorld().getEntity(id);
        if (command == EmployeeBatch.Command.RECALL) return light.recallToCamp(owner.getServerWorld());
        WorkerWork.Kind kind = switch (command) {
            case STANDBY, STOP -> WorkerWork.Kind.IDLE;
            case FARM -> WorkerWork.Kind.FARM;
            case HAUL -> WorkerWork.Kind.HAUL;
            default -> null;
        };
        return kind != null && (kind == WorkerWork.Kind.IDLE || source != null && target != null)
                && light.assignWork(owner.getServerWorld(), kind, source, target, owner.getUuid());
    }
}
