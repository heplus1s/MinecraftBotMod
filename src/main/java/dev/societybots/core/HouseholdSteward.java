package dev.societybots.core;

import java.math.BigInteger;
import java.util.*;

/** Household planning and advice, not permission to perform work, trade or move savings. */
public final class HouseholdSteward {
    public enum TaskKind { FARM, GATHER, MINE, CRAFT, BUILD, TRANSPORT, STOCK, MAINTAIN }
    public enum Stage { OFFERED, ACCEPTED, NEEDS_SUPPLIES, NEGOTIATION, OWNER_REVIEW, DECLINED, COMPLETE, CANCELLED }
    public enum Advice { VERIFY_BANK_RECEIPTS, COVER_WAGES, COVER_NECESSITIES, KEEP_RESERVE, PLAN_OPTIONAL }
    public record Order(UUID id, Provisioning.Unit unit, UUID steward, UUID worker, TaskKind kind, String site,
                        Stage stage) {
        public Order {
            Objects.requireNonNull(id); Objects.requireNonNull(unit); Objects.requireNonNull(steward);
            Objects.requireNonNull(worker); Objects.requireNonNull(kind); Objects.requireNonNull(stage);
            if(unit.military() || steward.equals(worker) || site==null || !site.matches("[a-z0-9_.:/-]{1,96}"))
                throw new IllegalArgumentException("invalid household order");
        }
        Order as(Stage next) { return new Order(id,unit,steward,worker,kind,site,next); }
    }
    public record Eligibility(boolean siteAllowed, boolean withinContract, WorkRelations.Conditions conditions) {
        public Eligibility { Objects.requireNonNull(conditions); }
    }
    public interface Directory {
        Optional<Provisioning.Member> active(UUID id);
        /** Uses actual site grants and worker contract, never arguments from untrusted chat. */
        Eligibility evaluate(Order order);
    }
    public record Budget(BigInteger clearedAvailable, BigInteger pending, BigInteger wagesDue,
                         BigInteger essentialsDue, BigInteger reserveTarget, boolean receiptsUnresolved) {
        public Budget {
            for(var amount:List.of(clearedAvailable,pending,wagesDue,essentialsDue,reserveTarget))
                if(amount.signum()<0) throw new IllegalArgumentException("negative budget input");
        }
    }
    public record Report(Advice advice, BigInteger wagesShort, BigInteger essentialsShort, BigInteger reserveShort,
                         BigInteger optional, BigInteger pending) {}
    @FunctionalInterface public interface BudgetView {
        /** Cleared available excludes all pending reserved amounts. No personal bank account is read here. */
        Optional<Budget> scoped(Provisioning.Unit unit);
    }
    private final Directory residents;
    private final BudgetView budgets;
    private final Map<UUID,Order> orders=new LinkedHashMap<>();
    public HouseholdSteward(Directory residents, BudgetView budgets) {
        this.residents=Objects.requireNonNull(residents); this.budgets=Objects.requireNonNull(budgets);
    }
    public Optional<Order> offer(UUID actor, Order order) {
        if(order.stage()!=Stage.OFFERED || !order.steward().equals(actor) || !canCoordinate(order)
                || !residents.evaluate(order).siteAllowed()
                || orders.size()>=1024 || orders.containsKey(order.id())
                || orders.values().stream().anyMatch(o->o.worker().equals(order.worker()) && busy(o.stage()))) return Optional.empty();
        orders.put(order.id(),order); return Optional.of(order);
    }
    /** The worker decides personally. This step requests no work outside the agreed contract. */
    public Optional<Order> respond(UUID worker, UUID orderId, boolean accepts) {
        var o=orders.get(orderId);
        if(o==null || !o.worker().equals(worker) || !canCoordinate(o)
                || !(o.stage()==Stage.OFFERED || o.stage()==Stage.NEEDS_SUPPLIES || o.stage()==Stage.NEGOTIATION))
            return Optional.empty();
        var live=residents.active(worker).orElse(null);
        if(live==null) return Optional.empty();
        var context=residents.evaluate(o);
        var reply=accepts?WorkRelations.task(live.role(),context.siteAllowed(),context.withinContract(),context.conditions())
                :WorkRelations.Response.DECLINE;
        var updated=o.as(switch(reply) {
            case ACCEPT -> Stage.ACCEPTED;
            case NEGOTIATE -> Stage.NEGOTIATION;
            case REQUEST_SUPPLIES -> Stage.NEEDS_SUPPLIES;
            case ESCALATE -> Stage.OWNER_REVIEW;
            case DECLINE -> Stage.DECLINED;
        });
        orders.put(orderId,updated); return Optional.of(updated);
    }
    public boolean mayProceed(UUID worker,UUID orderId) {
        var o=orders.get(orderId);
        if(o==null || !o.worker().equals(worker) || o.stage()!=Stage.ACCEPTED || !canCoordinate(o)) return false;
        var live=residents.active(worker).orElse(null);
        if(live==null) return false;
        var context=residents.evaluate(o);
        return WorkRelations.task(live.role(),context.siteAllowed(),context.withinContract(),context.conditions())
                ==WorkRelations.Response.ACCEPT;
    }
    public boolean cancel(UUID actor,UUID orderId) {
        var o=orders.get(orderId);
        if(o==null || !busy(o.stage()) || !(o.unit().owner().equals(actor) || o.worker().equals(actor)
                || o.steward().equals(actor) && canCoordinate(o))) return false;
        orders.put(orderId,o.as(Stage.CANCELLED)); return true;
    }
    /** Completion must originate in a trusted task adapter's observation, not a model assertion. */
    public boolean complete(UUID worker, UUID orderId, boolean executionVerified) {
        if(!executionVerified || !mayProceed(worker,orderId)) return false;
        orders.put(orderId,orders.get(orderId).as(Stage.COMPLETE)); return true;
    }
    private boolean canCoordinate(Order o) {
        var s=residents.active(o.steward()).orElse(null);
        var w=residents.active(o.worker()).orElse(null);
        return s!=null && w!=null && isSteward(o.unit(),s)
                && s.role().mayDirect(w.role(),s.unit(),w.unit()).orElse(null)==BotOccupation.Delegation.HOUSEHOLD_TASK;
    }
    private static boolean isSteward(Provisioning.Unit unit,Provisioning.Member member) {
        return member.unit().equals(unit.id()) && unit.owner().equals(member.role().controller())
                && member.role().profession()==BotOccupation.Profession.HOUSEHOLD_STEWARD;
    }
    private static boolean busy(Stage s) {
        return s!=Stage.CANCELLED && s!=Stage.COMPLETE && s!=Stage.DECLINED;
    }
    public Optional<Report> budget(UUID actor,Provisioning.Unit unit) {
        if(unit.military() || !(unit.owner().equals(actor) || residents.active(actor).filter(m->isSteward(unit,m)).isPresent()))
            return Optional.empty();
        return budgets.scoped(unit).map(HouseholdSteward::recommendation);
    }
    public static Report recommendation(Budget b) {
        BigInteger afterWages=b.clearedAvailable().subtract(b.wagesDue());
        BigInteger afterNeeds=afterWages.max(BigInteger.ZERO).subtract(b.essentialsDue());
        BigInteger afterReserve=afterNeeds.max(BigInteger.ZERO).subtract(b.reserveTarget());
        Advice action=b.receiptsUnresolved()?Advice.VERIFY_BANK_RECEIPTS:afterWages.signum()<0?Advice.COVER_WAGES:
                afterNeeds.signum()<0?Advice.COVER_NECESSITIES:afterReserve.signum()<0?Advice.KEEP_RESERVE:Advice.PLAN_OPTIONAL;
        return new Report(action,shortfall(afterWages),shortfall(afterNeeds),shortfall(afterReserve),
                b.receiptsUnresolved()?BigInteger.ZERO:afterReserve.max(BigInteger.ZERO),b.pending());
    }
    private static BigInteger shortfall(BigInteger remaining) { return remaining.negate().max(BigInteger.ZERO); }
}
