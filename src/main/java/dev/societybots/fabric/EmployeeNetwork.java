package dev.societybots.fabric;

import dev.societybots.core.*;
import dev.societybots.militia.LightEmployeeControl;
import java.util.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Employee controls on the existing ManagerScreen. Tokens bind a bounded listed set, never authority. */
final class EmployeeNetwork {
    static final Identifier ACTION = new Identifier("societybots", "employee_batch_v1");
    static final Identifier VIEW = new Identifier("societybots", "employee_roster_v1");
    private record Session(UUID token, long expires, Set<UUID> listed) {}
    private record Row(UUID id, String name, String status) {}
    private static final Map<ServerPlayerEntity, Session> SESSIONS = new WeakHashMap<>();
    private static final Map<ServerPlayerEntity, Long> REQUESTS = new WeakHashMap<>();
    static void install() {
        ManagedEmployees.install();
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { SESSIONS.clear(); REQUESTS.clear(); });
        ServerPlayNetworking.registerGlobalReceiver(ACTION, (server, player, handler, buf, responder) -> {
            try {
                if (buf.readableBytes() < 17 || buf.readableBytes() > 2048) return;
                UUID token = buf.readUuid(); int op = buf.readUnsignedByte();
                EmployeeBatch.Request request = null;
                if (op > 0 && op <= EmployeeBatch.Command.values().length) {
                    int count = buf.readVarInt(); if (count < 1 || count > EmployeeBatch.MAX) return;
                    var ids = new LinkedHashSet<UUID>();
                    for (int i=0;i<count;i++) if (!ids.add(buf.readUuid())) return;
                    request = new EmployeeBatch.Request(EmployeeBatch.Command.values()[op-1], ids,
                            buf.readString(64), buf.readString(64), buf.readString(64));
                } else if (op != 0) return;
                if (buf.isReadable()) return;
                var command = request;
                server.execute(() -> {
                    if (!LiveHiring.human(player) || server.getPlayerManager().getPlayer(player.getUuid()) != player) return;
                    if (command == null) {
                        long now = System.nanoTime();
                        if (now - REQUESTS.getOrDefault(player, 0L) < 500_000_000L) return;
                        REQUESTS.put(player, now); send(player, "勾选员工后批量下令；工位使用已登记地点名称。"); return;
                    }
                    var session = SESSIONS.get(player);
                    if (session == null || !session.token().equals(token)) return;
                    SESSIONS.remove(player);
                    if (System.nanoTime() >= session.expires()) { send(player, "名单已过期，请重新选择。"); return; }
                    var result = EmployeeBatch.execute(command, new EmployeeBatch.Port() {
                        public boolean authorized(UUID id) { return session.listed().contains(id) && canControl(player, id); }
                        public boolean apply(UUID id, EmployeeBatch.Request r) { return EmployeeNetwork.apply(player, id, r); }
                    });
                    org.slf4j.LoggerFactory.getLogger("societybots.observation").info(
                            "SB_EMPLOYEE_BATCH command={} actor={} applied={} skipped={} failed={}",
                            result.command(), player.getUuid(), result.applied(), result.skipped(), result.failed());
                    String message = "批量指令：已执行 " + result.applied() + "，已跳过 " + result.skipped() + "，未完成 " + result.failed() + "。";
                    player.sendMessage(Text.literal(message), false); send(player, message);
                });
            } catch (RuntimeException malformed) { /* Invalid packets never mutate state. */ }
        });
    }
    static boolean canControl(ServerPlayerEntity owner, UUID id) {
        if (LightEmployeeControl.authorized(owner, id)) return true;
        var bot = owner.getServer().getPlayerManager().getPlayer(id);
        var signed = StaffEconomy.read(owner).signed().get(id);
        return signed != null && owner.getUuid().equals(signed.role().controller())
                && SocietyBotsMod.ordinaryStamp(bot) != null && bot.isAlive() && bot.getServerWorld() == owner.getServerWorld()
                && !LiveBuyout.locked(owner.getServer(), id) && !LiveRedemption.locked(owner.getServer(), id);
    }
    private static boolean apply(ServerPlayerEntity owner, UUID id, EmployeeBatch.Request request) {
        try {
            var command = request.command();
            if (command == EmployeeBatch.Command.MANAGED_ON || command == EmployeeBatch.Command.MANAGED_OFF)
                return ManagedEmployees.configure(owner, id, command == EmployeeBatch.Command.MANAGED_ON, request.site());
            if (LightEmployeeControl.authorized(owner, id)) {
                if (command == EmployeeBatch.Command.STANDBY || command == EmployeeBatch.Command.STOP)
                    ManagedEmployees.configure(owner, id, false, "");
                var source = command == EmployeeBatch.Command.FARM ? WorkSites.get(owner, WorkSites.Kind.AREA, request.site())
                        : command == EmployeeBatch.Command.HAUL ? WorkSites.get(owner, WorkSites.Kind.DEPOT, request.site()) : null;
                var target = command == EmployeeBatch.Command.FARM || command == EmployeeBatch.Command.HAUL
                        ? WorkSites.get(owner, WorkSites.Kind.DEPOT, request.destination()) : null;
                if (source != null && !source.in(owner.getServerWorld()) || target != null && !target.in(owner.getServerWorld())) return false;
                return LightEmployeeControl.apply(owner, id, command, source == null ? null : source.position(), target == null ? null : target.position());
            }
            var bot = owner.getServer().getPlayerManager().getPlayer(id);
            if (command == EmployeeBatch.Command.STANDBY || command == EmployeeBatch.Command.STOP) {
                ManagedEmployees.configure(owner, id, false, "");
                if (!ProfessionRoutine.pauseEmployee(owner, id)) return false;
                ProfessionActions.stopEmployee(owner, id); WorkAssignments.stopEmployee(owner, id);
                MilitaryWork.stopEmployee(owner, id); ConstructionWork.stopEmployee(owner, id);
                if (!HiredStandby.assigned(owner.getServer(), id)) { HiredStandby.yieldMotion(bot); return true; }
                return false;
            }
            if (AdvancedPriorities.survival(bot)) return false;
            if (command == EmployeeBatch.Command.FARM || command == EmployeeBatch.Command.HAUL) {
                var action = command == EmployeeBatch.Command.FARM ? BotOccupation.Profession.FARMER : BotOccupation.Profession.TRANSPORTER;
                return ProfessionActions.startRoutine(owner, bot.getGameProfile().getName(), action, request.site(), 1,
                        request.variant(), command == EmployeeBatch.Command.FARM ? "" : request.destination());
            }
            return command == EmployeeBatch.Command.SPECIALTY && ProfessionActions.startRoutine(owner,
                    bot.getGameProfile().getName(), request.site(), 1, request.variant(), request.destination());
        } catch (java.io.IOException | IllegalArgumentException unavailable) { return false; }
    }
    private static void send(ServerPlayerEntity owner, String notice) {
        if (!ServerPlayNetworking.canSend(owner, VIEW)) return;
        var rows = new ArrayList<Row>(); var snapshot = StaffEconomy.read(owner);
        for (var signed : snapshot.signed().values()) {
            if (rows.size() >= EmployeeBatch.MAX) break;
            var member = signed.member();
            var bot = owner.getServer().getPlayerManager().getPlayer(member.id());
            rows.add(new Row(member.id(), member.name(), "正式 · " + member.role().profession().name()
                    + (bot == null ? " · 未上线" : " · " + AdvancedPriorities.level(bot))
                    + (ManagedEmployees.enabled(owner, member.id()) ? " · 托管开启" : "")));
        }
        for (var row : LightEmployeeControl.listed(owner)) {
            if (rows.size() >= EmployeeBatch.MAX) break;
            rows.add(new Row(row.id(), row.name(), "轻量 · " + row.status()
                    + (ManagedEmployees.enabled(owner,row.id()) ? " · 托管开启" : "")));
        }
        UUID token = UUID.randomUUID();
        SESSIONS.put(owner, new Session(token, System.nanoTime()+120_000_000_000L,
                Set.copyOf(rows.stream().map(Row::id).toList())));
        var buf = PacketByteBufs.create(); buf.writeUuid(token); buf.writeString(notice, 192); buf.writeVarInt(rows.size());
        for (var row : rows) { buf.writeUuid(row.id()); buf.writeString(limit(row.name(), 64),64); buf.writeString(limit(row.status(),192),192); }
        ServerPlayNetworking.send(owner, VIEW, buf);
    }
    private static String limit(String s, int max) { return s.substring(0, Math.min(max, s.length())); }
}
