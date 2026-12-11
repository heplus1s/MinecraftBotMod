package dev.societybots.fabric;

import dev.societybots.core.HarvestPickupLedger;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Offline fixtures: terminal skill policy plus real provenance and async A*, not live Case1 evidence. */
class StrictTreeChopTest {
    final CellPos start=new CellPos(-40,71,-232),trunk=new CellPos(-40,71,-235);

    @Test void choppingKeepsItsWorkSlotWhenTheFirstLogCouldTriggerAxeCrafting() {
        assertFalse(IndependentAutonomy.needsToolDependency(Skill.CHOP_TREE));
        assertTrue(IndependentAutonomy.needsToolDependency(Skill.MINE_RESOURCE));
        assertFalse(IndependentAutonomy.needsToolDependency(Skill.CRAFT_AND_SMELT));
        assertEquals(Status.RUNNING,IndependentAutonomy.chopResult(1,0,false),"a harvest line is not a pickup receipt");
        assertEquals(Status.SUCCESS,IndependentAutonomy.chopResult(1,1,false));
        assertEquals(Status.SUCCESS,IndependentAutonomy.chopResult(1,1,true),"later expiry cannot erase confirmed success");
        assertEquals(Status.BLOCKED,IndependentAutonomy.chopResult(1,0,true));
        assertNotEquals(Status.SUCCESS,IndependentAutonomy.chopResult(0,1,true));
    }

    @Test void mergedLogPickupCreditsOnlyThisCutAndThisBot() {
        var bot=UUID.randomUUID();var source=UUID.randomUUID();var oldPile=UUID.randomUUID();
        var ledger=new HarvestPickupLedger<String>(bot,64,6000);
        ledger.track(source,"oak_log",1,100);
        ledger.merge(oldPile,source,1,0,101); // 30 unrelated logs already in the destination stack.
        assertNull(ledger.pickup(bot,source,1,0,102));
        var receipt=ledger.pickup(bot,oldPile,31,0,102);
        assertNotNull(receipt);assertEquals(1,receipt.count());
        assertEquals(Status.SUCCESS,IndependentAutonomy.chopResult(1,receipt.count(),false));
        assertNull(ledger.pickup(bot,oldPile,31,0,103),"no duplicate skill proof");
        var nextCall=new HarvestPickupLedger<String>(bot,64,6000);
        assertNull(nextCall.pickup(bot,oldPile,31,0,104),"a new skill cannot reuse the prior receipt");
        ledger.track(source,"oak_log",1,110);
        assertNull(ledger.pickup(UUID.randomUUID(),source,1,0,111));
        assertNull(ledger.pickup(bot,source,1,0,112));
        assertEquals(Status.BLOCKED,IndependentAutonomy.chopResult(1,0,true));
    }

    @Test void groundAcquisitionExcludesReportedRidgeAndCanopyTargets() {
        var feet=SurvivalWalk.block(start);
        assertTrue(IndependentAutonomy.groundTreeTarget(SurvivalWalk.block(trunk),feet));
        assertFalse(IndependentAutonomy.groundTreeTarget(new BlockPos(-44,78,-256),feet));
        assertFalse(IndependentAutonomy.groundTreeTarget(new BlockPos(-40,79,-235),feet));
        assertFalse(SurvivalWalk.groundStance(start.add(0,7,0),start));
        assertFalse(SurvivalWalk.groundStance(start.add(0,0,9),start));
        assertTrue(SurvivalWalk.groundStance(start.add(1,1,0),start));
    }

