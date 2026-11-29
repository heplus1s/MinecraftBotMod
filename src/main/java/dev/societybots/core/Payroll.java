package dev.societybots.core;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A persisted outbox. Unknown outcomes are reconciled by the original reference, never by a new debit. */
public final class Payroll {
    private Payroll() {}

    public enum Result { NOT_DUE, STORAGE_UNAVAILABLE, AWAITING_STEWARD, UNAUTHORIZED, CHANNEL_UNAVAILABLE, AWAITING_RECEIPT, RECORDED, PAYMENT_SHORT }

    public enum Channel { HOUSEHOLD_BANK, HOUSEHOLD_CASH }
    /** Constructed by server-owned household policy, never from chat or client fields.
     * An appointed steward remains assigned even while offline. Missing policy is not "no steward".
     */
    public record Authority(UUID owner, boolean wageMandate, Provisioning.Member appointedSteward, boolean stewardMayPay) {
        public Authority { Objects.requireNonNull(owner); }
    }
    public record Choice(UUID authenticatedSteward, Channel channel) {
        public Choice { Objects.requireNonNull(authenticatedSteward); Objects.requireNonNull(channel); }
    }

    /** The amount and currency come from agreed terms, never a live currency quote. */
    public record State(Employment agreement, WagePricing.ContractPrice price, String pending, Channel pendingChannel,
                        BotOccupation.Profession signedJob,int attempt,long retryAfter) {
        public State(Employment agreement,WagePricing.ContractPrice price,String pending,Channel pendingChannel,
                     BotOccupation.Profession signedJob) {
            this(agreement,price,pending,pendingChannel,signedJob,0,0);
        }
        public State(Employment agreement,WagePricing.ContractPrice price,String pending,Channel pendingChannel) {
            this(agreement,price,pending,pendingChannel,null);
        }
        public State(Employment agreement,WagePricing.ContractPrice price,String pending) {
            this(agreement,price,pending,pending==null?null:Channel.HOUSEHOLD_BANK);
        }
        public State {
            Objects.requireNonNull(agreement);
            Objects.requireNonNull(price);
            if(attempt<0 || retryAfter<0 || attempt==0 && retryAfter!=0) throw new IllegalArgumentException("invalid pay retry");
            if ((pending==null)!=(pendingChannel==null)) throw new IllegalArgumentException("incomplete payment route");
            if (!agreement.bot().equals(price.worker())) throw new IllegalArgumentException("worker mismatch");
            if (signedJob==BotOccupation.Profession.CAVALRY && agreement.scheme()!=Employment.Scheme.WAGED)
                throw new IllegalArgumentException("cavalry requires a signed hiring contract");
            if (agreement.terms()!=null) {
                if (agreement.terms().interval()!=price.interval()
                        || agreement.terms().wages().compareTo(price.wage())!=0)
                    throw new IllegalArgumentException("pay terms mismatch");
                if (pending!=null && !reference(agreement.due(agreement.nextPeriod()).orElseThrow(),attempt).equals(pending))
                    throw new IllegalArgumentException("wrong pending reference");
            } else if (agreement.scheme()!=Employment.Scheme.INDEPENDENT || pending!=null || attempt!=0) {
                throw new IllegalArgumentException("invalid payroll state");
            }
        }
    }
    private static String reference(Employment.Wage wage,int attempt) {
        return attempt==0?wage.reference():wage.reference()+":retry:"+attempt;
    }
    public static Optional<Employment.Wage> windowWage(State state,long now) {
        var e=state.agreement();
        if(e.terms()==null || now<0 || state.pending()==null && PayrollWindow.status(now,e.nextPeriod())==PayrollWindow.Status.TOO_EARLY)
            return Optional.empty();
        return e.due(e.nextPeriod()).map(wage->new Employment.Wage(wage.employer(),wage.bot(),wage.amount(),
                wage.period(),reference(wage,state.attempt())));
    }

