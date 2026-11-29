package dev.societybots.core;

import java.math.BigInteger;
import java.util.Objects;

/** Game payroll and necessities policy, measured over the same configured pay period. */
public record ServiceEconomics(BigInteger basicStipend, BigInteger hiredWage, int referencePeriods) {
    private static final BigInteger MAX=BigInteger.valueOf(1_000_000_000);
    public ServiceEconomics {
        Objects.requireNonNull(basicStipend); Objects.requireNonNull(hiredWage);
        if(basicStipend.signum()<=0 || hiredWage.compareTo(basicStipend)<=0
                || referencePeriods<2 || referencePeriods>365
                || hiredWage.multiply(BigInteger.valueOf(referencePeriods)).compareTo(MAX)>0)
            throw new IllegalArgumentException("invalid game pay scales");
    }
    public record Support(BigInteger periodicPay, boolean ownerSuppliesFood, boolean ownerSuppliesTools,
                          boolean ownerSuppliesMissingMaterials) {}
    public Support support(Employment.Scheme scheme) {
        return switch(scheme) {
            case BUYOUT -> new Support(basicStipend,true,true,true);
            case WAGED -> new Support(hiredWage,false,false,false);
            case INDEPENDENT -> new Support(BigInteger.ZERO,false,false,false);
        };
    }
    public BigInteger redemptionPrice() { return hiredWage.multiply(BigInteger.valueOf(referencePeriods)); }
}
