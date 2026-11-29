package dev.societybots.core;

import static dev.societybots.core.BotOccupation.*;

/** Starting aptitude only. These choices never confer a contract, title, or property. */
public enum SpawnPreset {
    STANDARD("普通居民"), MINER("矿工型"), BUILDER("建筑型"), TRANSPORTER("运输型"),
    CLERK("文职型"), STEWARD("管家型"), SOLDIER("步兵型"), OFFICER("军官型"), CAVALRY("骑兵型"),
    FARMER("农夫型"), FISHERMAN("渔夫型"), SHEPHERD("牧羊人型"), ARMORER("盔甲匠型"), BUTCHER("屠夫型"),
    CARTOGRAPHER("制图师型"), CLERIC("牧师型"), FLETCHER("制箭师型"), LEATHERWORKER("皮匠型"),
    LIBRARIAN("图书管理员型"), MASON("石匠型"), TOOLSMITH("工具匠型"), WEAPONSMITH("武器匠型"), CRAFT_GROUP("工匠");

    public static final int LEGACY_COUNT=9;

    private static final java.util.List<Profession> CRAFT_SKILLS=java.util.List.of(
            Profession.ARMORER,Profession.BUTCHER,Profession.CARTOGRAPHER,Profession.CLERIC,Profession.FLETCHER,
            Profession.LEATHERWORKER,Profession.LIBRARIAN,Profession.MASON,Profession.TOOLSMITH,Profession.WEAPONSMITH);
    public static java.util.List<SpawnPreset> managerChoices(boolean expanded) {
        var choices=java.util.List.of(STANDARD,MINER,BUILDER,STEWARD,SOLDIER,OFFICER,CAVALRY);
        return expanded?java.util.List.of(STANDARD,FARMER,MINER,BUILDER,CRAFT_GROUP,STEWARD,SOLDIER,OFFICER,CAVALRY):choices;
    }
    private final String label;
    SpawnPreset(String label) { this.label=label; }
    public String label() { return label; }
    public static SpawnPreset forProfession(Profession job) {
        return switch(job) {
            case NONE -> STANDARD;
            case HOUSEHOLD_STEWARD -> STEWARD;
            default -> SpawnPreset.valueOf(job.name());
        };
    }
    /** Materialize a concrete legacy-safe aptitude at birth and store it with the resident. */
    public static SpawnPreset resolveBirth(java.util.UUID identity,SpawnPreset requested) {
        java.util.Objects.requireNonNull(identity); java.util.Objects.requireNonNull(requested);
        SpawnPreset actual=requested;
        if(requested==STANDARD) {
            int slot=new java.util.SplittableRandom(identity.getMostSignificantBits()
                    ^ Long.rotateLeft(identity.getLeastSignificantBits(),27) ^ 0x37198a7a31ad7d11L).nextInt(4);
            actual=switch(slot) { case 0 -> FARMER; case 1 -> MINER; case 2 -> BUILDER; default -> CRAFT_GROUP; };
        }
        if(actual==CRAFT_GROUP)
            return forProfession(actual.profile(ResidentSkills.initial(identity,ResidentSkills.Origin.STANDARD)).specialty());
        return actual;
    }
    public static String professionLabel(Profession job) {
        if(CRAFT_SKILLS.contains(job)) return "工匠";
        if(job==Profession.FISHERMAN || job==Profession.SHEPHERD) return "农夫";
        if(job==Profession.TRANSPORTER || job==Profession.CLERK) return "普通居民";
        if(job==Profession.SOLDIER) return "士兵";
        if(job==Profession.BUILDER) return "建筑工";
        var caption=forProfession(job).label();
        return caption.endsWith("型") ? caption.substring(0,caption.length()-1) : caption;
    }
    public static SpawnPreset checked(int ord) {
        if(ord<0 || ord>=values().length) throw new IllegalArgumentException("unknown spawn type");
        return values()[ord];
    }
    public ResidentSkills profile(ResidentSkills seed) {
        return switch(this) {
            case STANDARD -> seed;
            case CRAFT_GROUP -> trade(seed,CRAFT_SKILLS.get(Math.floorMod(
                    seed.general()*31+seed.specialist()*17+seed.combatGeneral(),CRAFT_SKILLS.size())));
            case MINER -> trade(seed,Profession.MINER);
            case BUILDER -> trade(seed,Profession.BUILDER);
            case TRANSPORTER -> trade(seed,Profession.TRANSPORTER);
            case CLERK -> trade(seed,Profession.CLERK);
            case STEWARD -> trade(seed,Profession.HOUSEHOLD_STEWARD);
            case SOLDIER -> battle(seed,Branch.BASIC_INFANTRY,4);
            case OFFICER -> battle(seed,seed.combatSpecialty(),10);
            case CAVALRY -> battle(seed,Branch.SWORD_SHIELD,6);
            case FARMER,FISHERMAN,SHEPHERD,ARMORER,BUTCHER,CARTOGRAPHER,CLERIC,FLETCHER,LEATHERWORKER,
                    LIBRARIAN,MASON,TOOLSMITH,WEAPONSMITH -> trade(seed,Profession.valueOf(name()));
        };
    }
    private static ResidentSkills trade(ResidentSkills seed,Profession trade) {
        return new ResidentSkills(trade,seed.general(),Math.min(100,Math.max(seed.general()+1,seed.specialist())),
                seed.combatSpecialty(),seed.combatGeneral(),seed.combatSpecialist());
    }
    private static ResidentSkills battle(ResidentSkills seed,Branch branch,int bump) {
        return new ResidentSkills(seed.specialty(),seed.general(),seed.specialist(),branch,
                Math.min(100,seed.combatGeneral()+bump),Math.min(100,seed.combatSpecialist()+bump));
    }
}