    @Test void groundSnapshotRejectsElevatedDetourEvenWhenBothGoalsAreOnGround() throws Exception {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-1;x<=6;x++) for(int z=-1;z<=1;z++) for(int y=-2;y<=6;y++) cells.put(start.add(x,y,z),BlockSnapshot.Cell.AIR);
        int[] heights={0,1,2,2,1,0};
        for(int x=0;x<heights.length;x++) cells.put(start.add(x,heights[x]-1,0),BlockSnapshot.Cell.SOLID);
        var goal=start.add(5,0,0);var request=new PathGateway.Request(start,goal,512,0);
        try(var gateway=new PathGateway()) {
            var budget=new TickBudget();budget.begin(1);
            var ordinary=gateway.submit(new BlockSnapshot(cells),request,budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,ordinary.status());
            assertTrue(ordinary.steps().stream().anyMatch(s->s.to().y()==73));
            budget.begin(2);
            var ground=gateway.submit(new BlockSnapshot(cells,70,72),request,budget).get(5,TimeUnit.SECONDS);
            assertNotEquals(PathGateway.Status.FOUND,ground.status());assertTrue(ground.expansions()>0);
            assertTrue(ground.steps().stream().allMatch(s->Math.abs(s.to().y()-71)<=1));
        }
    }

    @Test void pickupCanUseAdjacentGroundInsteadOfStandingOnTheRemainingTrunk() {
        var logDrop=new Box(-39.65,72,-234.65,-39.35,72.3,-234.35);
        assertTrue(SurvivalWalk.pickupStance(new BlockPos(-39,71,-235),logDrop));
        assertFalse(SurvivalWalk.pickupStance(new BlockPos(-36,71,-235),logDrop));
        assertFalse(SurvivalWalk.pickupStance(new BlockPos(-39,71,-235),logDrop.offset(0,6,0)));
    }

    @Test void threeBoundedCallsCollectThreeDistinctLogsAndReturnSuccessOnSameGroundTree() throws Exception {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-6;x<=6;x++) for(int z=-6;z<=6;z++) for(int y=-2;y<=5;y++)
            cells.put(start.add(x,y,z),y==-1?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        var remaining=new ArrayList<BlockPos>();
        for(int y=0;y<5;y++) { cells.put(trunk.add(0,y,0),BlockSnapshot.Cell.SOLID);remaining.add(SurvivalWalk.block(trunk.add(0,y,0))); }
        var bot=UUID.randomUUID();var feet=start;int expanded=0,now=0;
        var results=new ArrayList<SurvivalSkills.Result>();var cuts=new ArrayList<Integer>();
        try(var gateway=new PathGateway()) {
            for(int call=0;call<3;call++) {
                var target=IndependentAutonomy.treeTarget(remaining,Set.of(),p->p.getY()<=74,SurvivalWalk.block(feet));
                assertNotNull(target);cuts.add(target.getY());
                var snapshot=new BlockSnapshot(cells,70,72);
                var goals=SurvivalWalk.interactionStances(feet,SurvivalWalk.cell(target),1.62).stream()
                    .filter(p->p.y()==71 && SurvivalWalk.groundStance(p,start) && snapshot.stand(p)
                        && snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable()).toList();
                var budget=new TickBudget();budget.begin(now);
                var plan=gateway.submit(snapshot,new PathGateway.Request(feet,goals.get(0),512,0),goals,budget).get(5,TimeUnit.SECONDS);
                expanded+=plan.expansions();assertEquals(PathGateway.Status.FOUND,plan.status());
                for(var edge:plan.steps()) { feet=edge.to();assertEquals(71,feet.y());assertTrue(SurvivalWalk.groundStance(feet,start));now+=6; }
                cells.put(SurvivalWalk.cell(target),BlockSnapshot.Cell.AIR);remaining.remove(target);now+=150; // hand-cut fixture
                var receipts=new HarvestPickupLedger<String>(bot,64,6000);var drop=UUID.randomUUID();
                receipts.track(drop,"oak_log",1,now);
                assertEquals(Status.RUNNING,IndependentAutonomy.chopResult(1,0,false));
                var receipt=receipts.pickup(bot,drop,1,0,now+10);assertNotNull(receipt);
                results.add(new SurvivalSkills.Result(Skill.CHOP_TREE,IndependentAutonomy.chopResult(1,receipt.count(),false),"tree_log_collected",now+10));
                now+=50;
            }
        }
        assertEquals(List.of(71,72,73),cuts);
        assertEquals(3,results.stream().filter(r->r.skill()==Skill.CHOP_TREE && r.status()==Status.SUCCESS).count());
        assertTrue(expanded>0);assertEquals(71,feet.y());assertTrue(now<1200);
        assertEquals(2,remaining.size(),"the next call retains its admitted tree despite the removed root");
    }
}
