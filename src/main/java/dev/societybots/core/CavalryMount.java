package dev.societybots.core;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** An enlistment mount is a bound world entity, never a portable spawn egg. */
public record CavalryMount(UUID rider,UUID horse,Phase phase) {
    public enum Phase { RESERVED, ISSUED, LOST }
    public CavalryMount {
        Objects.requireNonNull(rider);
        Objects.requireNonNull(horse);
        Objects.requireNonNull(phase);
    }
    /** Store by resident ID, not contract ID, before attempting world insertion. */
    public static Optional<CavalryMount> claim(Payroll.State signed,boolean safeStable,CavalryMount previous) {
        if(signed==null || !safeStable || previous!=null
                || signed.agreement().scheme()!=Employment.Scheme.WAGED
                || signed.signedJob()!=BotOccupation.Profession.CAVALRY) return Optional.empty();
        var id=signed.agreement().bot();
        var horse=UUID.nameUUIDFromBytes(("societybots:cavalry:first:"+id).getBytes(StandardCharsets.UTF_8));
        return Optional.of(new CavalryMount(id,horse,Phase.RESERVED));
    }
    /** A missing/unloaded animal is not death and never authorizes another insertion. */
    public CavalryMount observed(UUID entity,boolean adultHorse,boolean tame,boolean saddled,UUID boundRider) {
        return phase==Phase.RESERVED && horse.equals(entity) && rider.equals(boundRider) && adultHorse && tame && saddled
                ?new CavalryMount(rider,horse,Phase.ISSUED):this;
    }
    public CavalryMount lost(UUID entity,boolean verifiedDeath) {
        return phase==Phase.ISSUED && horse.equals(entity) && verifiedDeath
                ?new CavalryMount(rider,horse,Phase.LOST):this;
    }
    public boolean ready(UUID entity,boolean alive,boolean saddled,UUID boundRider) {
        return phase==Phase.ISSUED && horse.equals(entity) && alive && saddled && rider.equals(boundRider);
    }
    /** An officer may use their own horse or borrow an unassigned household horse without changing ownership. */
    public static boolean officerMayUse(UUID officer,UUID household,UUID horseOwner,boolean assigned) {
        return officer!=null && household!=null && horseOwner!=null
                && (officer.equals(horseOwner) || !assigned && household.equals(horseOwner));
    }
}
