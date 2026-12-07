package dev.societybots.militia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.militia.LightIdleActivity.Activity.*;

class LightIdleActivityTest {
    private LightIdleActivity.Context context(WorkerWork.Kind kind, WorkerWork.State state, int hunger, float health) {
        return new LightIdleActivity.Context(true, LightUnitRecord.Status.OWNED, kind, state, hunger, health, 20,
                false, false, false, false, false);
    }
    @Test void ownedIdleWorkerWandersWhileWorkAndNeedsTakePriority() {
        assertEquals(WANDER, LightIdleActivity.choose(context(WorkerWork.Kind.IDLE, WorkerWork.State.IDLE, 20, 20)));
        for (var kind : new WorkerWork.Kind[]{WorkerWork.Kind.FARM, WorkerWork.Kind.HAUL})
            assertEquals(HOLD, LightIdleActivity.choose(context(kind, WorkerWork.State.WORKING, 20, 20)));
        assertEquals(REST, LightIdleActivity.choose(context(WorkerWork.Kind.IDLE, WorkerWork.State.IDLE, 20, 4)));
        assertEquals(EAT, LightIdleActivity.choose(context(WorkerWork.Kind.IDLE, WorkerWork.State.NO_FOOD, 0, 20)));
        assertEquals(EAT, LightIdleActivity.choose(context(WorkerWork.Kind.FARM, WorkerWork.State.WORKING, 4, 20)));
        assertEquals(HOLD, LightIdleActivity.choose(context(WorkerWork.Kind.IDLE, WorkerWork.State.SUPPLY_FAILED, 20, 20)));
    }
    @Test void onlyOwnedWorkersWanderAndAllMotionHoldersWin() {
        for (var campaign : LightUnitRecord.Status.values()) {
            var c = new LightIdleActivity.Context(true, campaign, WorkerWork.Kind.IDLE, WorkerWork.State.IDLE,20,20,20,false,false,false,false,false);
            assertEquals(campaign==LightUnitRecord.Status.OWNED?WANDER:HOLD, LightIdleActivity.choose(c));
        }
        for (int blocker=0;blocker<5;blocker++) {
            var c = new LightIdleActivity.Context(blocker!=0,LightUnitRecord.Status.OWNED,WorkerWork.Kind.IDLE,
                    WorkerWork.State.IDLE,20,20,20,false,blocker==1,blocker==2,blocker==3,blocker==4);
            assertEquals(HOLD,LightIdleActivity.choose(c));
        }
        assertEquals(REST,LightIdleActivity.choose(new LightIdleActivity.Context(true,LightUnitRecord.Status.OWNED,
                WorkerWork.Kind.IDLE,WorkerWork.State.HURT,20,10,20,true,false,false,false,false)));
    }
    @Test void cargoAndInteractionSuppressWanderWithoutSuppressingSelfCare() {
        assertEquals(REST,LightIdleActivity.choose(new LightIdleActivity.Context(true,LightUnitRecord.Status.OWNED,
                WorkerWork.Kind.IDLE,WorkerWork.State.IDLE,20,4,20,false,false,true,true,true)));
        assertEquals(EAT,LightIdleActivity.choose(new LightIdleActivity.Context(true,LightUnitRecord.Status.OWNED,
                WorkerWork.Kind.IDLE,WorkerWork.State.NO_FOOD,0,20,20,false,false,true,true,true)));
    }
    @Test void lightPolicyHasNoAdvancedPlannerReferences() throws Exception {
        try(var stream=LightIdleActivity.class.getResourceAsStream("LightIdleActivity.class")) {
            String constants=new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            for(String forbidden:new String[]{"AdvancedArbitration","IndependentAutonomy","ProfessionChains","Stage0"})
                assertFalse(constants.contains(forbidden),forbidden);
        }
    }
}
