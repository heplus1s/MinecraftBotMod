package dev.societybots.militia;

import dev.societybots.core.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static dev.societybots.InstructionRouteAssertions.*;
import static org.junit.jupiter.api.Assertions.*;

class LightOccupationMatrixTest {
    private final UUID owner=UUID.randomUUID(), named=UUID.randomUUID(), selected=UUID.randomUUID();
    private LightUnitLedger.Unit worker(UUID id,UUID holder) {
        return new LightUnitLedger.Unit(id,holder,UUID.randomUUID(),LightUnitLedger.Kind.WORKER,20000,
                false,0,0,false,null,LightUnitRecord.OWNED,LightUnitLedger.Funding.HOUSEHOLD);
    }
    private LightNames.ChatCandidate candidate(UUID id,String name,UUID holder) {
        return new LightNames.ChatCandidate(id,name,LightEmployeeControl.taskAuthorized(worker(id,holder),owner));
    }
    private void taskRoute(String sample,LightTaskOrders.Task expected) throws Exception {
        var parsed=LightTaskOrders.rules(sample).orElseThrow(()->new AssertionError(sample)); assertEquals(expected,parsed);
        var calls=new AtomicInteger();
        var routed=LightTaskOrders.request(sample,named.toString(),true,false,()->{
            calls.incrementAndGet(); throw new AssertionError("offline matrix must not call a model");
        }).join().orElseThrow();
        assertEquals(expected,routed); assertEquals(0,calls.get());
        var executor=new LightTaskOrders.State(); executor.assign(routed); assertEquals(expected,executor.active());
        calls("militia/LightTaskChat","handle","core/LightTaskOrders","request");
        calls("militia/LightTaskChat","handle","militia/LightUnitEntity","assignOwnerTask");
        calls("militia/LightUnitEntity","assignOwnerTask","core/LightTaskOrders$State","assign");
        switch(expected) {
            case CHOP,GATHER -> calls("militia/LightUnitEntity","ownerTaskStep","fabric/LightWork","harvestNatural");
            case FOLLOW,RALLY -> calls("militia/LightUnitEntity","ownerTaskStep","militia/LightUnitEntity","nearOrWalk");
            case FARM,HAUL -> field("militia/LightUnitEntity","assignOwnerTask","militia/WorkerWork$Kind",expected.name());
            case STOP -> {
                calls("militia/LightUnitEntity","assignOwnerTask","militia/LightUnitEntity","stopWalking");
                field("militia/LightUnitEntity","assignOwnerTask","militia/WorkerWork$State","IDLE");
            }
        }
    }
    @ParameterizedTest @CsvSource({"过来跟我走,FOLLOW","在这里集合,RALLY","去砍周围的树,CHOP",
            "在这里种田,FARM","把箱子里的东西搬过去,HAUL","停工,STOP"})
    void row11LightWorkerVerbatimSamples(String sample,LightTaskOrders.Task task) throws Exception { taskRoute(sample,task); }

