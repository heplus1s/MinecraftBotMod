package dev.societybots.fabric;

import dev.societybots.core.Employment;
import dev.societybots.core.Roster;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/** On-demand administrator diagnostics. Neither the public staff view nor employment reveals personal balances. */
final class StaffDetailsNetwork {
    private static final Identifier REQUEST = new Identifier("societybots", "staff_details_request_v1");
    private static final Identifier VIEW = new Identifier("societybots", "staff_details_view_v1");
    private static final Map<ServerPlayerEntity, DetailLimit> LAST = new WeakHashMap<>();
    private record DetailLimit(int tick, UUID request) {}

    private StaffDetailsNetwork() {}

    static void install() {
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, viewer, handler, packet, sender) -> {
            if (packet.readableBytes() < 18 || packet.readableBytes() > 69) return;
            try {
                UUID request = packet.readUuid();
                String name = packet.readString(16);
                if (packet.isReadable() || !Roster.validName(name)) return;
                server.execute(() -> send(server, viewer, request, name));
            } catch (RuntimeException ignored) {
                // An invalid request must not change state.
            }
        });
    }

    private static void send(MinecraftServer server, ServerPlayerEntity viewer, UUID request, String name) {
        if (server.getPlayerManager().getPlayer(viewer.getUuid()) != viewer || !viewer.isAlive()
                || !ResidentActors.canConfigure(viewer.getCommandSource()) || !ServerPlayNetworking.canSend(viewer, VIEW)) return;
        int tick = server.getTicks();
        DetailLimit previous = LAST.get(viewer);
        if (previous != null && (previous.request().equals(request) || tick - previous.tick() < 8)) return;
        LAST.put(viewer, new DetailLimit(tick, request));

        var roster = BotLifecycle.entries(server);
        var bot = roster.stream().filter(entry -> entry.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        String employment = "档案不可用", owner = "无法核实", rank = "无法核实", activity = "未找到该居民";
        String balance = "无法核实", land = "无法核实";
        if (bot != null) {
            UUID id = bot.id();
            try {
                Employment entry = LiveHiring.employment(LiveHiring.read(server), id);
                employment = switch (entry.scheme()) {
                    case INDEPENDENT -> "独立";
                    case WAGED -> "受雇";
                    case BUYOUT -> "买断";
                };
                UUID employer = entry.employer();
                if (employer == null) {
                    owner = "无雇主";
                } else {
                    var onlineOwner = server.getPlayerManager().getPlayer(employer);
                    owner = onlineOwner != null ? onlineOwner.getGameProfile().getName()
                            : roster.stream().filter(person -> person.id().equals(employer)).map(Roster.Bot::name)
                              .findFirst().orElse("雇主不在线");
                }
            } catch (IOException ignored) {
                // Report the ledger as unavailable rather than guessing the Bot's affiliation.
            }
            rank = switch (LiveNobility.rank(server, id).name()) {
                case "LORD" -> "领主";
                case "KING" -> "国王";
                default -> "无爵位";
            };
            activity = activity(server, id);
            BigDecimal cash = VillageSettlements.titleSavings(server, id);
            balance = cash == null ? "银行暂不可查询" : cash.stripTrailingZeros().toPlainString() + " 央行券";
            land = holdings(server, id);
        }

        var reply = PacketByteBufs.create();
        reply.writeUuid(request);
        field(reply, employment);
        field(reply, owner);
        field(reply, rank);
        field(reply, activity);
        field(reply, balance);
        field(reply, land);
        ServerPlayNetworking.send(viewer, VIEW, reply);
    }

    private static void field(net.minecraft.network.PacketByteBuf packet, String field) {
        packet.writeString(field.length() > 96 ? field.substring(0, 96) : field, 96);
    }

    private static String activity(MinecraftServer server, UUID id) {
        var actor = server.getPlayerManager().getPlayer(id);
        if (!ResidentActors.ordinary(actor, true)) return "未上线或暂不能活动";
        if (ResidentSurvival.busy(server, id)) return "正在补给或避险";
        if (MilitaryWork.busy(server, id)) return "正在执行军令";
        if (ConstructionWork.busy(server, id) || BlueprintProjects.explicitBusy(server, id)) return "正在建设";
        if (ProfessionActions.busy(server, id) || WorkAssignments.busy(server, id) || LiveWork.busy(server, id))
            return "正在执行工作";
        String independent = IndependentAutonomy.activity(actor);
        return independent == null || independent.isBlank() ? "在线，暂无已确认的工作" : independent;
    }

    private static String holdings(MinecraftServer server, UUID id) {
        boolean hasRecord = false;
        for (ServerWorld world : server.getWorlds()) {
            BlockPos estate = VillageLandPurchases.pendingCenter(world, id);
            BlockPos residence = VillageLandPurchases.pendingResidenceCenter(world, id);
            hasRecord |= estate != null || residence != null;
            if (estate != null && VillageLandPurchases.approved(world, id, estate)) return "家园领地已核验";
            if (residence != null && VillageLandPurchases.residenceApproved(world, id, residence)) return "个人私产已核验";
        }
        return hasRecord ? "有申请记录，暂未核验产权" : "未查到已登记的家园或私产";
    }
}
