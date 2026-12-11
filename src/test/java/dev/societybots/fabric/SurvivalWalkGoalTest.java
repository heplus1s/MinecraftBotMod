package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline goal admission and real async gateway checks; no Minecraft server is started. */
class SurvivalWalkGoalTest {
    private final CellPos origin=new CellPos(-40,71,-229);

    private BlockSnapshot snapshot(CellPos target) {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) for(int y=-3;y<=5;y++)
            cells.put(origin.add(x,y,z),y<0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        cells.put(target,BlockSnapshot.Cell.SOLID);
        return new BlockSnapshot(cells);
    }

    @Test void nearbyInteractionWithAllLiveStancesUnsupportedStillSubmitsAndExpands() throws Exception {
        var target=new CellPos(-40,71,-235);
        assertTrue(origin.distanceSquared(target)<64);
        var stances=List.of(target.add(0,0,1),target.add(1,0,0),target.add(-1,0,0),target.add(0,0,-1));
        int[] footingChecks={0};
        var goal=SurvivalWalk.planningGoal(stances,p->{footingChecks[0]++;return false;});
        assertEquals(stances.size(),footingChecks[0]);
        assertNotNull(goal,"live stance support cannot turn a permitted geometric goal into a null capture abort");
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(snapshot(target),new PathGateway.Request(origin,goal,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());
            assertFalse(plan.steps().isEmpty());
            assertEquals(goal,plan.steps().get(plan.steps().size()-1).to());
            assertTrue(plan.expansions()>0);
            assertEquals(plan.expansions(),budget.nodes());
        }
    }

    @Test void ordinarySegmentAlsoFallsBackButSnapshotSupportStillRejectsUnsafeEdges() throws Exception {
        var segment=origin.add(5,0,0);
        var goal=SurvivalWalk.planningGoal(List.of(segment,segment.add(0,1,0)),p->false);
        assertNotNull(goal);
        var unsafe=new BlockSnapshot(Map.of(origin.add(0,-1,0),BlockSnapshot.Cell.SOLID,
            origin,BlockSnapshot.Cell.AIR,origin.add(0,1,0),BlockSnapshot.Cell.AIR));
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(unsafe,new PathGateway.Request(origin,goal,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FAIL,plan.status());
            assertTrue(plan.steps().isEmpty(),"a geometric goal does not authorize an unsupported movement");
            assertTrue(plan.expansions()>0,"even an unsafe snapshot must reach A* instead of aborting capture");
        }
    }

    @Test void supportedStanceKeepsPriorityAndAbsentGeometricCandidatesRemainRejected() {
        var near=origin.add(0,0,-5);var supported=origin.add(1,0,-6);
        assertEquals(supported,SurvivalWalk.planningGoal(List.of(near,supported),supported::equals));
        assertNull(SurvivalWalk.planningGoal(List.of(),p->{fail("no permitted candidate");return true;}));
    }

    @Test void bothRealGoalBranchesUseFallbackAfterGeometryAndKeepExecutionSafety() throws Exception {
        var code=new ClassNode();
        try(var in=getClass().getResourceAsStream("/dev/societybots/fabric/SurvivalWalk.class")) {
            assertNotNull(in);new ClassReader(in).accept(code,0);
        }
        var goal=code.methods.stream().filter(m->m.name.equals("segmentGoal")).findFirst().orElseThrow();
        var calls=Arrays.stream(goal.instructions.toArray()).filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
        assertEquals(1,calls.stream().filter(c->c.name.equals("planningGoal")).count());
        assertTrue(calls.stream().anyMatch(c->c.name.equals("verifiedInteractionGoals")),"interaction submits the live stand and all ground alternatives");
        assertFalse(calls.stream().anyMatch(c->c.name.equals("liveFooting")),"support must be a preference passed to the selector, not a candidate admission gate");
        for(String name:List.of("allowed","approachClear","raycast","sample")) assertTrue(calls.stream().anyMatch(c->c.name.equals(name)),name);
        var approach=code.methods.stream().filter(m->m.name.equals("approachClear")).findFirst().orElseThrow();
        var admission=Arrays.stream(approach.instructions.toArray()).filter(i->i instanceof MethodInsnNode)
            .map(i->((MethodInsnNode)i).name).toList();
        assertTrue(admission.containsAll(List.of("bodyClear","sample","approachClearance")),"tree clearance extends body geometry admission");
        var tick=code.methods.stream().filter(m->m.name.equals("tick")).findFirst().orElseThrow();
        var execution=Arrays.stream(tick.instructions.toArray()).filter(i->i instanceof MethodInsnNode).map(i->((MethodInsnNode)i).name).toList();
        assertTrue(execution.containsAll(List.of("liveFooting","sweptSupport","allowed","bodyClear")));
        var capture=code.methods.stream().filter(m->m.name.equals("capture")).findFirst().orElseThrow();
        assertTrue(Arrays.stream(capture.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c
            && c.owner.equals("dev/societybots/survival/PathGateway") && c.name.equals("submit")));
    }
}