    @Test void row11SeventhTaskGatherUsesSameAuthorizedExecutor() throws Exception {
        taskRoute("采集浆果",LightTaskOrders.Task.GATHER);
    }
    @ParameterizedTest @CsvSource({"全军 跟随,FOLLOW","全军 坚守,HOLD","全军 停火,CEASEFIRE","全军 撤退,WITHDRAW"})
    void row12LightGuardsUseMilitaryGroupExecutor(String sample,QuickWarOrder.Action action) throws Exception {
        var parsed=QuickWarOrder.parse(sample).orElseThrow();
        assertEquals(QuickWarOrder.Target.ALL,parsed.target()); assertEquals(action,parsed.action());
        assertTrue(QuickWarOrder.dispatch(owner,owner,owner,null,false));
        var officer=UUID.randomUUID();
        assertTrue(QuickWarOrder.dispatch(officer,owner,officer,officer,true));
        assertFalse(QuickWarOrder.dispatch(UUID.randomUUID(),owner,owner,null,false));
        assertFalse(QuickWarOrder.dispatch(officer,owner,officer,officer,false));
        var applied=QuickWarOrder.State.DEFAULT.apply(parsed.action());
        if(action==QuickWarOrder.Action.CEASEFIRE || action==QuickWarOrder.Action.WITHDRAW) assertFalse(applied.fire());
        calls("fabric/QuickWarOrders","handle","core/QuickWarOrder","parse");
        calls("fabric/QuickWarOrders","handle","fabric/QuickWarOrders","dispatch");
        calls("fabric/QuickWarOrders","dispatch","militia/LightUnitEntity","warContract");
        calls("fabric/QuickWarOrders","dispatch","core/QuickWarOrder","dispatch");
        calls("fabric/QuickWarOrders","dispatch","fabric/QuickWarOrders","change");
        calls("fabric/QuickWarOrders","change","core/QuickWarOrder$State","apply");
    }
    @Test void row12VerbatimSlashListExpandsToLightGuardOrders() throws Exception {
        String sample="全军 跟随 / 坚守 / 停火 / 撤退";
        var actions=List.of(QuickWarOrder.Action.FOLLOW,QuickWarOrder.Action.HOLD,QuickWarOrder.Action.CEASEFIRE,QuickWarOrder.Action.WITHDRAW);
        var alternatives=sample.substring("全军 ".length()).split(" / ");
        assertEquals(actions.size(),alternatives.length);
        for(int i=0;i<alternatives.length;i++) row12LightGuardsUseMilitaryGroupExecutor("全军 "+alternatives[i],actions.get(i));
    }
    @Test void stewardOnlyDispatchesIdleWorkersOwnedByTheSpeaker() throws Exception {
        var mine=worker(named,owner);
        assertTrue(LightStewardDispatch.eligible(mine,owner,true));
        assertFalse(LightStewardDispatch.eligible(mine,owner,false));
        assertFalse(LightStewardDispatch.eligible(worker(selected,UUID.randomUUID()),owner,true));
        assertFalse(LightStewardDispatch.eligible(null,owner,true));
        var neutral=new LightUnitLedger.Unit(UUID.randomUUID(),null,UUID.randomUUID(),LightUnitLedger.Kind.WORKER,0,
                false,0,0,false,null,LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN,null,0),LightUnitLedger.Funding.HOUSEHOLD);
        assertFalse(LightStewardDispatch.eligible(neutral,owner,true));
        var botOwned=new LightUnitLedger.Unit(UUID.randomUUID(),owner,UUID.randomUUID(),LightUnitLedger.Kind.WORKER,20000,
                false,0,0,false,null,LightUnitRecord.OWNED,LightUnitLedger.Funding.PERSONAL_BOT);
        assertFalse(LightStewardDispatch.eligible(botOwned,owner,true));
        calls("militia/LightStewardDispatch","eligible","militia/LightEmployeeControl","taskAuthorized");
        calls("militia/LightUnitEntity","assignOwnerTask","militia/LightEmployeeControl","taskAuthorized");
        calls("militia/LightStewardDispatch","dispatch","fabric/LightWork","ownerWorksite");
    }
    @ParameterizedTest @CsvSource({"过来跟我走,FOLLOW","在这里集合,RALLY","去砍周围的树,CHOP","采集浆果,GATHER",
            "在这里种田,FARM","把箱子里的东西搬过去,HAUL","停工,STOP"})
    void personalNameOverridesDifferentRightClickSelectionAndFeedsSevenTasks(String sample,LightTaskOrders.Task task) throws Exception {
        var nearby=List.of(candidate(named,"周禾",owner),candidate(selected,"林川",owner));
        var choice=LightNames.selectForChat("周禾 "+sample,nearby,selected);
        assertTrue(choice.addressed()); assertEquals(named,choice.unit()); assertNotEquals(selected,choice.unit());
        var body=LightNames.addressedBody("周禾 "+sample,"周禾").orElseThrow(); assertEquals(sample,body);
        taskRoute(body,task);
        calls("militia/LightTaskChat","handle","militia/LightNames","selectForChat");
        calls("militia/LightTaskChat","handle","militia/WorkerNetwork","selectForChat");
        calls("militia/LightTaskChat","handle","militia/LightEmployeeControl","taskAuthorized");
    }
    @Test void ambiguousOwnedLegacyDuplicatesAreRejectedInsteadOfUsingPanelSelection() {
        var nearby=List.of(candidate(named,"周禾",owner),candidate(UUID.randomUUID(),"周禾",owner),candidate(selected,"林川",owner));
        var choice=LightNames.selectForChat("周禾 去砍周围的树",nearby,selected);
        assertTrue(choice.addressed()); assertNull(choice.unit());
    }
    @Test void unownedNamesNeverFallBackToAnOwnedSelectedWorker() {
        var nearby=List.of(candidate(named,"周禾",UUID.randomUUID()),candidate(selected,"林川",owner));
        var choice=LightNames.selectForChat("周禾 去砍周围的树",nearby,selected);
        assertTrue(choice.addressed()); assertNull(choice.unit());
    }
    @Test void unnamedSpeechRetainsPanelSelectionAndOneOwnedDuplicateIsUnambiguous() {
        var nearby=List.of(candidate(named,"周禾",owner),candidate(UUID.randomUUID(),"周禾",UUID.randomUUID()),candidate(selected,"林川",owner));
        assertEquals(new LightNames.ChatSelection(false,selected),LightNames.selectForChat("去砍周围的树",nearby,selected));
        assertEquals(new LightNames.ChatSelection(true,named),LightNames.selectForChat("周禾 去砍周围的树",nearby,selected));
    }
    @Test void unauthorizedTaskCannotReachExecutorOrCallModel() {
        var calls=new AtomicInteger();
        assertTrue(LightTaskOrders.request("去砍周围的树",named.toString(),false,true,()->{
            calls.incrementAndGet(); throw new AssertionError("unauthorized request");
        }).join().isEmpty());
        assertEquals(0,calls.get());
    }
}
