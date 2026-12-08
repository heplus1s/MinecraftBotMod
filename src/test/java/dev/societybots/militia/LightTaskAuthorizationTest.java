package dev.societybots.militia;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LightTaskAuthorizationTest {
    private final UUID owner=UUID.randomUUID();
    private LightUnitLedger.Unit unit(UUID holder,LightUnitLedger.Kind kind,boolean listed,LightUnitRecord campaign,LightUnitLedger.Funding funding) {
        return new LightUnitLedger.Unit(UUID.randomUUID(),holder,UUID.randomUUID(),kind,holder==null?0:20000,false,0,0,listed,null,campaign,funding);
    }
    @Test void onlyCurrentLedgerOwnerCanDirectWorker() {
        var worker=unit(owner,LightUnitLedger.Kind.WORKER,false,LightUnitRecord.OWNED,LightUnitLedger.Funding.HOUSEHOLD);
        assertTrue(LightEmployeeControl.taskAuthorized(worker,owner));
        assertFalse(LightEmployeeControl.taskAuthorized(worker,UUID.randomUUID()));
        assertFalse(LightEmployeeControl.taskAuthorized(worker,null));
        assertFalse(LightEmployeeControl.taskAuthorized(null,owner));
    }
    @Test void neutralWorkersSoldiersBotEmployeesAndRedemptionLocksRejectOwnerTasks() {
        var civilian=LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN,null,0);
        assertFalse(LightEmployeeControl.taskAuthorized(unit(null,LightUnitLedger.Kind.WORKER,false,civilian,LightUnitLedger.Funding.HOUSEHOLD),owner));
        assertFalse(LightEmployeeControl.taskAuthorized(unit(owner,LightUnitLedger.Kind.SOLDIER,false,LightUnitRecord.OWNED,LightUnitLedger.Funding.HOUSEHOLD),owner));
        assertFalse(LightEmployeeControl.taskAuthorized(unit(owner,LightUnitLedger.Kind.WORKER,true,LightUnitRecord.OWNED,LightUnitLedger.Funding.HOUSEHOLD),owner));
        assertFalse(LightEmployeeControl.taskAuthorized(unit(owner,LightUnitLedger.Kind.WORKER,false,LightUnitRecord.OWNED,LightUnitLedger.Funding.PERSONAL_BOT),owner));
        var leaving=LightUnitRecord.OWNED.leave(LightUnitRecord.Status.FREE_CIVILIAN,null,null,0);
        assertFalse(LightEmployeeControl.taskAuthorized(unit(owner,LightUnitLedger.Kind.WORKER,false,leaving,LightUnitLedger.Funding.HOUSEHOLD),owner));
        var worker=unit(owner,LightUnitLedger.Kind.WORKER,false,LightUnitRecord.OWNED,LightUnitLedger.Funding.HOUSEHOLD);
        var sale=new LightUnitLedger.Sale(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),1000);
        assertFalse(LightEmployeeControl.taskAuthorized(new LightUnitLedger.Unit(worker.id(),owner,worker.contract(),worker.kind(),20000,false,0,0,true,sale),owner));
    }
}
