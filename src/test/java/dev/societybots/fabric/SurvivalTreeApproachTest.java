package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Behavioral fixtures use the production stance/target selectors and the real async path gateway. */
class SurvivalTreeApproachTest {
    final CellPos start=new CellPos(-40,71,-229);
    final CellPos trunk=new CellPos(-40,71,-235);

    Map<CellPos,BlockSnapshot.Cell> oak() {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) for(int y=-3;y<=5;y++)
            cells.put(start.add(x,y,z),y<0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        for(int y=0;y<=6;y++) cells.put(trunk.add(0,y,0),BlockSnapshot.Cell.SOLID);
        return cells;
    }

    List<CellPos> permittedStances(BlockSnapshot snapshot,CellPos target) {
        return SurvivalWalk.interactionStances(start,target,1.62).stream()
            .filter(p->snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable())
            .sorted(Comparator.comparingDouble(p->p.distanceSquared(start))).toList();
    }

    @Test void crownCanBeApproachedFromSupportedGroundBelowItsHeight() throws Exception {
        var snapshot=new BlockSnapshot(oak());var crown=trunk.add(0,3,0);
        var candidates=permittedStances(snapshot,crown);
        var goal=SurvivalWalk.planningGoal(candidates,snapshot::stand);
        assertNotNull(goal);assertEquals(71,goal.y());
        assertNotEquals(crown.y(),goal.y(),"interaction goals must include the ground below the crown");
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(snapshot,new PathGateway.Request(start,goal,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());assertFalse(plan.steps().isEmpty());
            for(var edge:plan.steps()) {
                assertTrue(snapshot.stand(edge.from()));assertTrue(snapshot.stand(edge.to()));
                assertTrue(snapshot.footing((edge.from().x()+edge.to().x()+1)/2d,edge.from().y(),
                    (edge.from().z()+edge.to().z()+1)/2d));
            }
        }
    }

    @Test void stanceCandidatesStayInsideCaptureAndWithinActualFourBlockEyeReach() {
        for(var target:List.of(trunk,trunk.add(0,4,0),trunk.add(0,6,0)))
            for(var p:SurvivalWalk.interactionStances(start,target,1.62)) {
                double dx=p.x()-target.x(),dy=p.y()+1.62-target.y()-.5,dz=p.z()-target.z();
                assertTrue(dx*dx+dy*dy+dz*dz<=16);
                assertTrue(Math.abs(p.x()-start.x())<=6 && Math.abs(p.z()-start.z())<=6);
                assertTrue(p.y()>=start.y()-2 && p.y()<=start.y()+4);
            }
    }

    @Test void tallUnreachableCrownDoesNotPreemptThreeReachableLogs() {
        var feet=new BlockPos(-40,71,-234);var logs=new ArrayList<BlockPos>();
        for(int y=77;y>=71;y--) logs.add(new BlockPos(-40,y,-235));
        var failed=new HashSet<BlockPos>();var cut=new ArrayList<BlockPos>();
        for(int n=0;n<3;n++) {
            var next=IndependentAutonomy.treeTarget(logs,failed,p->p.getY()<=73,feet);
            assertNotNull(next);assertTrue(next.getY()<=73);cut.add(next);logs.remove(next);
        }
        assertEquals(List.of(71,72,73),cut.stream().map(BlockPos::getY).toList());
        assertTrue(logs.stream().anyMatch(p->p.getY()==77),"unreachable crowns remain surveyed for later work");
    }

    @Test void distantTreeStartsWithLowTrunkAndFailedApproachKeepsOtherLogsAvailable() {
        var logs=List.of(new BlockPos(-40,77,-235),new BlockPos(-40,72,-235),new BlockPos(-40,71,-235));
        var failed=new HashSet<BlockPos>();var feet=SurvivalWalk.block(start);
        var first=IndependentAutonomy.treeTarget(logs,failed,p->false,feet);
        assertEquals(71,first.getY());failed.add(first);
        var second=IndependentAutonomy.treeTarget(logs,failed,p->false,feet);
        assertEquals(72,second.getY());failed.add(second);
        assertNull(IndependentAutonomy.treeTarget(logs,failed,p->false,feet),"defer the crown until working from higher terrain");
        assertEquals(77,IndependentAutonomy.treeTarget(logs,failed,p->true,feet.up(5)).getY());
        failed.addAll(logs);assertNull(IndependentAutonomy.treeTarget(logs,failed,p->false,feet));
    }

