package dev.societybots.core;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Contract duty rules; the controller still selects tactics and off-duty activities. */
public final class WorkShifts {
    private WorkShifts() {}
    public static final long NIGHT_START=13_000L;
    public enum Action { REST, FREE_TIME, RETURN_TO_POST, WORK, TAKE_NIGHT_DUTY, DECLINE_NIGHT_DUTY, WAIT }
    public enum Status { PAID, NOT_PAID, UNKNOWN }

    public record Order(UUID id, UUID resident, UUID employer) {
        public Order {
            Objects.requireNonNull(id);
            Objects.requireNonNull(resident);
            Objects.requireNonNull(employer);
            if(resident.equals(employer)) throw new IllegalArgumentException("invalid duty");
        }
    }
    /** Specific duty and time window, distinct from regular wages. Uses monotonic game ticks. */
    public record Premium(Order order,String currency,BigDecimal amount,long start,long end) {
        public Premium {
            Objects.requireNonNull(order);
            Objects.requireNonNull(amount);
            new WagePricing.ContractPrice(order.resident(),currency,amount,WagePricing.GAME_DAY_TICKS);
            if(start<0 || end<=start || end-start>WagePricing.GAME_DAY_TICKS)
                throw new IllegalArgumentException("invalid duty window");
        }
        public String reference() { return "worker-night:"+order.id(); }
    }
    public record Receipt(Premium premium,Status status) {
        public Receipt { Objects.requireNonNull(premium); Objects.requireNonNull(status); }
    }
    /** The officer may assign the task, but cannot authorize or debit a premium. */
    public static boolean mayAuthorizePremium(Premium premium,UUID actor,Provisioning.Member assignedSteward,
                                              BigDecimal delegatedLimitInSameCurrency) {
        if(premium==null || actor==null) return false;
        UUID owner=premium.order().employer();
        if(owner.equals(actor)) return true;
        return assignedSteward!=null && assignedSteward.id().equals(actor)
                && assignedSteward.role().managesFundsFor(owner) && delegatedLimitInSameCurrency!=null
                && delegatedLimitInSameCurrency.compareTo(premium.amount())>=0;
    }
    public static Set<Action> allowed(UUID actor,BotOccupation role,long daylightTick,long clock,
                                      boolean atPost,boolean permittedAndFit,Order authorizedOrder,
                                      Premium acceptedPremium,Receipt receipt) {
        Objects.requireNonNull(actor); Objects.requireNonNull(role);
        if(clock<0) throw new IllegalArgumentException("invalid clock");
        boolean night=Math.floorMod(daylightTick,WagePricing.GAME_DAY_TICKS)>=NIGHT_START;
        boolean orderMatches=authorizedOrder!=null && actor.equals(authorizedOrder.resident())
                && authorizedOrder.employer().equals(role.controller());
        if(role.contract()==Employment.Scheme.INDEPENDENT) return Set.of(Action.FREE_TIME,Action.REST);
        if(role.contract()==Employment.Scheme.BUYOUT) {
            return orderMatches && permittedAndFit?Set.of(atPost?Action.WORK:Action.RETURN_TO_POST):Set.of(Action.WAIT);
        }
        if(!night) {
            if(!permittedAndFit) return Set.of(Action.WAIT);
            return Set.of(atPost?Action.WORK:Action.RETURN_TO_POST);
        }
        // A paid mercenary duty does not substitute for tomorrow's contracted day shift.
        if(!role.profession().enlisted() || !orderMatches)
            return Set.of(Action.REST,Action.FREE_TIME);
        if(!permittedAndFit || acceptedPremium==null || receipt==null || receipt.status()!=Status.PAID
                || !authorizedOrder.equals(acceptedPremium.order()) || !acceptedPremium.equals(receipt.premium())
                || clock<acceptedPremium.start() || clock>=acceptedPremium.end())
            return Set.of(Action.REST,Action.FREE_TIME,Action.DECLINE_NIGHT_DUTY);
        return Set.of(Action.TAKE_NIGHT_DUTY);
    }
}
