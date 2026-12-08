package dev.societybots.militia;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LightPaidOwnershipTest {
    @TempDir Path temp;
    private LightUnitLedger.Unit civilian() {
        return new LightUnitLedger.Unit(UUID.randomUUID(),null,UUID.randomUUID(),LightUnitLedger.Kind.WORKER,
                0,false,0,0,false,null,LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN,null,0));
    }
    @Test void neutralCivilianHasNoOwnerAndIsAvailableForPaidMarketBuyout() {
        var unit=civilian(); assertNull(unit.owner()); assertTrue(unit.marketAvailable(0));
        assertFalse(unit.marketAvailable(0) && unit.campaign().status()==LightUnitRecord.Status.OWNED);
        assertNull(unit.paidDelivery("PAID",720000)); // No staged purchase, no new owner.
        assertThrows(IllegalArgumentException.class,()->unit.status(LightUnitRecord.OWNED,UUID.randomUUID()));
    }
    @Test void playerIncludingAdminAndIndependentBotNeedPaidReceiptAndDurableHireContract() throws Exception {
        // The household path is identical for normal players and OP: no permission field enters settlement.
        for(String buyerType:List.of("player","admin","independent-bot")) {
            var ledger=LightUnitLedger.read(temp.resolve(buyerType+".tsv")); var original=civilian(); assertTrue(ledger.add(original));
            var buyer=UUID.randomUUID(); var contract=UUID.randomUUID(); var operation=UUID.randomUUID();
            var staged=original.stage(new LightUnitLedger.Sale(buyer,contract,operation,100,false,buyerType.equals("independent-bot")));
            assertTrue(ledger.replace(original,staged));
            var reloaded=LightUnitLedger.read(temp.resolve(buyerType+".tsv")).get(original.id());
            assertNull(reloaded.owner()); assertEquals(operation,reloaded.sale().operation());
            assertFalse(reloaded.marketAvailable(100));
            for(String receipt:List.of("NOT_FOUND","UNAVAILABLE","INSUFFICIENT","DENIED","PENDING","PAID ")) {
                assertNull(reloaded.paidDelivery(receipt,720100),receipt); assertNull(reloaded.owner());
            }
            var hired=reloaded.paidDelivery("PAID",720100);
            assertNotNull(hired); assertEquals(buyer,hired.owner()); assertEquals(contract,hired.contract());
            assertEquals(LightUnitRecord.Status.OWNED,hired.campaign().status());
            assertEquals(buyerType.equals("independent-bot")?LightUnitLedger.Funding.PERSONAL_BOT:LightUnitLedger.Funding.HOUSEHOLD,hired.funding());
            assertTrue(ledger.replace(staged,hired));
            var saved=LightUnitLedger.read(temp.resolve(buyerType+".tsv")).get(original.id());
            assertEquals(hired,saved); assertNull(saved.paidDelivery("PAID",720200)); // Replayed receipt cannot hire again.
        }
    }
    @Test void oldLedgerAndOfflineRedemptionDebtRemainIntactWhenNamesAreAssigned() throws Exception {
        var path=temp.resolve("legacy.tsv"); var ledger=LightUnitLedger.read(path); var unit=civilian();
        // Existing debt references are retained exactly; naming never edits employment/bank records.
        var campaign=new LightUnitRecord(LightUnitRecord.Status.FREE_CIVILIAN,null,0,null,UUID.randomUUID(),UUID.randomUUID(),1234);
        unit=unit.status(campaign,null); assertTrue(ledger.add(unit));
        var before=Files.readAllBytes(path); var names=new LightUnitNames(); names.remember(unit.id(),"");
        assertArrayEquals(before,Files.readAllBytes(path));
        assertEquals(unit,LightUnitLedger.read(path).get(unit.id()));
        assertEquals(1234,LightUnitLedger.read(path).get(unit.id()).campaign().debtPeriod());
    }
}
