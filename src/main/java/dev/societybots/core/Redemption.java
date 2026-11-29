package dev.societybots.core;

import java.math.BigInteger;
import java.util.*;

/** Immutable game-contract workflow. A caller must persist before posting and lock the contract while unsettled. */
public record Redemption(UUID contract, UUID resident, BigInteger referenceWage, int referencePeriods,
                         Stage stage, UUID attempt, UUID payee) {
    public enum Stage { ELIGIBLE, PENDING, PAID, FREED }
    public enum BankResult { PAID, CONFIRMED_INSUFFICIENT, UNKNOWN }
    public record Payment(String reference, UUID personalSavingsPayer, UUID ownerPayee, BigInteger amount) {}
    public record Handoff(Redemption completed, Employment independent) {}
    public Redemption {
        Objects.requireNonNull(contract); Objects.requireNonNull(resident);
        Objects.requireNonNull(referenceWage); Objects.requireNonNull(stage);
        if(referenceWage.signum()<=0 || referencePeriods<2 || referencePeriods>365
                || referenceWage.multiply(BigInteger.valueOf(referencePeriods)).compareTo(BigInteger.valueOf(1_000_000_000))>0
                || (stage!=Stage.ELIGIBLE)!=(attempt!=null)
                || (stage!=Stage.ELIGIBLE)!=(payee!=null) || resident.equals(payee))
            throw new IllegalArgumentException("invalid redemption case");
    }
    public static Redemption lockTerms(Employment employment, ServiceEconomics scale) {
        if(employment.scheme()!=Employment.Scheme.BUYOUT) throw new IllegalArgumentException("not bought");
        return new Redemption(employment.contractId(),employment.bot(),scale.hiredWage(),scale.referencePeriods(),
                Stage.ELIGIBLE,null,null);
    }
    public BigInteger price() { return referenceWage.multiply(BigInteger.valueOf(referencePeriods)); }
    public boolean locksContract() { return stage==Stage.PENDING || stage==Stage.PAID; }
    /** Only the resident can elect redemption. Pass a freshly server-minted operation ID for a new attempt. */
    public Redemption reserve(Employment current, UUID actor, UUID attemptId,
                              BigInteger verifiedPersonalSavings, boolean activeDeliveryOrSale) {
        if(stage!=Stage.ELIGIBLE || !owned(current) || !resident.equals(actor) || attemptId==null
                || verifiedPersonalSavings==null || verifiedPersonalSavings.compareTo(price())<0 || activeDeliveryOrSale) return this;
        return new Redemption(contract,resident,referenceWage,referencePeriods,Stage.PENDING,attemptId,current.employer());
    }
    /** Submit exactly once after the transition to PENDING is persisted; later wakes ask only for its receipt. */
    public Optional<Payment> payment() {
        return stage!=Stage.PENDING?Optional.empty():Optional.of(new Payment("societybots-redemption:"+contract+":"+attempt,
                resident,payee,price()));
    }
    public Redemption confirm(String reference, BankResult result) {
        Objects.requireNonNull(result);
        if(payment().filter(p->p.reference().equals(reference)).isEmpty() || result==BankResult.UNKNOWN) return this;
        return result==BankResult.PAID
                ?new Redemption(contract,resident,referenceWage,referencePeriods,Stage.PAID,attempt,payee)
                :new Redemption(contract,resident,referenceWage,referencePeriods,Stage.ELIGIBLE,null,null);
    }
    /** Store both the completed receipt and independent contract together before allowing any other new operation. */
    public Optional<Handoff> release(Employment current) {
        if(stage!=Stage.PAID || !owned(current) || !payee.equals(current.employer())) return Optional.empty();
        return Optional.of(new Handoff(new Redemption(contract,resident,referenceWage,referencePeriods,Stage.FREED,attempt,payee),
                new Employment(contract,resident,null,Employment.Scheme.INDEPENDENT,null,0,0)));
    }
    private boolean owned(Employment e) {
        return e!=null && e.scheme()==Employment.Scheme.BUYOUT && e.contractId().equals(contract) && e.bot().equals(resident);
    }
}
