package dev.societybots.core;

import java.math.BigDecimal;
import java.util.*;

/** Hiring contracts and buyout listings use separate identities, terms and confirmation gates. */
public final class StaffTrade {
    private StaffTrade() {}
    public record Availability(UUID listing,UUID worker,UUID independentStatus,long expiry,boolean open) {
        public Availability {
            Objects.requireNonNull(listing); Objects.requireNonNull(worker); Objects.requireNonNull(independentStatus);
            if(expiry<=0) throw new IllegalArgumentException("invalid availability window");
        }
        /** Only the resident can opt in. Merely having no contract never creates a listing. */
        public static Optional<Availability> optIn(UUID actor,Employment current,long now,long expiry,boolean residentChose) {
            if(!residentChose || current==null || now<0 || now>=expiry
                    || current.scheme()!=Employment.Scheme.INDEPENDENT || !current.bot().equals(actor)) return Optional.empty();
            return Optional.of(new Availability(UUID.randomUUID(),actor,current.contractId(),expiry,true));
        }
        public Availability withdraw(UUID actor) {
            return open && worker.equals(actor)?new Availability(listing,worker,independentStatus,expiry,false):this;
        }
        public boolean active(Employment current,long now) {
            return open && now>=0 && now<expiry && current!=null && current.scheme()==Employment.Scheme.INDEPENDENT
                    && worker.equals(current.bot()) && independentStatus.equals(current.contractId());
        }
    }
    public enum HireStage { OFFERED, ACCEPTED, DECLINED }
    public record HireOffer(UUID id,UUID availabilityId,UUID formerStatus,UUID employer,UUID worker,BotOccupation.Profession job,
                            WagePricing.ContractPrice wage,long expiresAt,HireStage stage) {
        public HireOffer {
            Objects.requireNonNull(id); Objects.requireNonNull(availabilityId); Objects.requireNonNull(formerStatus); Objects.requireNonNull(job);
            Objects.requireNonNull(wage); Objects.requireNonNull(stage); Objects.requireNonNull(employer);
            if(!wage.worker().equals(worker) || employer.equals(worker) || expiresAt<=0 || job==BotOccupation.Profession.NONE)
                throw new IllegalArgumentException("invalid hire terms");
        }
        private boolean eligible(Employment live,Availability availability,long now) {
            return now>=0 && now<expiresAt && availability!=null && availabilityId.equals(availability.listing())
                    && availability.active(live,now) && formerStatus.equals(live.contractId()) && worker.equals(live.bot());
        }
        public HireOffer decide(UUID actor,Employment live,Availability availability,long now,boolean accepts) {
            if(!worker.equals(actor) || stage!=HireStage.OFFERED || !eligible(live,availability,now)) return this;
            return new HireOffer(id,availabilityId,formerStatus,employer,worker,job,wage,expiresAt,accepts?HireStage.ACCEPTED:HireStage.DECLINED);
        }
        /** Caller atomically replaces the prior status AND stores price/role, only under an actual payroll mandate. */
        public Optional<Employment> start(UUID actor,Employment live,Availability availability,long now,int missedLimit,boolean payrollAuthorized) {
            if(!employer.equals(actor) || stage!=HireStage.ACCEPTED || !eligible(live,availability,now) || !payrollAuthorized)
                return Optional.empty();
            return Optional.of(Employment.waged(id,worker,employer,new Employment.Terms(wage.wage(),wage.interval(),missedLimit),now));
        }
        /** Call from the server-owned worker store after checking consent and the current mandate. */
        public boolean activate(UUID actor,Employment live,Availability availability,long now,int missedLimit,
                                boolean payrollAuthorized,PayrollJournal journal) {
            var started=start(actor,live,availability,now,missedLimit,payrollAuthorized);
            if(started.isEmpty()) return false;
            var signed=new Payroll.State(started.orElseThrow(),wage,null,null,job);
            if(journal.activateReleased(live.contractId(),signed)) return true;
            return journal.add(signed); // Succeeds only if no employment row has ever been recorded for this worker.
        }
    }
    /** Buyout display/confirmation wraps the existing market listing without treating its price as pay. */
    public record BuyoutQuote(BotMarket.Listing listing,UUID independentStatus,String currency,BigDecimal lockedRedemption,long expiresAt) {
        public BuyoutQuote {
            Objects.requireNonNull(listing); Objects.requireNonNull(independentStatus);
            new WagePricing.ContractPrice(listing.bot(),currency,listing.price(),WagePricing.SERVER_MONTH_TICKS);
            if(lockedRedemption==null || lockedRedemption.signum()<=0 || lockedRedemption.precision()>24
                    || lockedRedemption.scale()<0 || lockedRedemption.scale()>4 || expiresAt<=0)
                throw new IllegalArgumentException("invalid buyout terms");
        }
        /** Invoke on the current server-side quote, not a quote supplied by the client.
         * Reserve against the current listing and employment in the same store transaction. */
        public boolean confirmable(UUID buyer,UUID listingId,BigDecimal seenAmount,String seenCurrency,BigDecimal seenRedemption,
                                   BotMarket.Listing liveListing,Employment live,long now) {
            return now>=0 && now<expiresAt && buyer!=null && !buyer.equals(listing.bot())
                    && listing.stage()==BotMarket.Stage.LISTED && listing.equals(liveListing)
                    && listing.id().equals(listingId) && currency.equals(seenCurrency)
                    && seenAmount!=null && seenRedemption!=null
                    && listing.price().compareTo(seenAmount)==0 && lockedRedemption.compareTo(seenRedemption)==0
                    && live!=null && live.bot().equals(listing.bot()) && live.scheme()==Employment.Scheme.INDEPENDENT
                    && independentStatus.equals(live.contractId());
        }
        public Optional<BuyoutCheckout> reserve(UUID buyer,UUID listingId,BigDecimal seenAmount,String seenCurrency,
                                                 BigDecimal seenRedemption, BotMarket.Listing current,Employment independent,
                                                 long now,boolean openService,UUID attempt,WagePricing.ContractPrice stipend) {
            if(attempt==null || stipend==null || !listing.bot().equals(stipend.worker())
                    || stipend.interval()!=WagePricing.SERVER_MONTH_TICKS
                    || !confirmable(buyer,listingId,seenAmount,seenCurrency,seenRedemption,current,independent,now))
                return Optional.empty();
            var pending=current.reserve(buyer,attempt,seenAmount,independent,openService);
            return pending.stage()==BotMarket.Stage.PAYMENT_PENDING
                    ?Optional.of(new BuyoutCheckout(this,pending,stipend)):Optional.empty();
        }
        /** After an exact checkout receipt, retain the agreed stipend amount independently of the purchase price. */
        public Optional<Payroll.State> settledStipend(BotMarket.Conversion conversion,
                                                     WagePricing.ContractPrice signedStipend,long activation) {
            if(conversion==null || signedStipend==null || activation<0) return Optional.empty();
            var sold=conversion.sold();
            var purchase=conversion.contract();
            if(!listing.id().equals(sold.id()) || !listing.bot().equals(sold.bot())
                    || sold.stage()!=BotMarket.Stage.SOLD || listing.price().compareTo(sold.price())!=0
                    || !purchase.contractId().equals(sold.id()) || !purchase.bot().equals(sold.bot())
                    || purchase.scheme()!=Employment.Scheme.BUYOUT || !sold.employer().equals(purchase.employer())
                    || !signedStipend.worker().equals(sold.bot())
                    || signedStipend.interval()!=WagePricing.SERVER_MONTH_TICKS) return Optional.empty();
            var agreement=Employment.buyoutWithStipend(sold.id(),sold.bot(),sold.employer(),signedStipend,activation);
            return Optional.of(new Payroll.State(agreement,signedStipend,null));
        }
    }

