package dev.societybots.fabric;

import dev.societybots.core.WorkProgress;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

/** Employment and vanilla player position are already durable. Never teleport or periodically re-anchor. */
final class HiredStandby {
    private static final Map<MinecraftServer, Map<UUID, Stand>> STATES = new WeakHashMap<>();
    private static final class Stand {
        final ServerPlayerEntity bot;
        WorkWalk walk;
        Stand(ServerPlayerEntity bot) { this.bot = bot; }
        void stop() { if (walk != null) walk.stop(); walk = null; }
    }
    private HiredStandby() {}
    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var stands = STATES.remove(server);
            if (stands != null) stands.values().forEach(Stand::stop);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var stands = STATES.computeIfAbsent(server, unused -> new HashMap<>());
            stands.entrySet().removeIf(entry -> {
                var stand = entry.getValue();
                if (server.getPlayerManager().getPlayer(entry.getKey()) != stand.bot) { stand.stop(); return true; }
                if (busy(stand.bot)) stand.stop();
                else if (stand.walk != null && stand.walk.tick() != WorkWalk.Result.MOVING) stand.stop();
                return false;
            });
            if (server.getTicks() % 20 != 0) return;
            try {
                var journal = LiveHiring.read(server);
                stands.entrySet().removeIf(entry -> {
                    if (WorkProgress.standby(LiveHiring.employment(journal, entry.getKey()), false)) return false;
                    entry.getValue().stop(); return true;
                });
                for (var row : journal.entries()) {
                    var employment = row.agreement();
                    var bot = server.getPlayerManager().getPlayer(employment.bot());
                    if (SocietyBotsMod.ordinaryStamp(bot) == null
                            || !WorkProgress.standby(employment, busy(bot)) || stands.containsKey(bot.getUuid())) continue;
                    var stand = new Stand(bot);
                    stands.put(bot.getUuid(), stand);
                    ResidentBreaks.interrupt(server, bot.getUuid());
                    CarpetMotion.open(bot).ifPresent(CarpetMotion::stop);
                    var owner = server.getPlayerManager().getPlayer(employment.employer());
                    // One bounded approach per live session. An unreachable/offline employer means stay here.
                    if (LiveHiring.human(owner) && owner.getServerWorld() == bot.getServerWorld())
                        stand.walk = WorkWalk.toPoint(bot, owner.getBlockPos()).orElse(null);
                }
            } catch (IOException | IllegalArgumentException unavailable) {
                stands.values().forEach(Stand::stop);
            }
        });
    }
    private static boolean busy(ServerPlayerEntity bot) {
        var server = bot.getServer(); var id = bot.getUuid();
        return !bot.isAlive() || bot.hasVehicle() || bot.isSleeping() || ResidentSurvival.mustSuspend(bot)
            || ResidentSurvival.busy(server, id) || assigned(server, id)
            || LiveBuyout.locked(server, id) || LiveRedemption.locked(server, id);
    }
    static boolean assigned(MinecraftServer server, UUID id) {
        return ProfessionActions.busy(server, id) || WorkAssignments.busy(server, id) || LiveWork.busy(server, id)
            || ConstructionWork.busy(server, id) || MilitaryWork.busy(server, id) || BlueprintProjects.explicitBusy(server, id);
    }
}
