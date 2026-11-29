package dev.societybots.core;

import java.math.BigDecimal;
import java.util.*;

public final class StaffTables {
    private StaffTables() {}
    public static final int MAX_VIEW_ROWS=PayrollJournal.MAX+1; // Including the reserved leadership seat.
    public enum Seat { STEWARD, OFFICER, MEMBER }
    public record Entry(UUID id,String name,BotOccupation role,ResidentSkills skills,boolean officerTrained,
                        WagePricing.ContractPrice current,Long due) {
        public Entry {
            Objects.requireNonNull(id); Objects.requireNonNull(role); Objects.requireNonNull(skills);
            if(!Roster.validName(name) || (current!=null && !current.worker().equals(id)) || (due!=null && due<0))
                throw new IllegalArgumentException("staff row");
        }
    }
    public record Row(Seat seat,Entry member,BigDecimal recommended,Long remainingTicks) {}
    public record Tables(List<Row> household,List<Row> military,String displayCurrency) {}

    public static boolean mayAppoint(UUID owner,Entry member,Seat seat) {
        if(owner==null || member==null || !owner.equals(member.role().controller())
                || member.role().contract()!=Employment.Scheme.WAGED) return false;
        return switch(seat) {
            case STEWARD -> true;
            case OFFICER -> member.role().profession().military();
            case MEMBER -> false;
        };
    }
    public static String modelRole(Seat seat,Entry member) {
        if(member==null) return "";
        return switch(seat) {
            case STEWARD -> (member.skills().specialty()==BotOccupation.Profession.HOUSEHOLD_STEWARD?"专职管家。":"受雇人员兼任管家。")
                    +"按户主授权管理预算与发薪，不指挥部队。";
            case OFFICER -> (member.officerTrained()?"专职军官。":"雇佣兵兼任军官。")
                    +"只指挥和带队，不经手工资、军需款或加班费。";
            case MEMBER -> "";
        };
    }
    public static Tables project(UUID owner,Collection<Entry> entries,UUID steward,UUID officer,long now,
                                 String displayCurrency,Optional<WagePricing.Quote> quote) {
        Objects.requireNonNull(owner); Objects.requireNonNull(displayCurrency); Objects.requireNonNull(quote);
        if(now<0 || (steward!=null && steward.equals(officer))) throw new IllegalArgumentException("overlapping appointments");
        var current=new LinkedHashMap<UUID,Entry>();
        entries.stream().filter(e->owner.equals(e.role().controller()) && e.role().contract()!=Employment.Scheme.INDEPENDENT)
                .sorted(Comparator.comparing(Entry::name,String.CASE_INSENSITIVE_ORDER))
                .forEach(e->current.put(e.id(),e));
        var a=current.get(steward); var b=current.get(officer);
        var household=new ArrayList<Row>(); var military=new ArrayList<Row>();
        var usedQuote=quote.filter(q->q.currency().equals(displayCurrency));
        boolean filledA=mayAppoint(owner,a,Seat.STEWARD),filledB=mayAppoint(owner,b,Seat.OFFICER);
        household.add(row(Seat.STEWARD,filledA?a:null,now,usedQuote));
        military.add(row(Seat.OFFICER,filledB?b:null,now,usedQuote));
        for(var item:current.values()) {
            if((filledA && item.id().equals(steward)) || (filledB && item.id().equals(officer))) continue;
            (item.role().profession().military()?military:household).add(row(Seat.MEMBER,item,now,usedQuote));
        }
        return new Tables(List.copyOf(household),List.copyOf(military),displayCurrency);
    }
    /** Unrounded base used by both the list and the selected-currency fee editor. */
    public static BigDecimal suggestedDiamonds(Seat seat,Entry e) {
        var profession=switch(seat) {
            case STEWARD -> BotOccupation.Profession.HOUSEHOLD_STEWARD;
            case OFFICER -> BotOccupation.Profession.OFFICER;
            case MEMBER -> e.role().profession();
        };
        var role=e.role();
        if(seat!=Seat.MEMBER) role=role.assign(role.controller(),profession,BotOccupation.Branch.AUTO).orElseThrow();
        int skill=profession==BotOccupation.Profession.OFFICER
                ?(e.officerTrained()?e.skills().combatSpecialist():e.skills().combatGeneral())
                :profession==BotOccupation.Profession.CAVALRY?e.skills().combatGeneral()
                :profession==BotOccupation.Profession.SOLDIER?e.skills().combat(e.skills().combatSpecialty())
                :e.skills().work(profession);
        return WagePricing.suggestedDiamonds(role,skill);
    }
    private static Row row(Seat seat,Entry e,long now,Optional<WagePricing.Quote> quote) {
        if(e==null) return new Row(seat,null,null,null);
        BigDecimal recommendation=null;
        if(quote.isPresent()) {
            try {
                var terms=WagePricing.custom(e.id(),quote.get().currency(),
                        WagePricing.convertSuggestion(suggestedDiamonds(seat,e),quote.get()),
                        WagePricing.SERVER_MONTH_TICKS,quote.get().scale());
                recommendation=terms.wage();
            }
            catch(IllegalArgumentException | ArithmeticException invalid) {
                // An unrepresentable converted recommendation must not hide valid signed terms.
            }
        }
        return new Row(seat,e,recommendation,e.due()==null?null:Math.max(0,e.due()-now));
    }
}
