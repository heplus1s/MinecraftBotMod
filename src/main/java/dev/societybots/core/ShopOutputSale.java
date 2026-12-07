package dev.societybots.core;

import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Adapter for the already-used ShopMod sale protocol. ShopMod owns inventory and settlement. */
public final class ShopOutputSale {
    public static final String TYPE = "dev.jdguo.shop.api.ShopMarket";
    public record Result(String status, BigDecimal total) {
        public boolean sold() { return status.equals("SOLD"); }
    }
    @FunctionalInterface interface Resolver { Class<?> find(String type) throws ClassNotFoundException; }
    private ShopOutputSale() {}
    public static Result sell(boolean loaded, BooleanSupplier atCounter, UUID bot, String item, int quantity) {
        return sell(loaded, atCounter, bot, item, quantity, Class::forName);
    }
    static Result sell(boolean loaded, BooleanSupplier atCounter, UUID bot, String item, int quantity, Resolver resolver) {
        if (!loaded) return new Result("SHOPMOD_ABSENT", null);
        if (quantity < 4 || !atCounter.getAsBoolean()) return new Result("NOT_READY", null);
        try {
            var api = resolver.find(TYPE);
            var quote = api.getMethod("quote", UUID.class, String.class, int.class, boolean.class);
            var execute = api.getMethod("execute", UUID.class, String.class, int.class, boolean.class, BigDecimal.class);
            var offer = JsonParser.parseString((String)quote.invoke(null,bot,item,quantity,false)).getAsJsonObject();
            if (!offer.get("ok").getAsBoolean()) return new Result("QUOTE_REFUSED", null);
            var total = new BigDecimal(offer.get("total").getAsString());
            if (total.signum() <= 0 || !atCounter.getAsBoolean()) return new Result("NOT_READY", null);
            var receipt = JsonParser.parseString((String)execute.invoke(null,bot,item,quantity,false,total)).getAsJsonObject();
            return new Result(receipt.get("ok").getAsBoolean() ? "SOLD" : "SALE_REFUSED", total);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            // No second execution or alternate economy: the shop may already have committed.
            return new Result("API_UNAVAILABLE_OR_UNCERTAIN", null);
        }
    }
}
