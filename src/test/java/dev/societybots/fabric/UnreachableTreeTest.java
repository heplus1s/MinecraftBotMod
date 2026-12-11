package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.*;
import static dev.societybots.survival.TargetScanner.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline connected-tree and clearance fixtures, using the live blacklist admission helper. */
class UnreachableTreeTest {
    final CellPos feet=new CellPos(0,71,0),root=feet.add(2,0,0),other=feet.add(-4,0,0);
    TargetScanner.Sample sample(TargetScanner.Kind kind) {
        return new TargetScanner.Sample(kind,kind==LOG?"log":kind.name(),true);
    }
    Map<CellPos,TargetScanner.Sample> forest() {
        var cells=new HashMap<CellPos,TargetScanner.Sample>();
        for(var p:List.of(root,other)) {
            cells.put(p.add(0,-1,0),sample(ROOT));
            for(int y=0;y<4;y++) cells.put(p.add(0,y,0),sample(LOG));
            cells.put(p.add(0,4,0),sample(NATURAL_LEAF));
        }
        cells.put(root.add(1,3,0),sample(LOG)); // Face-connected branch.
        cells.put(root.add(2,4,1),sample(LOG)); // Diagonal, separate component.
        return cells;
    }
    GroundTreeScanner scan(Map<CellPos,TargetScanner.Sample> cells) {
        var scanner=new GroundTreeScanner();var budget=new TickBudget();
        for(int tick=0;tick<200 && !scanner.done();tick++) {
            budget.begin(tick);scanner.step(feet,p->cells.getOrDefault(p,sample(AIR)),budget,48);
        }
        assertTrue(scanner.done());return scanner;
    }
    @Test void unreachableNaturalTreeFloodsItsSixConnectedLogsAndNextSelectionSkipsItUntilTtl() {
        var cells=forest();var scanner=scan(cells);var blacklist=new FailureBlacklist();
        assertEquals(root,scanner.tree().orElseThrow().root());
        IndependentAutonomy.blacklistTree(blacklist,root,List.of(root),p->cells.getOrDefault(p,sample(AIR)),100);
        assertTrue(blacklist.isBlocked(root,100));assertTrue(blacklist.flooding());
        int steps=0;
        while(blacklist.flooding()) {
            assertTrue(blacklist.floodStep(p->cells.getOrDefault(p,sample(AIR)).family(),3)<=3);steps++;
        }
        assertTrue(steps>1);
        for(int y=0;y<4;y++) {
            assertTrue(blacklist.isBlocked(root.add(0,y,0),499));
            assertEquals(500,blacklist.entry(root.add(0,y,0)).expiresAt());
        }
        assertTrue(blacklist.isBlocked(root.add(1,3,0),499));
        assertFalse(blacklist.isBlocked(root.add(2,4,1),100));
        assertFalse(blacklist.isBlocked(root.add(0,4,0),100));
        assertFalse(blacklist.isBlocked(other,100));
        assertEquals(other,scanner.tree(p->blacklist.isBlocked(p,499)).orElseThrow().root());
        assertEquals(root,scanner.tree(p->blacklist.isBlocked(p,500)).orElseThrow().root());
    }
    @Test void aPreviouslyCutRootStillBlocksIdentityAndFloodStartsFromSurvivingTrunk() {
        var cells=forest();cells.remove(root);var blacklist=new FailureBlacklist();
        IndependentAutonomy.blacklistTree(blacklist,root,List.of(root.add(0,1,0)),p->cells.getOrDefault(p,sample(AIR)),700);
        while(blacklist.flooding()) blacklist.floodStep(p->cells.getOrDefault(p,sample(AIR)).family(),4);
        assertTrue(blacklist.isBlocked(root,700));assertTrue(blacklist.isBlocked(root.add(1,3,0),700));
        assertFalse(blacklist.isBlocked(other,700));
    }
    @Test void blockedBranchAlsoExcludesAnOtherwiseUnblockedRoot() {
        var scanner=scan(forest());
        assertEquals(other,scanner.tree(p->p.equals(root.add(1,3,0))).orElseThrow().root());
    }
    @Test void treeApproachPermitsLeafClearanceAtStancesAndGatewayClearsLeavesWithoutCuttingTrunk() throws Exception {
        assertTrue(SurvivalWalk.approachClearance(false,true,4));
        assertFalse(SurvivalWalk.approachClearance(false,false,4));
        assertFalse(SurvivalWalk.approachClearance(false,true,Double.POSITIVE_INFINITY));
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=0;x<=4;x++) {
            cells.put(feet.add(x,-1,0),BlockSnapshot.Cell.SOLID);
            cells.put(feet.add(x,0,0),BlockSnapshot.Cell.AIR);
            cells.put(feet.add(x,1,0),BlockSnapshot.Cell.AIR);
        }
        var leaf=feet.add(1,1,0);var stanceLeaf=feet.add(3,0,0);var trunk=feet.add(4,0,0);
        cells.put(leaf,BlockSnapshot.Cell.soft(4));cells.put(stanceLeaf,BlockSnapshot.Cell.soft(4));
        cells.put(trunk,BlockSnapshot.Cell.SOLID);
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var snapshot=new BlockSnapshot(cells,70,72);
            var plan=gateway.submit(snapshot,new PathGateway.Request(feet,feet.add(3,0,0),512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());
            var cleared=plan.steps().stream().flatMap(s->s.clear().stream()).toList();
            assertTrue(cleared.contains(leaf));assertTrue(cleared.contains(stanceLeaf));assertFalse(cleared.contains(trunk));
            budget.begin(2);
            assertNull(PathGateway.edge(snapshot,feet.add(3,0,0),trunk,MovePrimitive.WALK,0));
            var blocked=gateway.submit(snapshot,new PathGateway.Request(feet,trunk,512,0),budget).get(5,TimeUnit.SECONDS);
            assertNotEquals(PathGateway.Status.FOUND,blocked.status());
            assertTrue(blocked.steps().stream().flatMap(s->s.clear().stream()).noneMatch(trunk::equals));
        }
    }
    @Test void liveFinishFloodSelectionAndLeafClearanceAreWiredTogether() throws Exception {
        InstructionRouteAssertions.calls("fabric/IndependentAutonomy","finishSkill","fabric/IndependentAutonomy","blacklistTree");
        InstructionRouteAssertions.calls("fabric/IndependentAutonomy","finishSkill","fabric/IndependentAutonomy","clearTree");
        var acquire=InstructionRouteAssertions.code("fabric/IndependentAutonomy","acquireGroundTree");
        var calls=acquire.stream().filter(i->i instanceof MethodInsnNode).map(i->((MethodInsnNode)i).name).toList();
        assertTrue(calls.indexOf("flooding")<calls.indexOf("step"));
        assertTrue(calls.indexOf("floodStep")<calls.indexOf("tree"));
        assertTrue(acquire.stream().anyMatch(i->i instanceof MethodInsnNode m && m.name.equals("tree") && m.desc.contains("Predicate")));
        InstructionRouteAssertions.calls("fabric/SurvivalWalk","segmentGoal","fabric/SurvivalWalk","approachClear");
        InstructionRouteAssertions.calls("fabric/SurvivalWalk","sample","fabric/SurvivalWalk","clearable");
        InstructionRouteAssertions.calls("fabric/SurvivalWalk","clear","fabric/SurvivalWalk","clearable");
        var fields=InstructionRouteAssertions.code("fabric/SurvivalWalk","soft").stream()
            .filter(i->i instanceof FieldInsnNode).map(i->((FieldInsnNode)i).name).toList();
        assertTrue(fields.contains("LEAVES"));assertTrue(fields.contains("PERSISTENT"));assertFalse(fields.contains("LOGS"));
        var rayClass=InstructionRouteAssertions.code("fabric/SurvivalWalk","segmentGoal").stream()
            .filter(i->i instanceof TypeInsnNode t && t.desc.startsWith("dev/societybots/fabric/SurvivalWalk$"))
            .map(i->((TypeInsnNode)i).desc.substring("dev/societybots/".length())).findFirst().orElseThrow();
        InstructionRouteAssertions.calls(rayClass,"getBlockShape","fabric/SurvivalWalk","clearable");
    }
}