    /** Persist this attempt before debiting. A receipt identifies the entire monetary request, not merely an amount. */
    public record BuyoutPayment(BotMarket.Payment movement,String currency) {}
    public record BuyoutCheckout(BuyoutQuote quote,BotMarket.Listing pending,WagePricing.ContractPrice stipend) {
        public BuyoutCheckout {
            Objects.requireNonNull(quote); Objects.requireNonNull(pending); Objects.requireNonNull(stipend);
            if(pending.stage()!=BotMarket.Stage.PAYMENT_PENDING || !pending.id().equals(quote.listing().id())
                    || !pending.bot().equals(quote.listing().bot())
                    || pending.price().compareTo(quote.listing().price())!=0
                    || !stipend.worker().equals(pending.bot()) || stipend.interval()!=WagePricing.SERVER_MONTH_TICKS)
                throw new IllegalArgumentException("invalid buyout attempt");
        }
        public BuyoutPayment payment() {
            return new BuyoutPayment(pending.payment().orElseThrow(),quote.currency());
        }
        /** The receipt adapter must read the committed bank outcome; a client cannot attest settlement. */
        public Optional<Payroll.State> paid(BuyoutPayment recorded,Employment live,long now,boolean openService) {
            if(!payment().equals(recorded) || live==null || !live.contractId().equals(quote.independentStatus()))
                return Optional.empty();
            var paid=pending.bankResult(recorded.movement().reference(),BotMarket.Receipt.PAID);
            return paid.finalizeBuyout(live,openService).flatMap(sold->quote.settledStipend(sold,stipend,now));
        }
    }

}