    public interface Journal {
        /** Atomically persist the transition only if the expected record is still current. */
        boolean replace(State expected, State next);
    }
    public interface Bank {
        /** Must debit an authorized household account, not the owner's personal account. */
        Employment.Receipt post(Employment.Wage wage, String currency);
        /** Read the durable outcome for the same terms and reference. This must not debit. */
        Employment.Receipt receipt(Employment.Wage wage, String currency);
        /** Only true when this bank durably deduplicates posting by the full original request. */
        default boolean retriesIdenticalPost() { return false; }
    }

    @FunctionalInterface public interface Payments {
        /** Returns null for a route that is not wired or not presently usable. */
        Bank channel(Channel route);
    }
    public static Result step(State state, long now, Journal journal, Payments payments, Authority authority, Choice choice) {
        return step(state,now,journal,payments,authority,choice,false);
    }
    public static Result stepWindow(State state,long now,Journal journal,Payments payments,Authority authority,Choice choice) {
        return step(state,now,journal,payments,authority,choice,true);
    }
    private static Result step(State state,long now,Journal journal,Payments payments,Authority authority,Choice choice,boolean window) {
        Objects.requireNonNull(state);
        Objects.requireNonNull(journal);
        Objects.requireNonNull(payments);
        if (now<0) throw new IllegalArgumentException("invalid server time");
        Optional<Employment.Wage> due=window?windowWage(state,now):state.agreement().due(now);
        if (due.isEmpty()) return Result.NOT_DUE;
        var wage=due.orElseThrow();
        State prepared=state;
        boolean first=state.pending()==null;
        Channel route=state.pendingChannel();
        if (first) {
            if (authority==null || !authority.wageMandate() || !authority.owner().equals(wage.employer()))
                return Result.UNAUTHORIZED;
            if (authority.appointedSteward()==null) {
                if (choice!=null) return Result.UNAUTHORIZED;
                route=Channel.HOUSEHOLD_BANK;
            } else {
                var steward=authority.appointedSteward();
                if (!steward.role().managesFundsFor(wage.employer())) return Result.UNAUTHORIZED;
                if (choice==null) return Result.AWAITING_STEWARD;
                if (!authority.stewardMayPay() || !steward.id().equals(choice.authenticatedSteward()))
                    return Result.UNAUTHORIZED;
                route=choice.channel();
            }
        }
        var bank=payments.channel(route);
        if (bank==null) return first?Result.CHANNEL_UNAVAILABLE:Result.AWAITING_RECEIPT;
        if (first) {
            prepared=new State(state.agreement(),state.price(),wage.reference(),route,state.signedJob(),state.attempt(),state.retryAfter());
            if (!journal.replace(state,prepared)) return Result.STORAGE_UNAVAILABLE;
        }
        Employment.Receipt receipt;
        try {
            receipt=first?bank.post(wage,state.price().currency()):bank.receipt(wage,state.price().currency());
            if(!first && receipt==Employment.Receipt.NOT_FOUND && bank.retriesIdenticalPost())
                receipt=bank.post(wage,state.price().currency());
        } catch (RuntimeException unavailable) { return Result.AWAITING_RECEIPT; }
        if (receipt!=Employment.Receipt.PAID && receipt!=Employment.Receipt.INSUFFICIENT)
            return Result.AWAITING_RECEIPT;
        if(window && receipt==Employment.Receipt.INSUFFICIENT) {
            if(state.attempt()==Integer.MAX_VALUE) return Result.AWAITING_RECEIPT;
            long retryAfter=now>Long.MAX_VALUE-PayrollWindow.DAY?Long.MAX_VALUE:now+PayrollWindow.DAY;
            var retry=new State(state.agreement(),state.price(),null,null,state.signedJob(),state.attempt()+1,retryAfter);
            return journal.replace(prepared,retry)?Result.PAYMENT_SHORT:Result.STORAGE_UNAVAILABLE;
        }
        // One observed receipt settles one period. It cannot mark intervening periods unpaid.
        var original=state.agreement().due(wage.period()).orElseThrow();
        var settled=state.agreement().settle(wage.period(),original.reference(),receipt);
        return journal.replace(prepared,new State(settled,state.price(),null,null,settled.scheme()==Employment.Scheme.INDEPENDENT?null:state.signedJob()))
                ? Result.RECORDED : Result.STORAGE_UNAVAILABLE;
    }
}
