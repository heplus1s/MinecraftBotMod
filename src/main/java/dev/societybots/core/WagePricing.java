package dev.societybots.core;

import java.math.*;
import java.util.Objects;
import java.util.UUID;

/** Suggestions are expressed in diamond equivalents, not a standing order to deliver diamonds. */
public final class WagePricing {
    private WagePricing() {}
    public static final long GAME_DAY_TICKS=24_000L;
    public static final long SERVER_MONTH_TICKS=30*GAME_DAY_TICKS;
    public static final int DEFAULT_REDEMPTION_MONTHS=6;
    /** Starting-price snapshot from ShopMod CatalogPricing v2, in diamond equivalents.
     * Reference basket for a 30-game-day month, not the default pay or a prediction of actual consumption.
     */
    public static final int BUYOUT_BASKET_CATALOG_VERSION=2;
    private record BasketLine(String item,int monthlyUnits,String initialUnitDiamonds) {
        BigDecimal monthlyCost() {
            return new BigDecimal(initialUnitDiamonds).multiply(BigDecimal.valueOf(monthlyUnits));
        }
    }
    private static final java.util.List<BasketLine> BUYOUT_BASKET=java.util.List.of(
            new BasketLine("minecraft:bread",60,"0.0375"),
            new BasketLine("minecraft:baked_potato",60,"0.0125"),
            new BasketLine("minecraft:stone_pickaxe",4,"0.005902777778"),
            new BasketLine("minecraft:stone_axe",2,"0.005902777778"),
            new BasketLine("minecraft:stone_shovel",1,"0.002777777778"),
            new BasketLine("minecraft:stone_hoe",1,"0.004340277778"));
    public static BigDecimal boughtMonthlyBasketExact() {
        return BUYOUT_BASKET.stream().map(BasketLine::monthlyCost).reduce(BigDecimal.ZERO,BigDecimal::add);
    }
    public static final BigDecimal BOUGHT_STIPEND=new BigDecimal("2");
    public record Quote(String currency, BigDecimal unitsPerDiamond, int scale) {
        public Quote {
            validateCurrency(currency);
            if(unitsPerDiamond==null || unitsPerDiamond.signum()<=0 || unitsPerDiamond.precision()>24
                    || unitsPerDiamond.scale()<0 || unitsPerDiamond.scale()>12 || scale<0 || scale>4)
                throw new IllegalArgumentException("invalid bank quote");
        }
    }
    public record ContractPrice(UUID worker, String currency, BigDecimal wage, long interval) {
        public ContractPrice {
            Objects.requireNonNull(worker);
            validateCurrency(currency);
            if(wage==null || wage.signum()<=0 || wage.precision()>24 || wage.scale()<0 || wage.scale()>4
                    || interval<=0) throw new IllegalArgumentException("invalid contract price");
        }
    }
    /** Baselines per standard pay period. Skill is a server-evidenced 0–100 score, 50 is normal. */
    public static BigDecimal suggestedDiamonds(BotOccupation role,int skill) {
        if(skill<0 || skill>100) throw new IllegalArgumentException("invalid skill");
        if(role.contract()==Employment.Scheme.INDEPENDENT) return BigDecimal.ZERO;
        if(role.contract()==Employment.Scheme.BUYOUT) return BOUGHT_STIPEND;
        var skillFactor=new BigDecimal("0.75").add(BigDecimal.valueOf(skill).movePointLeft(2).multiply(new BigDecimal("0.50")));
        return hiredBaseline(role.profession()).multiply(skillFactor).setScale(2,RoundingMode.HALF_UP);
    }
    public static BigDecimal hiredBaseline(BotOccupation.Profession profession) {
        return BigDecimal.valueOf(switch(profession) {
            case MINER -> 12;
            case HOUSEHOLD_STEWARD -> 18;
            case SOLDIER -> 20;
            case OFFICER -> 26;
            case CAVALRY -> 2*hiredBaseline(BotOccupation.Profession.OFFICER).intValueExact();
            case ARMORER, TOOLSMITH, WEAPONSMITH, BUILDER -> 14;
            default -> 10;
        });
    }
    public static BigDecimal defaultRedemptionDiamonds(BotOccupation.Profession profession) {
        return hiredBaseline(profession).multiply(BigDecimal.valueOf(DEFAULT_REDEMPTION_MONTHS));
    }
    /** Call with accumulated server ticks, not mutable daylight or wall-clock time. */
    public record ServerMonth(long number, int day) {}
    public static ServerMonth serverMonth(long elapsedTicks) {
        if(elapsedTicks<0) throw new IllegalArgumentException("invalid server time");
        return new ServerMonth(elapsedTicks/SERVER_MONTH_TICKS+1,
                (int)((elapsedTicks%SERVER_MONTH_TICKS)/GAME_DAY_TICKS)+1);
    }
    public static long nextMonthlyDue(long accumulatedServerTicks) {
        if(accumulatedServerTicks<0) throw new IllegalArgumentException("invalid server time");
        return Math.addExact(accumulatedServerTicks,SERVER_MONTH_TICKS);
    }
    public static ContractPrice suggestMonthly(UUID worker,BotOccupation role,int skill,Quote quote) {
        return suggest(worker,role,skill,SERVER_MONTH_TICKS,quote);
    }
    public static ContractPrice suggest(UUID worker, BotOccupation role,int skill,long interval,Quote quote) {
        return custom(worker,quote.currency(),convertSuggestion(suggestedDiamonds(role,skill),quote),interval,quote.scale());
    }
    public static BigDecimal convertSuggestion(BigDecimal diamonds, Quote quote) {
        if(diamonds==null || diamonds.signum()<=0) throw new IllegalArgumentException("invalid suggested wage");
        return diamonds.multiply(quote.unitsPerDiamond()).setScale(quote.scale(),RoundingMode.CEILING);
    }
    public static ContractPrice custom(UUID worker,String currency,BigDecimal wage,long interval,int settlementScale) {
        if(wage==null || settlementScale<0 || settlementScale>4 || wage.stripTrailingZeros().scale()>settlementScale)
            throw new IllegalArgumentException("amount not payable in this currency precision");
        return new ContractPrice(worker,currency,wage.setScale(settlementScale,RoundingMode.UNNECESSARY),interval);
    }
    /** Compare identical baskets and pay periods. Values must be observed settled game prices, not model estimates. */
    public record PurchasingPower(BigDecimal confirmedNetPay, BigDecimal currentBasketCost,
                                  BigDecimal comparablePay, BigDecimal comparableBasketCost,
                                  boolean fresh) {
        public PurchasingPower {
            for(var value:java.util.List.of(confirmedNetPay,currentBasketCost,comparablePay,comparableBasketCost))
                if(value.signum()<=0 || value.precision()>24 || value.scale()<0 || value.scale()>12)
                    throw new IllegalArgumentException("invalid purchasing-power inputs");
        }
    }
    public record WorkEffect(int moraleDelta,int pacePercent) {
        public long adjustDelay(int baseTicks) {
            if(baseTicks<0) throw new IllegalArgumentException("negative delay");
            return ((long)baseTicks*100+pacePercent-1)/pacePercent;
        }
    }
    public static WorkEffect effect(BotOccupation role,PurchasingPower data) {
        if(role.contract()!=Employment.Scheme.WAGED || data==null || !data.fresh()) return new WorkEffect(0,100);
        var multiple=data.confirmedNetPay().multiply(data.comparableBasketCost())
                .divide(data.currentBasketCost().multiply(data.comparablePay()),6,RoundingMode.HALF_EVEN);
        var deviation=multiple.max(new BigDecimal("0.50")).min(new BigDecimal("1.50")).subtract(BigDecimal.ONE);
        int delta=deviation.multiply(BigDecimal.valueOf(30)).setScale(0,RoundingMode.HALF_UP).intValueExact();
        return new WorkEffect(delta,100+delta);
    }
    private static void validateCurrency(String id) {
        if(id==null || !id.matches("[a-z][a-z0-9_]{0,39}|personal:[0-9a-f-]{36}"))
            throw new IllegalArgumentException("currency");
        if(id.startsWith("personal:")) UUID.fromString(id.substring(9));
    }
}
