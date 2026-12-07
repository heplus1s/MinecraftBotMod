package dev.societybots.core;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.jupiter.api.Test;

public final class WorkProgressTest {
    @Test void liveFixPolicies() throws Exception { run(); }
    static void run() throws Exception {
        for (int x=-1;x<=1;x++) for(int y=-1;y<=1;y++) for(int z=-1;z<=1;z++)
            check(WorkProgress.arrived(10+x,64+y,20+z,10,64,20), "adjacent arrival");
        check(!WorkProgress.arrived(12,64,20,10,64,20), "two horizontal blocks");
        check(!WorkProgress.arrived(10,66,20,10,64,20), "two vertical blocks");
        check(!WorkProgress.arrived(Integer.MIN_VALUE,0,0,Integer.MAX_VALUE,0,0), "coordinate overflow");
        var prep = new WorkProgress();
        check(!prep.expired(999999), "ordinary idle work has no supply timer");
        check(prep.age(100) == -1, "unstarted preparation is observable");
        check(WorkProgress.PREPARATION_TICKS == 1200L, "existing preparation budget");
        prep.begin(100);
        check(prep.age(125) == 25, "preparation age is observable");
        prep.begin(1000);
        check(!prep.expired(1299), "allow bounded preparation");
        check(prep.expired(1300), "missing box, stock, path or space cannot wait forever");
        check(prep.expired(1400), "waiting does not reset progress");
        prep.progress(1400);
        check(!prep.expired(1400), "productive step resets timer");
        check(prep.expired(1399), "clock rollback fails closed");
        prep.clear();
        check(prep.age(1500) == -1, "cleared preparation is observable");
        check(!prep.expired(999999), "completed work leaves preparation");
        // Accept at tick 500: approach retries and a later seedTrip must share this deadline.
        var accepted = new WorkProgress();
        accepted.begin(500);
        for (long tick = 520; tick < 1700; tick += 20) accepted.begin(tick);
        check(accepted.age(1699) == 1199 && !accepted.expired(1699), "accept starts approach budget");
        check(accepted.expired(1700), "expiry without ever entering seedTrip");
        accepted.begin(1700);
        check(accepted.expired(1700), "late seedTrip cannot extend accepted job deadline");
        check(!WorkProgress.arrived(180,150,118,182,149,118), "live two-block stall is not arrival");
        check(WorkProgress.arrived(181,150,118,182,149,118), "approach adjacent recorded start");
        check(!WorkProgress.arrived(181,150,118,183,150,118), "start arrival alone is not crop arrival");
        check(WorkProgress.arrived(182,150,118,183,149,118), "approach farmland recording");
        check(WorkProgress.arrived(182,150,118,183,150,118), "approach resolved crop above farmland");
        var bot=UUID.randomUUID(); var owner=UUID.randomUUID();
        var terms=new Employment.Terms(BigDecimal.ONE,WagePricing.SERVER_MONTH_TICKS,3);
        var hire=Employment.waged(UUID.randomUUID(),bot,owner,terms,100);
        check(WorkProgress.standby(hire,false), "fresh hire waits");
        check(!WorkProgress.standby(hire,true), "assignment preempts standby");
        check(!WorkProgress.standby(new Employment(hire.contractId(),bot,null,
            Employment.Scheme.INDEPENDENT,null,0,0),false), "released worker is independent");
        var dir=Files.createTempDirectory("standby-check-");
        var file=dir.resolve("payroll.tsv");
        try {
            var journal=PayrollJournal.read(file);
            var price=new WagePricing.ContractPrice(bot,"notes",BigDecimal.ONE,WagePricing.SERVER_MONTH_TICKS);
            check(journal.add(new Payroll.State(hire,price,null)), "save existing payroll format");
            var restored=PayrollJournal.read(file).entries().get(0).agreement();
            check(restored.equals(hire) && WorkProgress.standby(restored,false), "standby survives payroll reload");
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(dir); }
        System.out.println("WorkProgressTest passed");
    }
    private static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
}
