package dev.societybots.core;

/** Stable priority order; accepted work remains binding even while waiting for supplies. */
public final class AdvancedArbitration {
    public enum Level { SELF_PRESERVATION, BINDING_WORK, STAGE0, HIRED_STANDBY, FREE_AUTONOMY }
    private AdvancedArbitration() {}
    public static Level choose(boolean survival, boolean binding, boolean stage0, boolean hired) {
        if (survival) return Level.SELF_PRESERVATION;
        if (binding) return Level.BINDING_WORK;
        if (stage0) return Level.STAGE0;
        return hired ? Level.HIRED_STANDBY : Level.FREE_AUTONOMY;
    }
}
