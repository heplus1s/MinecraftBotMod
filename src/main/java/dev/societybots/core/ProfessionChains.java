package dev.societybots.core;

import java.util.List;
import static dev.societybots.core.BotOccupation.Profession;

/** Canonical specialty occupations: SpawnPreset slots 1 through LEGACY_COUNT - 1.
 * Steps describe observations in the existing work handlers, never permissions. */
public final class ProfessionChains {
    private ProfessionChains() {}
    public static final List<Profession> PROFESSIONS = List.of(Profession.MINER, Profession.BUILDER,
            Profession.TRANSPORTER, Profession.CLERK, Profession.HOUSEHOLD_STEWARD,
            Profession.SOLDIER, Profession.OFFICER, Profession.CAVALRY);
    public static List<String> steps(Profession job) {
        return switch (job) {
            case MINER -> List.of("MINE", "COLLECT", "DEPOSIT_OR_SELL");
            case BUILDER -> List.of("PLACE", "VERIFY", "REPORT");
            case TRANSPORTER -> List.of("PICKUP", "DELIVER", "REPORT");
            case CLERK -> List.of("STOCKTAKE", "REPORT");
            case HOUSEHOLD_STEWARD -> List.of("STOCKTAKE", "HOUSEHOLD_REVIEW", "REPORT");
            case SOLDIER -> List.of("MARCH", "OBSERVE_OR_FIGHT", "GUARD", "REPORT");
            case OFFICER -> List.of("MUSTER", "MARCH", "OBSERVE_OR_FIGHT", "GUARD", "REPORT");
            case CAVALRY -> List.of("MOUNT", "MARCH", "OBSERVE_OR_FIGHT", "GUARD", "REPORT");
            default -> List.of();
        };
    }
    public static boolean mayRun(AdvancedArbitration.Level level) {
        return level == AdvancedArbitration.Level.FREE_AUTONOMY;
    }
    public static boolean mayRecruit(boolean independent, boolean settled, boolean policy, boolean sealed,
                                     AdvancedArbitration.Level level) {
        return independent && settled && policy && !sealed && mayRun(level);
    }
    public static boolean maySell(boolean shopLoaded, boolean atCounter, int recorded, int held) {
        return shopLoaded && atCounter && recorded >= 4 && held >= 4;
    }
}
