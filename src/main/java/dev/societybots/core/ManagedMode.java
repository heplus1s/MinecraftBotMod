package dev.societybots.core;

/** Direction is optional work, below survival, binding orders and Stage 0. No financial authority. */
public final class ManagedMode {
    private ManagedMode() {}
    public static boolean available(AdvancedArbitration.Level level) {
        return level == AdvancedArbitration.Level.HIRED_STANDBY || level == AdvancedArbitration.Level.FREE_AUTONOMY;
    }
    public static boolean mayDirect(AdvancedArbitration.Level actor, AdvancedArbitration.Level target) {
        return available(actor) && available(target);
    }
    public static boolean mayAssign(BotOccupation actor, BotOccupation target, java.util.UUID actorUnit,
                                    java.util.UUID targetUnit, AdvancedArbitration.Level actorLevel,
                                    AdvancedArbitration.Level targetLevel, BotOccupation.Delegation delegation) {
        return mayDirect(actorLevel, targetLevel)
                && actor.mayDirect(target, actorUnit, targetUnit).orElse(null) == delegation;
    }
}
