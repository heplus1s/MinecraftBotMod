package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import dev.societybots.core.SurvivalSkills.Skill;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Case1 geometry fixtures; production selectors and gateway, no running Minecraft server. */
class SurvivalStanceRouteTest {
    final CellPos start=new CellPos(-40,71,-229);
    final CellPos trunk=new CellPos(-40,71,-235);

    Map<CellPos,BlockSnapshot.Cell> air() {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) for(int y=-3;y<=5;y++)
            cells.put(start.add(x,y,z),BlockSnapshot.Cell.AIR);
        return cells;
    }

    // Ray against actual Minecraft cube geometry, including occluding logs/leaves in these fixtures.
    boolean visible(Map<CellPos,BlockSnapshot.Cell> cells,Vec3d eye,CellPos target) {
        var center=Vec3d.ofCenter(SurvivalWalk.block(target));
        double nearest=Double.POSITIVE_INFINITY;CellPos first=null;
        for(var entry:cells.entrySet()) {
            if(entry.getValue().passable()) continue;
            var hit=new Box(SurvivalWalk.block(entry.getKey())).raycast(eye,center);
            if(hit.isPresent() && eye.squaredDistanceTo(hit.get())<nearest) {
                nearest=eye.squaredDistanceTo(hit.get());first=entry.getKey();
            }
        }
        return target.equals(first);
    }

    List<CellPos> goals(Map<CellPos,BlockSnapshot.Cell> cells,CellPos feet,CellPos target) {
        var snapshot=new BlockSnapshot(cells);
        var candidates=SurvivalWalk.interactionStances(feet,target,1.62).stream()
            .filter(p->snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable())
            .filter(p->visible(cells,Vec3d.ofBottomCenter(SurvivalWalk.block(p)).add(0,1.62,0),target))
            .sorted(Comparator.comparingDouble(p->p.distanceSquared(feet))).toList();
        return SurvivalWalk.planningInteractionGoals(feet,candidates,snapshot::stand);
    }

    PathGateway.Plan plan(PathGateway gateway,Map<CellPos,BlockSnapshot.Cell> cells,CellPos feet,List<CellPos> goals) throws Exception {
        assertFalse(goals.isEmpty());var budget=new TickBudget();budget.begin(1);
        var plan=gateway.submit(new BlockSnapshot(cells),new PathGateway.Request(feet,goals.get(0),512,0),goals,budget)
            .get(5,TimeUnit.SECONDS);
        assertEquals(plan.expansions(),budget.nodes());assertTrue(plan.expansions()>0 && plan.expansions()<=512);
        return plan;
    }

    @Test void diagonalGroundStanceIsEnumeratedWhenEveryCardinalColumnIsObstructed() {
        var diagonal=trunk.add(1,0,1);
        var permitted=SurvivalWalk.interactionStances(start,trunk,1.62).stream()
            .filter(diagonal::equals).toList();
        assertEquals(diagonal,SurvivalWalk.planningGoal(permitted,p->true),
            "a clear, visible, supported diagonal stance must not report no_interaction_stance");
    }

    @Test void groundDirectlyBelowAnOverheadLogIsAnInteractionStance() {
        var overhead=start.add(0,3,0);
        assertTrue(SurvivalWalk.interactionStances(start,overhead,1.62).contains(start));
    }

    @Test void unreachableHighCrownIsDeferredAfterLowLogApproachesFail() {
        var low=SurvivalWalk.block(trunk);var second=low.up();var crown=low.up(9);
        var logs=List.of(crown,second,low);var failed=new HashSet<BlockPos>();
        assertEquals(low,IndependentAutonomy.treeTarget(logs,failed,p->false,SurvivalWalk.block(start)));
        failed.add(low);
        assertEquals(second,IndependentAutonomy.treeTarget(logs,failed,p->false,SurvivalWalk.block(start)));
        failed.add(second);
        assertNull(IndependentAutonomy.treeTarget(logs,failed,p->false,SurvivalWalk.block(start)),
            "a y=80 crown must not spend the tree's next approach on a canopy route");
        assertFalse(failed.contains(crown),"the deferred log remains surveyed");
    }

    @Test void diagonalWithActualVisibilitySupportAndGatewayReachesGroundInteraction() throws Exception {
        var cells=air();cells.put(trunk,BlockSnapshot.Cell.SOLID);
        var diagonal=trunk.add(1,0,1);
        // Only this diagonal has support in interaction range. Approach along the east corridor.
        for(int z=-229;z>=-234;z--) cells.put(new CellPos(-39,70,z),BlockSnapshot.Cell.SOLID);
        cells.put(start.add(0,-1,0),BlockSnapshot.Cell.SOLID);
        var goals=goals(cells,start,trunk);
        assertTrue(goals.contains(diagonal));assertTrue(goals.stream().allMatch(p->p.y()<=72));
        try(var gateway=new PathGateway()) {
            var plan=plan(gateway,cells,start,goals);
            assertEquals(PathGateway.Status.FOUND,plan.status());
            var end=plan.steps().get(plan.steps().size()-1).to();
            assertTrue(goals.contains(end));assertTrue(visible(cells,Vec3d.ofBottomCenter(SurvivalWalk.block(end)).add(0,1.62,0),trunk));
            assertTrue(plan.steps().stream().allMatch(e->e.to().y()==71));
        }
    }

    @Test void oneAsyncSearchBypassesNearestSupportedButDisconnectedStance() throws Exception {
        var cells=air();cells.put(trunk,BlockSnapshot.Cell.SOLID);
        var island=trunk.add(0,0,3);cells.put(island.add(0,-1,0),BlockSnapshot.Cell.SOLID);
        for(int x=-40;x<=-38;x++) cells.put(new CellPos(x,70,-229),BlockSnapshot.Cell.SOLID);
        for(int z=-229;z>=-234;z--) cells.put(new CellPos(-38,70,z),BlockSnapshot.Cell.SOLID);
        var goals=goals(cells,start,trunk);assertEquals(island,goals.get(0));
        var snapshot=new BlockSnapshot(cells);assertTrue(snapshot.stand(island));
        try(var gateway=new PathGateway()) {
            var budget=new TickBudget();budget.begin(1);
            var single=gateway.submit(snapshot,new PathGateway.Request(start,island,512,0),budget).get(5,TimeUnit.SECONDS);
            assertNotEquals(PathGateway.Status.FOUND,single.status());
            var plan=plan(gateway,cells,start,goals);
            assertEquals(PathGateway.Status.FOUND,plan.status());
            assertNotEquals(island,plan.steps().get(plan.steps().size()-1).to());
            assertTrue(plan.steps().stream().allMatch(e->e.to().y()==71));
        }
    }

    @Test void groundGoalTierPrecedesSupportedCanopyAndGeometryFallbackIsRetained() {
        var ground=start.add(1,0,0);var canopy=start.add(0,3,0);
        assertEquals(List.of(ground),SurvivalWalk.planningInteractionGoals(start,List.of(canopy,ground),p->true));
        assertEquals(List.of(ground),SurvivalWalk.planningInteractionGoals(start,List.of(canopy,ground),p->false));
        assertTrue(SurvivalWalk.planningInteractionGoals(start,List.of(),p->true).isEmpty());
    }

    @Test void nearbyHighTargetStaysInInteractionBranchAndHasNoGroundStance() {
        var crown=trunk.add(0,9,0);
        assertTrue(SurvivalWalk.localInteraction(start,crown,true));
        assertFalse(SurvivalWalk.localInteraction(start,crown,false));
        assertFalse(SurvivalWalk.localInteraction(start,trunk.add(20,0,0),true));
        assertTrue(SurvivalWalk.interactionStances(start,crown,1.62).stream().noneMatch(p->p.y()<=72));
    }

    @Test void ordinarySegmentsPreferTargetHeightIncludingDescentFromY77() {
        assertEquals(-2,SurvivalWalk.segmentHeights(start.add(0,6,0),trunk)[0]);
        assertEquals(-1,SurvivalWalk.segmentHeights(start,start.add(2,-1,0))[0]);
        assertEquals(2,SurvivalWalk.segmentHeights(start,start.add(2,2,0))[0]);
        assertEquals(0,SurvivalWalk.segmentHeights(start,trunk)[0]);
        assertEquals(7,Arrays.stream(SurvivalWalk.segmentHeights(start,trunk)).distinct().count());
    }

    @Test void blockedIntermediateColumnStillHasReachableGroundSegment() throws Exception {
        var cells=air();var target=start.add(0,0,-16);
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) cells.put(start.add(x,-1,z),BlockSnapshot.Cell.SOLID);
        for(int y=0;y<=5;y++) cells.put(start.add(0,y,-5),BlockSnapshot.Cell.SOLID);
        var snapshot=new BlockSnapshot(cells);
        var candidates=SurvivalWalk.segmentStances(start,target).stream()
            .filter(p->snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable()).toList();
        var best=SurvivalWalk.planningGoal(candidates,snapshot::stand);assertNotNull(best);assertEquals(71,best.y());
        try(var gateway=new PathGateway()) {
            var plan=plan(gateway,cells,start,candidates.stream().filter(p->p.y()==best.y()).toList());
            assertEquals(PathGateway.Status.FOUND,plan.status());assertTrue(plan.steps().stream().allMatch(e->e.to().y()==71));
        }
        assertTrue(SurvivalWalk.segmentStances(start,trunk.add(0,0,2)).stream()
            .allMatch(p->p.x()==trunk.x() && p.z()==trunk.z()+2),"near terminal points keep exact X/Z");
    }

    @Test void craftAndChopScoutSkipCanopyEvenWhenItIsFirstAdmissibleEndpoint() {
        var feet=SurvivalWalk.block(start);var high=feet.east(16).up(8);var ground=feet.south(16);
        for(var skill:List.of(Skill.CHOP_TREE,Skill.CRAFT_AND_SMELT,Skill.EXPLORE_WILDERNESS)) {
            var scout=new IndependentAutonomyScout();var selected=new ArrayList<BlockPos>();
            var result=scout.choose(feet,0,0,p->(p.equals(high) || p.equals(ground))
                && IndependentAutonomy.groundResourceScout(skill,feet,p,p.equals(high)),p->{selected.add(p);return true;});
            assertEquals(IndependentAutonomyScout.Selection.FOUND,result);assertEquals(List.of(ground),selected);
            assertFalse(IndependentAutonomy.groundResourceScout(skill,feet,feet.east(),true));
            assertFalse(IndependentAutonomy.groundResourceScout(skill,feet,high,false));
        }
        assertFalse(IndependentAutonomy.groundResourceScout(Skill.EXPLORE_WILDERNESS,feet,high,true));
    }

    @Test void multiGoalSameCellSuccessCanCenterOnActualGoalInsteadOfFirstCandidate() throws Exception {
        var cells=air();cells.put(start.add(0,-1,0),BlockSnapshot.Cell.SOLID);
        try(var gateway=new PathGateway()) {
            var plan=plan(gateway,cells,start,List.of(start.add(2,0,0),start));
            assertEquals(PathGateway.Status.FOUND,plan.status());assertTrue(plan.steps().isEmpty());
            assertTrue(SurvivalWalk.needsCentering(plan,start,start));
        }
    }

    @Test void multiGoalSearchCannotCrossDeniedCorridorOrSpendMoreThanSharedBudget() throws Exception {
        var cells=air();cells.put(start.add(0,-1,0),BlockSnapshot.Cell.SOLID);
        var goal=start.add(2,0,0);cells.put(goal.add(0,-1,0),BlockSnapshot.Cell.SOLID);
        cells.put(start.add(1,0,0),BlockSnapshot.Cell.DENIED);
        var goals=List.of(goal,goal.add(0,0,1));
        try(var gateway=new PathGateway()) {
            var plan=plan(gateway,cells,start,goals);
            assertEquals(PathGateway.Status.FAIL,plan.status());assertTrue(plan.steps().isEmpty());
            var budget=new TickBudget();budget.begin(1);
            while(budget.node()) {}
            var exhausted=gateway.submit(new BlockSnapshot(cells),new PathGateway.Request(start,goal,512,0),goals,budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.BUDGET_EXHAUSTED,exhausted.status());assertEquals(0,exhausted.expansions());
        }
    }

    @Test void naturalOakSelectionRoutesAndThreeHandCutsStayAtGroundLevel() throws Exception {
        var cells=air();var logs=new ArrayList<BlockPos>();
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) cells.put(start.add(x,-1,z),BlockSnapshot.Cell.SOLID);
        for(int y=0;y<5;y++) { cells.put(trunk.add(0,y,0),BlockSnapshot.Cell.SOLID);logs.add(SurvivalWalk.block(trunk.add(0,y,0))); }
        for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0 || z!=0)
            cells.put(trunk.add(x,4,z),BlockSnapshot.Cell.SOLID);
        logs.add(SurvivalWalk.block(trunk.add(0,9,0)));
        var feet=start;int cuts=0,steps=0,now=40;var watch=new ProgressWatch();watch.resume(0,feet.x()+.5,71,feet.z()+.5);
        try(var gateway=new PathGateway()) {
            while(cuts<3) {
                var eye=Vec3d.ofBottomCenter(SurvivalWalk.block(feet)).add(0,1.62,0);
                var log=IndependentAutonomy.treeTarget(logs,Set.of(),p->eye.squaredDistanceTo(Vec3d.ofCenter(p))<=16
                    && visible(cells,eye,SurvivalWalk.cell(p)),SurvivalWalk.block(feet));
                assertNotNull(log);assertTrue(log.getY()<=75);
                var goals=goals(cells,feet,SurvivalWalk.cell(log));
                var plan=plan(gateway,cells,feet,goals);assertEquals(PathGateway.Status.FOUND,plan.status());
                for(var edge:plan.steps()) { assertEquals(71,edge.to().y());feet=edge.to();steps++;now+=6; }
                // Timed cutting inputs are simulated; inventory collection still requires live QA.
                for(int cut=0;cut<=150;cut++,now++) assertFalse(watch.stalled(now,feet.x()+.5,71,feet.z()+.5,true,cut/150d));
                cells.put(SurvivalWalk.cell(log),BlockSnapshot.Cell.AIR);logs.remove(log);cuts++;
                watch.resume(now,feet.x()+.5,71,feet.z()+.5);now+=40;
            }
        }
        assertEquals(3,cuts);assertTrue(steps>0);assertEquals(71,feet.y());
        assertTrue(logs.stream().anyMatch(p->p.getY()==80));
    }
}
