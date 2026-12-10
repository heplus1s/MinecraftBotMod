package dev.societybots.core;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Exact one-shot household note payment, separate from the 1-note recurring wage grant. */
public final class HouseholdPurchase {
    private HouseholdPurchase() {}
    public static final BigDecimal PRICE=BigDecimal.TEN;
    public record Request(UUID owner,UUID contract,UUID operation,UUID payee) {
        public Request { if(owner==null || contract==null || operation==null || payee==null) throw new IllegalArgumentException(); }
        public UUID mandate() { return UUID.nameUUIDFromBytes(("societybots:light-buyout:v1:"+contract).getBytes(StandardCharsets.UTF_8)); }
        public String addon() { return "societybots"; }
        public String purpose() { return "household"; }
        public UUID localKey() { return owner; }
        public String currency() { return "note"; }
        public BigDecimal amount() { return PRICE; }
    }
    public interface Bank {
        String receipt(Request request);
        String post(Request request);
    }
    public static String settle(Request request,Bank bank) {
        String receipt=bank.receipt(request);
        return "NOT_FOUND".equals(receipt)?bank.post(request):receipt;
    }
}
