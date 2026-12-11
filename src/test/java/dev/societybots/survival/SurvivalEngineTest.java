package dev.societybots.survival;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalEngineTest {
    final CellPos zero=new CellPos(0,1,0);
    @Test void ttlCountsExpireAndFloodCoversWholeSixConnectedTreeNotNeighborOrLeafBuild() {
        var b=new FailureBlacklist(2,400);var tree=new HashMap<CellPos,String>();
        for(int y=1;y<12;y++) tree.put(new CellPos(0,y,0),"log");
        tree.put(new CellPos(1,10,0),"log");tree.put(new CellPos(1,11,1),"log");tree.put(new CellPos(0,12,0),"leaf");
        b.reportFail(zero,FailureBlacklist.Reason.PATH_FAIL,10);
        assertFalse(b.isBlocked(zero,10));
        b.beginFlood(zero,"log",20);
        int steps=0;while(b.flooding()) { assertTrue(b.floodStep(tree::get,3)<=3);steps++; }
        assertTrue(steps>1);assertTrue(b.isBlocked(zero,20));
        assertEquals(1,b.entry(new CellPos(0,11,0)).fails());
        b.beginFlood(zero,"log",30);while(b.flooding()) b.floodStep(tree::get,4);
        assertTrue(b.isBlocked(new CellPos(1,10,0),30));
        assertFalse(b.isBlocked(new CellPos(1,11,1),30));assertNull(b.entry(new CellPos(0,12,0)));
        assertEquals(430,b.entry(zero).expiresAt());assertTrue(b.isBlocked(zero,429));
        assertFalse(b.isBlocked(zero,430));b.clearExpired(430);assertNull(b.entry(new CellPos(0,11,0)));
    }
    @Test void betterToolResetAndEscapeEscalationAreDeterministic() {
        var b=new FailureBlacklist();b.reportFail(zero,FailureBlacklist.Reason.UNSAFE,0);b.resetForBetterTool(zero);assertFalse(b.isBlocked(zero,1));
        var e=new EscapeController();assertEquals(EscapeController.Phase.WORK,e.phase(0));
        for(var phase:List.of(EscapeController.Phase.WANDER_SHORT,EscapeController.Phase.WANDER_EXTEND,EscapeController.Phase.ABANDON_REGION,EscapeController.Phase.COOLDOWN)) { e.failed(10);assertEquals(phase,e.phase(10)); }
        assertEquals(EscapeController.Phase.COOLDOWN,e.phase(409));assertEquals(EscapeController.Phase.WORK,e.phase(410));e.failed(411);e.progress();assertEquals(EscapeController.Phase.WORK,e.phase(412));
    }
    @Test void exactProgressWindowsAndResumePause() {
        var p=new ProgressWatch();p.resume(0,0,0,0);assertFalse(p.stalled(119,0,0,0,false,0));assertTrue(p.stalled(120,0,0,0,false,0));
        p.resume(500,0,0,0);assertFalse(p.stalled(505,0,0,0,true,.1));assertFalse(p.stalled(514,0,0,0,true,.1));assertTrue(p.stalled(515,0,0,0,true,.1));
        p.resume(1000,0,0,0);assertFalse(p.stalled(1001,0,0,0,true,0));assertFalse(p.stalled(1100,.2,0,0,false,0));
    }
    @Test void firstCutAfterRestAndApproachGetsItsOwnDigWindow() {
        var p=new ProgressWatch();p.resume(0,0,71,0);
        // A job can spend REST plus an async approach without calling the harvest watcher.
        assertFalse(p.stalled(90,3,71,0,true,0),"arrival must not inherit an expired digging clock");
        assertFalse(p.stalled(99,3,71,0,true,0));
        assertTrue(p.stalled(100,3,71,0,true,0),"a genuinely stalled first cut remains bounded");
    }
    @Test void handChoppingCanAccumulateProgressAfterLongApproachAndResume() {
        var p=new ProgressWatch();p.resume(0,0,71,0);
        for(int tick=80;tick<200;tick++) assertFalse(p.stalled(tick,3,71,0,true,(tick-80)/150d));
        p.resume(500,3,71,0);
        assertFalse(p.stalled(550,3,71,0,true,0));
        assertFalse(p.stalled(551,3,71,0,true,.01));
        assertTrue(p.stalled(561,3,71,0,true,.01));
    }
    Map<CellPos,BlockSnapshot.Cell> room() {
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-2;x<=3;x++) for(int z=-2;z<=2;z++) for(int y=0;y<5;y++) cells.put(new CellPos(x,y,z),y==0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        return cells;
    }
    @Test void allFourPrimitivesAndClearingCostsRequireFootingAndHeadroom() {
        var cells=room();var flat=new BlockSnapshot(cells);
        var walk=PathGateway.edge(flat,zero,zero.add(1,0,0),MovePrimitive.WALK,0);assertNotNull(walk);
        cells.put(zero.add(1,0,0),BlockSnapshot.Cell.soft(10));
        var soft=PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(1,0,0),MovePrimitive.WALK,0);
        assertEquals(walk.cost()+15,soft.cost(),.0001);assertEquals(1,soft.clear().size());
        cells=room();cells.put(zero.add(1,0,0),BlockSnapshot.Cell.SOLID);
        assertNotNull(PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(1,1,0),MovePrimitive.ASCEND,0));
        assertNotNull(PathGateway.edge(new BlockSnapshot(cells),zero.add(1,1,0),zero,MovePrimitive.DESCEND,0));
        cells.put(zero.add(0,2,0),BlockSnapshot.Cell.SOLID);
        assertNull(PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(1,1,0),MovePrimitive.ASCEND,0));
        cells=room();assertNotNull(PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(0,1,0),MovePrimitive.PILLAR,1));
        assertNull(PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(0,1,0),MovePrimitive.PILLAR,0));
        cells.remove(zero.add(1,-1,0));assertNull(PathGateway.edge(new BlockSnapshot(cells),zero,zero.add(1,0,0),MovePrimitive.WALK,0));
        for(var primitive:MovePrimitive.values()) assertTrue(Double.isFinite(PathGateway.baseCost(primitive)) && PathGateway.baseCost(primitive)>0);
    }
    @Test void aabbUsesHalfPointThreeAndAtLeastThreeCornersIncludingFractionalCliffPosition() {
        var cells=room();var s=new BlockSnapshot(cells);assertTrue(s.footing(.5,1,.5));
        cells.remove(new CellPos(1,0,0));cells.remove(new CellPos(1,0,1));
        var cliff=new BlockSnapshot(cells);assertFalse(cliff.footing(.99,1,.5)); // Exactly two corners supported.
        cells=room();cells.remove(new CellPos(1,0,1));var corner=new BlockSnapshot(cells);
        assertTrue(corner.footing(.99,1,.99)); // Exactly three, even though the center alone says nothing.
        assertEquals(3,BlockSnapshot.supportedCorners(.99,.99,(x,z)->!(x>=1 && z>=1)));
        cells.remove(new CellPos(0,0,1));assertFalse(new BlockSnapshot(cells).footing(.99,1,.99));
    }
    @Test void asyncAStarUsesCopiedSnapshotAndSharedNodeLimit() throws Exception {
        var input=room();var snapshot=new BlockSnapshot(input);input.clear();
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(snapshot,new PathGateway.Request(zero,zero.add(3,0,0),512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());assertEquals(3,plan.steps().size());assertTrue(plan.expansions()<=512);
        }
        budget.begin(2);var limited=PathGateway.search(snapshot,new PathGateway.Request(zero,zero.add(3,0,0),1,0),budget);
        assertEquals(PathGateway.Status.BUDGET_EXHAUSTED,limited.status());assertEquals(1,limited.expansions());
        budget.begin(3);for(int n=0;n<TickBudget.NODES;n++) assertTrue(budget.node());assertFalse(budget.node());
        assertEquals(0,PathGateway.search(snapshot,new PathGateway.Request(zero,zero.add(3,0,0),512,0),budget).expansions());
        for(int n=0;n<TickBudget.ACTIONS;n++) assertTrue(budget.action());assertFalse(budget.action());budget.begin(4);assertTrue(budget.action());
        var actor=UUID.randomUUID();assertTrue(budget.action(actor));assertFalse(budget.action(actor));budget.begin(5);assertTrue(budget.action(actor));
    }
    @Test void distantInteractionApproachSubmitsAndSpendsRealExpansionTokens() throws Exception {
        var start=new CellPos(-40,71,-229);
        var target=start.add(0,0,-7);var stance=target.add(0,0,1);
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        // Same 15 x 15 x 9 capture window as SurvivalWalk, with a solid resource seven blocks away.
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) for(int y=-3;y<=5;y++)
            cells.put(start.add(x,y,z),y<0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        cells.put(target,BlockSnapshot.Cell.SOLID);
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(new BlockSnapshot(cells),new PathGateway.Request(start,stance,512,0),budget)
                .get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());assertEquals(6,plan.steps().size());
            assertEquals(stance,plan.steps().get(5).to());
            assertTrue(plan.expansions()>0 && plan.expansions()<=512);
            assertEquals(plan.expansions(),budget.nodes(),"the SB_SURVIVAL node counter must receive actual work");
        }
    }
    static class State { boolean safety,flee,food;List<String> events=new ArrayList<>(); }
    TaskNode<State> task(String name,TaskNode<State> child) {
        return new TaskNode<>() {
            protected boolean isDone(State s) { return false; }
            protected TaskNode<State> onTick(State s) { s.events.add(name+" tick");return child; }
            protected void onSuspend(State s) { s.events.add(name+" suspend"); }
            protected void onResume(State s) { s.events.add(name+" resume"); }
        };
    }
    @Test void safetyFleeFoodPreemptWorkAndResumeTheExactRecursiveChild() {
        var state=new State();var child=task("child",null);var work=task("work",child);
        var scheduler=new PriorityScheduler<>(List.of(
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.WORK,s->true,work),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.FOOD,s->s.food,task("food",null)),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.FLEE,s->s.flee,task("flee",null)),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.SAFETY,s->s.safety,task("safety",null))));
        scheduler.tick(state);state.food=state.flee=state.safety=true;scheduler.tick(state);
        assertEquals(PriorityScheduler.Chain.SAFETY,scheduler.current());assertTrue(state.events.contains("child suspend"));assertTrue(state.events.contains("work suspend"));
        state.safety=false;scheduler.tick(state);assertEquals(PriorityScheduler.Chain.FLEE,scheduler.current());
        state.flee=false;scheduler.tick(state);assertEquals(PriorityScheduler.Chain.FOOD,scheduler.current());
        state.food=false;scheduler.tick(state);assertEquals(PriorityScheduler.Chain.WORK,scheduler.current());assertSame(child,work.child());
        assertTrue(state.events.indexOf("child resume")>state.events.indexOf("child suspend"));
    }
    @Test void missingPickRecursivelyFillsWoodPlanksSticksAndTableThenResumes() {
        Map<String,Integer> bag=new HashMap<>();boolean[] table={false};List<String> actions=new ArrayList<>();
        var context=new ResourceTask.Context() {
            public int count(String s) { return bag.getOrDefault(s,0); }
            public boolean gather(String s) { bag.merge(s,1,Integer::sum);actions.add("gather "+s);return true; }
            public boolean hasTable() { return table[0]; }
            public boolean placeTable() { assertTrue(count("crafting_table")>0);bag.merge("crafting_table",-1,Integer::sum);table[0]=true;return true; }
            public boolean craft(String s) {
                var r=CraftTask.recipe(s);r.inputs().forEach((item,n)->{ assertTrue(count(item)>=n);bag.merge(item,-n,Integer::sum); });
                assertTrue(!r.table() || table[0]);bag.merge(s,r.output(),Integer::sum);actions.add("craft "+s);return true;
            }
        };
        var task=new ResourceTask("stone_pickaxe",1);for(int i=0;i<200 && !task.tickTree(context);i++) {}
        assertEquals(1,context.count("stone_pickaxe"));assertTrue(table[0]);assertTrue(actions.indexOf("craft wooden_pickaxe")<actions.indexOf("gather cobblestone"));
        assertTrue(actions.contains("gather log"));
    }
    @Test void scaffoldTasksTrackHeightAndReverseDebt() {
        int[] height={1};var debt=new ArrayDeque<Integer>();var removed=new ArrayList<Integer>();
        var context=new ScaffoldUp.Context() {
            public int height() { return height[0]; }
            public boolean hasDebt() { return !debt.isEmpty(); }
            public boolean pillar() { debt.addLast(height[0]++);return true; }
            public boolean tearLast() { removed.add(debt.removeLast());height[0]--;return true; }
        };
        var up=new ScaffoldUp(4);for(int i=0;i<8 && !up.tickTree(context);i++) {}assertEquals(4,height[0]);
        var down=new ScaffoldTearDown();for(int i=0;i<8 && !down.tickTree(context);i++) {}assertEquals(List.of(3,2,1),removed);
    }
    @Test void progressiveScannerRecognizesNaturalConnectivityRejectsPersistentAndIgnoresOldAnchor() {
        var scanner=new TargetScanner();var at=new CellPos(100,64,100);var budget=new TickBudget();
        Map<CellPos,TargetScanner.Sample> world=new HashMap<>();
        var natural=at.add(10,0,0);var artificial=at.add(-2,0,0);
        for(var p:List.of(natural,artificial)) {
            world.put(p.add(0,-1,0),new TargetScanner.Sample(TargetScanner.Kind.ROOT,"dirt",true));
            for(int y=0;y<3;y++) world.put(p.add(0,y,0),new TargetScanner.Sample(TargetScanner.Kind.LOG,"log",true));
        }
        world.put(natural.add(0,3,0),new TargetScanner.Sample(TargetScanner.Kind.NATURAL_LEAF,"leaf",true));
        world.put(artificial.add(0,3,0),new TargetScanner.Sample(TargetScanner.Kind.PERSISTENT_LEAF,"leaf",true));
        world.put(at.add(15,0,0),new TargetScanner.Sample(TargetScanner.Kind.ORE,"iron",true));
        world.put(at.add(0,0,12),new TargetScanner.Sample(TargetScanner.Kind.FARMLAND,"farm",true));
        boolean found=false,ore=false,farm=false;int previous=8;Set<Integer> rings=new HashSet<>();
        for(int tick=0;tick<10000 && !scanner.done();tick++) {
            budget.begin(tick);var targets=scanner.step(at,p->world.getOrDefault(p,new TargetScanner.Sample(TargetScanner.Kind.AIR,"air",true)),p->false,budget,48);
            assertTrue(budget.scans()<=48);assertTrue(scanner.radius()>=previous);previous=scanner.radius();rings.add(previous);
            for(var t:targets) { assertFalse(t.pos().equals(artificial));found|=t.pos().equals(natural);ore|=t.kind()==TargetScanner.Kind.ORE;farm|=t.kind()==TargetScanner.Kind.FARMLAND; }
        }
        assertEquals(Set.of(8,16,32,64),rings);assertTrue(found);assertTrue(ore);assertTrue(farm);assertTrue(scanner.done());assertFalse(scanner.naturalTree(artificial));
    }
}
