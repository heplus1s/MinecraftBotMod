package dev.societybots.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import static dev.societybots.core.BotOccupation.*;

/** A resident's aptitude is keyed to identity and birth profile, never the current contract. */
public record ResidentSkills(Profession specialty, int general, int specialist,
                             Branch combatSpecialty, int combatGeneral, int combatSpecialist) {
    public enum Origin { STANDARD, BUYOUT_START, STEWARD_SPECIALIST, OFFICER_SPECIALIST }
    private static final List<Profession> TRADES=Arrays.stream(Profession.values()).filter(p->p!=Profession.NONE
            && !p.military() && p!=Profession.HOUSEHOLD_STEWARD).toList();
    private static final List<Branch> MILITARY=List.of(Branch.SWORD_SHIELD,Branch.AXE_SHIELD,Branch.ARCHER,Branch.CROSSBOWMAN,Branch.TRIDENT);
    public ResidentSkills {
        if ((specialty!=Profession.NONE && specialty!=Profession.HOUSEHOLD_STEWARD && !TRADES.contains(specialty))
                || (combatSpecialty!=Branch.BASIC_INFANTRY && !MILITARY.contains(combatSpecialty)))
            throw new IllegalArgumentException("invalid skill profile");
        for(int score:new int[]{general,specialist,combatGeneral,combatSpecialist})
            if(score<0 || score>100) throw new IllegalArgumentException("invalid skill score");
    }
    public static ResidentSkills initial(UUID resident,Origin origin) {
        Objects.requireNonNull(resident); Objects.requireNonNull(origin);
        var random=new SplittableRandom(resident.getMostSignificantBits()
                ^ Long.rotateLeft(resident.getLeastSignificantBits(),43) ^ 0xd2ea14b24ac1f910L);
        if(origin==Origin.BUYOUT_START) {
            int general=random.nextInt(22,46), combat=random.nextInt(20,44);
            return new ResidentSkills(Profession.NONE,general,general,Branch.BASIC_INFANTRY,combat,combat);
        }
        var trade=TRADES.get(random.nextInt(TRADES.size()));
        return new ResidentSkills(origin==Origin.STEWARD_SPECIALIST?Profession.HOUSEHOLD_STEWARD:trade,random.nextInt(48,68),
                random.nextInt(71,94),MILITARY.get(random.nextInt(MILITARY.size())),random.nextInt(46,66),random.nextInt(70,93));
    }
    public int work(Profession work) { return work!=Profession.NONE && work==specialty?specialist:general; }
    public int combat(Branch branch) { return branch==combatSpecialty?combatSpecialist:combatGeneral; }
    /** Suggested relative valuation only, never a wage, charge, or redemption change. */
    public BigDecimal valuation(BigDecimal base,boolean military) {
        if(base==null || base.signum()<=0 || base.precision()>24) throw new IllegalArgumentException("invalid base valuation");
        int score=military?(2*combatGeneral+combatSpecialist)/3:(2*general+specialist)/3;
        return base.multiply(BigDecimal.valueOf(100+score,2)).setScale(2,RoundingMode.HALF_UP);
    }
    /** A work-role check only. World, task, material and permission checks still apply. */
    public static boolean roleAllowsWork(BotOccupation role,Profession work) {
        return TRADES.contains(work) && !role.profession().military()
                && (role.contract()==Employment.Scheme.BUYOUT || role.profession()==work);
    }
    /** Supported infantry equipment policy; never removes or spawns inventory items. */
    public static boolean basicInfantryItem(String item) {
        return item!=null && item.matches("minecraft:(wooden_sword|stone_sword|shield|leather_(helmet|chestplate|leggings|boots))");
    }
}
