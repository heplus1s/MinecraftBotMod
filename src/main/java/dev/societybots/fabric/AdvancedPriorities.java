package dev.societybots.fabric;

import dev.societybots.core.AdvancedArbitration;
import net.minecraft.server.network.ServerPlayerEntity;

/** One live observation shared by the existing advanced-resident tick paths. */
final class AdvancedPriorities {
    private AdvancedPriorities() {}
    static boolean eligible(ServerPlayerEntity bot) {
        return SocietyBotsMod.ordinaryStamp(bot) != null
                && !LiveBuyout.locked(bot.getServer(), bot.getUuid())
                && !LiveRedemption.locked(bot.getServer(), bot.getUuid());
    }
    static AdvancedArbitration.Level level(ServerPlayerEntity bot) {
        var server = bot.getServer(); var id = bot.getUuid();
        return AdvancedArbitration.choose(ResidentSurvival.mustSuspend(bot),
                HiredStandby.assigned(server, id) || LiveHiring.negotiating(server, id),
                IndependentAutonomy.stage0Needed(bot), !LightBuyerAccess.liveIndependent(bot));
    }
    static boolean survival(ServerPlayerEntity bot) {
        return SocietyBotsMod.ordinaryStamp(bot) != null
                ? level(bot) == AdvancedArbitration.Level.SELF_PRESERVATION : ResidentSurvival.mustSuspend(bot);
    }
    static boolean autonomous(ServerPlayerEntity bot) {
        if (!eligible(bot)) return false;
        var level = level(bot);
        return level == AdvancedArbitration.Level.STAGE0 || level == AdvancedArbitration.Level.FREE_AUTONOMY
                || level == AdvancedArbitration.Level.SELF_PRESERVATION && ResidentSurvival.needsForage(bot)
                    && !HiredStandby.assigned(bot.getServer(), bot.getUuid());
    }
}
