package dev.societybots.core;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShopOutputSaleTest {
    static final UUID BOT=UUID.randomUUID();
    static final List<String> calls=new ArrayList<>();
    public static class ExistingProtocol {
        public static String quote(UUID bot,String item,int count,boolean buy) {
            assertEquals(BOT,bot); assertEquals("minecraft:coal",item); assertEquals(4,count);
            assertFalse(buy); calls.add("quote"); return "{\"ok\":true,\"total\":\"12.5\"}";
        }
        public static String execute(UUID bot,String item,int count,boolean buy,BigDecimal total) {
            assertFalse(buy); assertEquals(new BigDecimal("12.5"),total); calls.add("execute");
            return "{\"ok\":true}";
        }
    }
    public static class QuoteOnly {
        public static String quote(UUID bot,String item,int count,boolean buy) { fail("Must resolve both methods first"); return ""; }
    }
    @BeforeEach void reset() { calls.clear(); }
    @Test void absentShopNeverLoadsTypeOrTouchesCounter() {
        var result=ShopOutputSale.sell(false,()->{fail();return true;},BOT,"minecraft:coal",4,
                name->{fail();return null;});
        assertEquals("SHOPMOD_ABSENT",result.status()); assertTrue(calls.isEmpty());
    }
    @Test void usesOnlyExistingQuoteThenExecuteSaleSignatures() {
        var result=ShopOutputSale.sell(true,()->true,BOT,"minecraft:coal",4,name->{
            assertEquals("dev.jdguo.shop.api.ShopMarket",name); return ExistingProtocol.class;
        });
        assertTrue(result.sold()); assertEquals(List.of("quote","execute"),calls);
    }
    @Test void missingExecuteStopsWithoutAlternateApi() {
        var result=ShopOutputSale.sell(true,()->true,BOT,"minecraft:coal",4,name->QuoteOnly.class);
        assertEquals("API_UNAVAILABLE_OR_UNCERTAIN",result.status()); assertTrue(calls.isEmpty());
    }
    @Test void losingCounterAfterQuotePreventsExecution() {
        int[] checks={0};
        var result=ShopOutputSale.sell(true,()->++checks[0]==1,BOT,"minecraft:coal",4,name->ExistingProtocol.class);
        assertFalse(result.sold()); assertEquals(List.of("quote"),calls);
    }
}
