package dev.societybots.militia;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** One-use confirmations bind buyer, ledger snapshot, operation and exact displayed terms. */
final class LightBuyoutOffers {
    record Offer(UUID buyer, LightUnitLedger.Unit unit, int op, String exact, String code, long issued, long expires) {}
    private final Map<UUID, Offer> pending = new HashMap<>();
    static final String EXPIRED = "确认码、条款或单位状态已失效，请重新查看；本次未扣款、未转移归属。";

    void clear(UUID buyer) { pending.remove(buyer); }

    Offer preview(UUID buyer, LightUnitLedger.Unit unit, int op, String exact, long now) {
        clear(buyer);
        if (unit == null || unit.sale() != null || exact == null || exact.isBlank()
            || !(op == 10 || op == 13 || op == 14)) return null;
        pending.values().removeIf(offer -> now < offer.issued() || now >= offer.expires());
        var offer = new Offer(buyer, unit, op, exact, UUID.randomUUID().toString().substring(0, 8), now, now + 1200);
        pending.put(buyer, offer);
        return offer;
    }

    Offer get(UUID buyer) { return pending.get(buyer); }

    String confirm(UUID buyer, String code, LightUnitLedger.Unit current, String exact, long now,
                   Function<Offer, String> settlement) {
        Offer offer = pending.remove(buyer);
        if (offer == null || !offer.code().equals(code) || now < offer.issued() || now >= offer.expires()
            || !offer.unit().equals(current) || !offer.exact().equals(exact)) return EXPIRED;
        return settlement.apply(offer);
    }
}
