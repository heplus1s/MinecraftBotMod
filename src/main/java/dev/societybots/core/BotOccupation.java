package dev.societybots.core;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Occupation, labor contract and manual military specialty are independent axes. */
public record BotOccupation(Employment.Scheme contract, UUID controller, Labor labor,
                            Profession profession, Branch branch) {
    public enum Labor { STANDARD, OWNED_LABOR }
    public enum Profession {
        NONE, ARMORER, BUTCHER, CARTOGRAPHER, CLERIC, FARMER, FISHERMAN, FLETCHER,
        LEATHERWORKER, LIBRARIAN, MASON, SHEPHERD, TOOLSMITH, WEAPONSMITH,
        MINER, BUILDER, TRANSPORTER, CLERK, HOUSEHOLD_STEWARD, SOLDIER, OFFICER, CAVALRY;
        public boolean enlisted() { return this==SOLDIER || this==CAVALRY; }
        public boolean military() { return enlisted() || this==OFFICER; }
    }
    public enum Delegation { HOUSEHOLD_TASK, MILITARY_DUTY }
    public enum Branch { AUTO, SWORD_SHIELD, AXE_SHIELD, ARCHER, CROSSBOWMAN, TRIDENT, BASIC_INFANTRY }
    public record Kit(boolean sword, boolean axe, boolean shield, boolean bow, boolean crossbow,
                      boolean ammunition, boolean crossbowLoaded, boolean trident) {}
    public BotOccupation {
        Objects.requireNonNull(contract); Objects.requireNonNull(labor);
        Objects.requireNonNull(profession); Objects.requireNonNull(branch);
        if ((controller==null)!=(contract==Employment.Scheme.INDEPENDENT)
                || labor==Labor.OWNED_LABOR && contract!=Employment.Scheme.BUYOUT
                || profession==Profession.HOUSEHOLD_STEWARD && contract!=Employment.Scheme.WAGED
                || !profession.military() && branch!=Branch.AUTO
                || profession==Profession.CAVALRY && (contract!=Employment.Scheme.WAGED || branch!=Branch.AUTO))
            throw new IllegalArgumentException("invalid role/contract combination");
    }
    public Optional<BotOccupation> assign(UUID requester, Profession job, Branch specialty) {
        if (controller==null || !controller.equals(requester)) return Optional.empty();
        return Optional.of(new BotOccupation(contract,controller,labor,job,specialty));
    }
    /** Financial authority is separate from both household and military task delegation. */
    public boolean managesFundsFor(UUID owner) {
        return owner!=null && owner.equals(controller) && contract==Employment.Scheme.WAGED
                && profession==Profession.HOUSEHOLD_STEWARD;
    }
    public Optional<Delegation> mayDirect(BotOccupation target, UUID ownUnit, UUID targetUnit) {
        if (target==null || ownUnit==null || !ownUnit.equals(targetUnit) || controller==null || !controller.equals(target.controller())) return Optional.empty();
        if (profession==Profession.HOUSEHOLD_STEWARD && !target.profession().military()
                && target.profession()!=Profession.HOUSEHOLD_STEWARD
                && (target.contract()==Employment.Scheme.WAGED
                    || target.contract()==Employment.Scheme.BUYOUT && target.labor()==Labor.OWNED_LABOR))
            return Optional.of(Delegation.HOUSEHOLD_TASK);
        if (profession==Profession.OFFICER && target.profession().enlisted()
                && (target.contract()==Employment.Scheme.WAGED || target.contract()==Employment.Scheme.BUYOUT))
            return Optional.of(Delegation.MILITARY_DUTY);
        return Optional.empty();
    }
    public Optional<Branch> readyBranch(Kit kit, boolean aquaticDuty) {
        if (!profession.military() || profession==Profession.CAVALRY) return Optional.empty(); // cavalry uses verified horse readiness, not infantry tools
        if (contract==Employment.Scheme.BUYOUT && profession==Profession.SOLDIER)
            return kit.sword()?Optional.of(Branch.BASIC_INFANTRY):Optional.empty();
        if (branch!=Branch.AUTO) return canUse(branch,kit)?Optional.of(branch):Optional.empty();
        if (aquaticDuty && canUse(Branch.TRIDENT,kit)) return Optional.of(Branch.TRIDENT);
        for (var candidate : new Branch[]{Branch.SWORD_SHIELD, Branch.CROSSBOWMAN, Branch.ARCHER,
                Branch.AXE_SHIELD, Branch.TRIDENT})
            if (canUse(candidate,kit)) return Optional.of(candidate);
        return Optional.empty();
    }
    private static boolean canUse(Branch type,Kit gear) {
        return switch(type) {
            case AUTO -> false;
            case BASIC_INFANTRY -> gear.sword();
            case SWORD_SHIELD -> gear.sword() && gear.shield();
            case AXE_SHIELD -> gear.axe() && gear.shield();
            case ARCHER -> gear.bow() && gear.ammunition();
            case CROSSBOWMAN -> gear.crossbow() && (gear.ammunition() || gear.crossbowLoaded());
            case TRIDENT -> gear.trident();
        };
    }
}
