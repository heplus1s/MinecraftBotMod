package dev.societybots.fabric;

import dev.societybots.core.BotOccupation.Profession;
import dev.societybots.core.ProfessionChains;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.LoggerFactory;

/** Observations emitted by existing handlers, not a second scheduler. */
final class ProfessionTrace {
    private ProfessionTrace() {}
    static void step(ServerPlayerEntity bot, Profession profession, String step) {
        if (ProfessionChains.steps(profession).contains(step))
            LoggerFactory.getLogger("SocietyBots/Professions").info(
                    "SB_PROFESSION bot={} profession={} step={}", bot.getName().getString(), profession, step);
    }
}
