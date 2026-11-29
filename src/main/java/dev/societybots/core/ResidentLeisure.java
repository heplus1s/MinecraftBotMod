package dev.societybots.core;

import java.util.Objects;

/** Contract distinction for optional, interruptible in-game leisure. Does not authorize spending. */
public final class ResidentLeisure {
    private ResidentLeisure() {}
    public enum Activity { NONE, OFF_SHIFT_REST, OFF_SHIFT_VISIT, IDLE_REST, IDLE_VISIT }
    public record Conditions(boolean safe,boolean hasAssignedWork,boolean paidNightDuty,boolean venueReachable,
                             long daylightTick,long now,long nextAllowed) {}
    public static boolean withinLeisureHours(Employment.Scheme scheme,long daylightTick) {
        return switch(scheme) {
            case WAGED -> Math.floorMod(daylightTick,WagePricing.GAME_DAY_TICKS)>=WorkShifts.NIGHT_START;
            case BUYOUT -> true;
            case INDEPENDENT -> false;
        };
    }
    public static Activity choose(Employment.Scheme scheme,ResidentTraits traits,Conditions c,int roll) {
        Objects.requireNonNull(scheme); Objects.requireNonNull(traits); Objects.requireNonNull(c);
        if(roll<0 || roll>=100) throw new IllegalArgumentException("roll");
        if(!c.safe() || c.hasAssignedWork() || c.paidNightDuty() || c.now()<0 || c.now()<c.nextAllowed()
                || !withinLeisureHours(scheme,c.daylightTick()))
            return Activity.NONE;
        return switch(scheme) {
            case WAGED -> c.venueReachable() && roll<traits.sociability()?Activity.OFF_SHIFT_VISIT:Activity.OFF_SHIFT_REST;
            case BUYOUT -> roll>=2+(100-traits.industry())/8?Activity.NONE:
                    c.venueReachable() && roll<Math.max(1,traits.exploration()/15)?Activity.IDLE_VISIT:Activity.IDLE_REST;
            case INDEPENDENT -> Activity.NONE; // independent residents' existing free-time policy is separate.
        };
    }
}
