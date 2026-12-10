package dev.societybots.militia;

import dev.societybots.core.HouseholdPurchase;
import java.math.*;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

class LightHouseholdDebitTest {
    @TempDir Path dir;
    final UUID buyer=UUID.randomUUID(),unit=UUID.randomUUID(),contract=UUID.randomUUID(),op=UUID.randomUUID();
    HouseholdPurchase.Request request() { return new HouseholdPurchase.Request(buyer,contract,op,unit); }
    LightUnitLedger.Unit civilian() { return new LightUnitLedger.Unit(unit,null,UUID.randomUUID(),LightUnitLedger.Kind.WORKER,
        0,false,0,0,false,null,LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN,null,0)); }
    @ParameterizedTest @ValueSource(ints={300,10,9,0})
    void householdDebitAndDurableDeliveryOnlyOnRealPaidReceipt(int opening) throws Exception {
        var r=request();var balances=new HashMap<UUID,BigDecimal>();balances.put(buyer,BigDecimal.ZERO);
        UUID household=UUID.nameUUIDFromBytes(("household:"+buyer).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        balances.put(household,BigDecimal.valueOf(opening));var receipts=new HashMap<UUID,String>();int[] posts={0};
        var bank=new HouseholdPurchase.Bank() {
            public String receipt(HouseholdPurchase.Request terms) { return receipts.getOrDefault(terms.operation(),"NOT_FOUND"); }
            public String post(HouseholdPurchase.Request terms) {
                assertEquals(buyer,terms.owner());assertEquals(buyer,terms.localKey());assertEquals("societybots",terms.addon());
                assertEquals("household",terms.purpose());assertEquals("note",terms.currency());assertEquals(BigDecimal.TEN,terms.amount());
                assertNotEquals(contract,terms.mandate());assertEquals(unit,terms.payee());posts[0]++;
                String outcome="INSUFFICIENT";
                if(balances.get(household).compareTo(terms.amount())>=0) {
                    balances.compute(household,(k,v)->v.subtract(terms.amount()));balances.merge(unit,terms.amount(),BigDecimal::add);outcome="PAID";
                }
                receipts.put(terms.operation(),outcome);return outcome;
            }
        };
        var ledger=LightUnitLedger.read(dir.resolve("unit.tsv"));var original=civilian();assertTrue(ledger.add(original));
        var staged=original.stage(new LightUnitLedger.Sale(buyer,contract,op,100,false));assertTrue(ledger.replace(original,staged));
        String outcome=HouseholdPurchase.settle(r,bank);assertEquals(opening>=10?"PAID":"INSUFFICIENT",outcome);
        LightUnitEconomy.settle(ledger,staged,outcome,100,u->assertEquals(buyer,u.owner()));
        assertEquals(BigDecimal.valueOf(opening>=10?opening-10:opening),balances.get(household));assertEquals(BigDecimal.ZERO,balances.get(buyer));
        var restored=LightUnitLedger.read(dir.resolve("unit.tsv")).get(unit);
        assertEquals(opening>=10?buyer:null,restored.owner());
        assertEquals(opening>=10?LightUnitRecord.Status.OWNED:LightUnitRecord.Status.FREE_CIVILIAN,restored.campaign().status());
        assertEquals(outcome,HouseholdPurchase.settle(r,bank));assertEquals(1,posts[0]);
    }
    @Test void unknownConflictAndUnavailableNeverPostOrDeliver() {
        for(String outcome:List.of("UNAVAILABLE","CONFLICT","DENIED","PAID","INSUFFICIENT")) {
            assertEquals(outcome,HouseholdPurchase.settle(request(),new HouseholdPurchase.Bank() {
                public String receipt(HouseholdPurchase.Request r) { return outcome; }
                public String post(HouseholdPurchase.Request r) { fail("must not retry terminal/unknown receipt");return "PAID"; }
            }));
        }
    }
    /** Optional read-only companion verification: executes the actual existing BankBooks bytecode, no copied bank source. */
    @ParameterizedTest @ValueSource(ints={300,9})
    void realCompanionLedgerDebitsHouseholdAndPersistsIdempotentReceipt(int opening) throws Exception {
        Path reference=Path.of(System.getProperty("societybots.bankReferenceClasses",
            Path.of(System.getProperty("user.home"),"agent-tools/mc-t473u/MinecraftBankMod/build/classes/java/main").toString()));
        assumeTrue(Files.isRegularFile(reference.resolve("dev/jdguo/bank/ledger/BankBooks.class")),"read-only BankMod reference classes unavailable");
        try(var loader=new URLClassLoader(new java.net.URL[]{reference.toUri().toURL()},getClass().getClassLoader())) {
            Class<?> config=loader.loadClass("dev.jdguo.bank.currency.BankConfig"),books=loader.loadClass("dev.jdguo.bank.ledger.BankBooks");
            Class<?> accountType=loader.loadClass("dev.jdguo.bank.ledger.ModuleSavings");
            Class<?> mandateType=loader.loadClass("dev.jdguo.bank.ledger.ModulePayment$Mandate"),paymentType=loader.loadClass("dev.jdguo.bank.ledger.ModulePayment$Request");
            Object defaults=config.getMethod("defaults").invoke(null),bank=books.getMethod("create",config).invoke(null,defaults);
            var r=request();Object account=accountType.getConstructor(String.class,UUID.class,String.class,UUID.class).newInstance(r.addon(),buyer,r.purpose(),r.localKey());
            UUID accountId=(UUID)accountType.getMethod("id").invoke(account);
            assertTx(books.getMethod("openModuleSavings",accountType).invoke(bank,account));
            books.getMethod("setAlpha",String.class,BigDecimal.class).invoke(bank,"note",BigDecimal.ZERO);
            books.getMethod("setReserve",String.class,BigInteger.class).invoke(bank,"diamond",BigInteger.valueOf(100000));
            if(opening>0) {
                assertTx(books.getMethod("creditUnbacked",UUID.class,String.class,BigInteger.class).invoke(bank,accountId,"note",BigInteger.valueOf(opening)));
                assertTx(books.getMethod("transferTreasury",UUID.class,String.class,BigDecimal.class,boolean.class).invoke(bank,accountId,"note",BigDecimal.valueOf(opening),false));
            }
            Object mandate=mandateType.getConstructor(accountType,UUID.class,UUID.class,String.class,BigDecimal.class,BigDecimal.class,long.class)
                .newInstance(account,r.mandate(),unit,"note",r.amount(),r.amount(),1000L);
            assertTx(books.getMethod("authorizeModulePayment",mandateType,UUID.class,long.class).invoke(bank,mandate,buyer,10L));
            Object payment=paymentType.getConstructor(accountType,UUID.class,UUID.class,UUID.class,String.class,BigDecimal.class)
                .newInstance(account,r.mandate(),op,unit,"note",r.amount());
            final Object activeBank=bank;
            var gateway=new HouseholdPurchase.Bank() {
                public String receipt(HouseholdPurchase.Request ignored) {
                    try { return books.getMethod("modulePaymentReceipt",paymentType).invoke(activeBank,payment).toString(); }
                    catch(Exception e) { throw new AssertionError(e); }
                }
                public String post(HouseholdPurchase.Request ignored) {
                    try { assertTx(books.getMethod("postModulePayment",paymentType,long.class).invoke(activeBank,payment,20L));return receipt(ignored); }
                    catch(Exception e) { throw new AssertionError(e); }
                }
            };
            String expected=opening>=10?"PAID":"INSUFFICIENT";
            assertEquals(expected,HouseholdPurchase.settle(r,gateway));assertEquals(expected,HouseholdPurchase.settle(r,gateway));
            assertEquals(0,((BigDecimal)books.getMethod("balanceExact",UUID.class,String.class).invoke(bank,accountId,"note")).compareTo(BigDecimal.valueOf(opening>=10?opening-10:opening)));
            assertEquals(0,((BigDecimal)books.getMethod("balanceExact",UUID.class,String.class).invoke(bank,buyer,"note")).signum());
            Object json=books.getMethod("toJson").invoke(bank);
            Object reloaded=books.getMethod("fromJson",json.getClass(),config).invoke(null,json,defaults);
            assertEquals(expected,books.getMethod("modulePaymentReceipt",paymentType).invoke(reloaded,payment).toString());
            books.getMethod("checkInvariants").invoke(reloaded);
        }
    }
    static void assertTx(Object result) throws Exception { assertEquals(true,result.getClass().getMethod("success").invoke(result),result.toString()); }
}