    @Test void sameCellFoundPlanRequiresCenteringRatherThanAFalsePathFailure() throws Exception {
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(new BlockSnapshot(oak()),new PathGateway.Request(start,start,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());assertTrue(plan.steps().isEmpty());
            assertTrue(SurvivalWalk.needsCentering(plan,start,start));
            assertFalse(SurvivalWalk.needsCentering(new PathGateway.Plan(PathGateway.Status.FAIL,List.of(),1),start,start));
            assertFalse(SurvivalWalk.needsCentering(new PathGateway.Plan(PathGateway.Status.BUDGET_EXHAUSTED,List.of(),0),start,start));
        }
    }

    @Test void transientRevalidationWaitsAndReplansButPersistentFailureIsBounded() {
        var recovery=new SurvivalWalk.Recovery();
        assertTrue(recovery.retry(10));assertEquals(15,recovery.retryAt);
        assertTrue(recovery.retry(40));assertTrue(recovery.retry(70));assertFalse(recovery.retry(100));
        recovery.progressed();assertTrue(recovery.retry(101));assertEquals(106,recovery.retryAt);
    }

    @Test void realReplanSelectsAnotherSupportedStanceAndStillRejectsMissingFloor() throws Exception {
        var cells=oak();var snapshot=new BlockSnapshot(cells);
        var candidates=new ArrayList<>(permittedStances(snapshot,trunk));
        var rejected=SurvivalWalk.planningGoal(candidates,snapshot::stand);assertNotNull(rejected);
        candidates.remove(rejected);
        var goal=SurvivalWalk.planningGoal(candidates,snapshot::stand);assertNotNull(goal);assertNotEquals(rejected,goal);
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            assertEquals(PathGateway.Status.FOUND,gateway.submit(snapshot,new PathGateway.Request(start,goal,512,0),budget).get(5,TimeUnit.SECONDS).status());
            // Replanning a stale target never grants permission to cross a hole in the live snapshot.
            cells.entrySet().removeIf(e->e.getKey().y()<71 && !e.getKey().equals(start.add(0,-1,0)));
            var denied=gateway.submit(new BlockSnapshot(cells),new PathGateway.Request(start,goal,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FAIL,denied.status());assertTrue(denied.steps().isEmpty());
        }
    }

    @Test void standingNearOakCanPlanWalkThenCompleteThreeTimedCutsWithoutAxeOrScaffolds() throws Exception {
        var cells=oak();var pending=new ArrayList<BlockPos>();
        for(int y=77;y>=71;y--) pending.add(new BlockPos(-40,y,-235));
        var feet=start;var watch=new ProgressWatch();watch.resume(0,feet.x()+.5,feet.y(),feet.z()+.5);
        int now=40,harvested=0,motorSteps=0;
        try(var gateway=new PathGateway()) {
            while(harvested<3) {
                var at=feet;
                var target=IndependentAutonomy.treeTarget(pending,Set.of(),p->{
                    double dx=p.getX()-at.x(),dy=p.getY()+.5-at.y()-1.62,dz=p.getZ()-at.z();
                    return dx*dx+dy*dy+dz*dz<=16;
                },SurvivalWalk.block(feet));
                assertNotNull(target);
                var snapshot=new BlockSnapshot(cells);
                var stances=SurvivalWalk.interactionStances(feet,SurvivalWalk.cell(target),1.62).stream()
                    .filter(p->snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable())
                    .sorted(Comparator.comparingDouble(p->p.distanceSquared(at))).toList();
                var goal=SurvivalWalk.planningGoal(stances,snapshot::stand);assertNotNull(goal);
                var budget=new TickBudget();budget.begin(now);
                var plan=gateway.submit(snapshot,new PathGateway.Request(feet,goal,512,0),budget).get(5,TimeUnit.SECONDS);
                assertEquals(PathGateway.Status.FOUND,plan.status());
                for(var edge:plan.steps()) { assertTrue(snapshot.stand(edge.to()));feet=edge.to();now+=6;motorSteps++; }
                // Hand-cut progress and REST are fixture inputs, not claimed Minecraft harvest output.
                for(int cut=0;cut<=150;cut++,now++)
                    assertFalse(watch.stalled(now,feet.x()+.5,feet.y(),feet.z()+.5,true,cut/150d));
                cells.put(SurvivalWalk.cell(target),BlockSnapshot.Cell.AIR);pending.remove(target);harvested++;
                watch.resume(now,feet.x()+.5,feet.y(),feet.z()+.5);now+=40;
            }
        }
        assertEquals(3,harvested);assertTrue(motorSteps>0);
    }
}
