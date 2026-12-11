package dev.societybots.fabric;

import dev.societybots.core.HarvestPickupLedger;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.survival.TargetScanner.Kind.*;

/** Offline regression of production recognition, actual-stand goals, A*, receipts and dispatch.
 * These fixtures do not claim a Minecraft live acceptance run.
 */
class GroundTreeLiveRegressionTest {
    final CellPos stand=new CellPos(-40,71,-229),root=new CellPos(-40,71,-235);
    TargetScanner.Sample sample(TargetScanner.Kind kind) { return new TargetScanner.Sample(kind,kind.name(),true); }
    Map<CellPos,TargetScanner.Sample> naturalOak() {
        var world=new HashMap<CellPos,TargetScanner.Sample>();
        world.put(root.add(0,-1,0),sample(ROOT));
        for(int y=0;y<6;y++) world.put(root.add(0,y,0),sample(LOG));
        world.put(root.add(1,5,0),sample(NATURAL_LEAF));return world;
    }
    GroundTreeScanner scan(Map<CellPos,TargetScanner.Sample> world) {
        var scanner=new GroundTreeScanner();var budget=new TickBudget();int[] total={0};
        for(int tick=0;tick<100 && !scanner.done();tick++) {
            budget.begin(tick);int before=total[0];
            scanner.step(stand,p->{total[0]++;return world.getOrDefault(p,sample(AIR));},budget,48);
            assertTrue(total[0]-before<=48,"recognition shares the real per-tick scan budget");
        }
        assertTrue(scanner.done(),"local recognition must not become a 60s stationary scan");
        return scanner;
    }

    @Test void choosesDesignatedSoilRootInsteadOfCloserCrownJoinedThroughNaturalLeaves() {
        var world=naturalOak();var crown=stand.add(3,0,-3);
        world.put(crown,sample(LOG));world.put(crown.add(0,1,0),sample(LOG));
        // A leaf-connected forest can contain this floating crown; it is not a grounded trunk.
        for(int y=2;y<=5;y++) world.put(crown.add(0,y,0),sample(NATURAL_LEAF));
        for(int x=-40;x<=-37;x++) world.put(new CellPos(x,76,-232),sample(NATURAL_LEAF));
        for(int z=-234;z<=-232;z++) world.put(new CellPos(-40,76,z),sample(NATURAL_LEAF));
        var forest=new TargetScanner();var budget=new TickBudget();
        for(int tick=0;tick<160;tick++) {
            budget.begin(tick);forest.step(stand,p->world.getOrDefault(p,sample(AIR)),p->false,budget,48);
        }
        assertTrue(forest.naturalTree(crown),"reproduce the old leaf-component admission of the wrong crown");
        var tree=scan(world).tree().orElseThrow();
        assertEquals(root,tree.root());assertEquals(6,tree.logs().size());assertFalse(tree.logs().contains(crown));
    }

    @Test void persistentCrownAndRootlessNaturalCrownCannotAdmitWork() {
        var persistent=naturalOak();persistent.put(root.add(1,5,0),sample(PERSISTENT_LEAF));
        assertTrue(scan(persistent).tree().isEmpty());
        var floating=naturalOak();floating.remove(root.add(0,-1,0));
        assertTrue(scan(floating).tree().isEmpty());
    }

    @Test void completedLocalPassRanksRootsRatherThanReturningFirstRecognizedTree() {
        var world=naturalOak();var closer=stand.add(2,0,-2);
        world.put(closer.add(0,-1,0),sample(ROOT));world.put(closer,sample(LOG));
        world.put(closer.add(0,1,0),sample(LOG));world.put(closer.add(0,2,0),sample(NATURAL_LEAF));
        assertEquals(closer,scan(world).tree().orElseThrow().root());
    }

    @Test void exactVerifiedStandSurvivesNoRouteToCellCentersAndStillExpandsAStar() throws Exception {
        // The real actor has valid edge contact/ray; cell centers have no walkable route.
        var cells=Map.of(stand,BlockSnapshot.Cell.AIR,stand.add(0,1,0),BlockSnapshot.Cell.AIR);
        var alternatives=List.of(stand.add(1,0,0));var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var snapshot=new BlockSnapshot(cells,70,72);
            var failed=gateway.submit(snapshot,new PathGateway.Request(stand,alternatives.get(0),512,0),alternatives,budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FAIL,failed.status());
            var goals=SurvivalWalk.verifiedInteractionGoals(stand,alternatives,p->false,true);
            var held=gateway.submit(snapshot,new PathGateway.Request(stand,goals.get(0),512,0),goals,budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,held.status());assertTrue(held.expansions()>0);assertTrue(held.steps().isEmpty());
            assertEquals(alternatives,SurvivalWalk.verifiedInteractionGoals(stand,alternatives,p->false,false),"no live proof means no invented stand");
        }
    }

    @Test void roundedGroundContactDoesNotShiftSearchIntoSoilAndCanopyIsOutsideStand() {
        for(double y:new double[]{70.995,71,71.005,71.019}) {
            assertEquals(71,SurvivalWalk.groundHeight(y,true));
            var body=new Box(-39.8,y,-228.8,-39.2,y+1.8,-228.2);
            assertEquals(71,SurvivalWalk.groundContactBody(body).minY,1e-6);
        }
        assertEquals(70,SurvivalWalk.groundHeight(70.995,false));
        assertFalse(SurvivalWalk.groundStance(stand.add(0,10,0),stand));
    }

    @Test void admittedUpperTrunkCanUseGroundDirectlyBelowWithinEyeReach() {
        var upper=root.add(0,5,0);
        assertTrue(SurvivalWalk.interactionStances(root,upper,1.62).contains(root));
        assertEquals(SurvivalWalk.block(upper),IndependentAutonomy.treeTarget(List.of(SurvivalWalk.block(upper)),Set.of(),p->false,SurvivalWalk.block(stand)));
        assertNull(IndependentAutonomy.treeTarget(List.of(SurvivalWalk.block(root.add(0,6,0))),Set.of(),p->false,SurvivalWalk.block(stand)));
    }

    @Test void admittedNaturalTrunkRoutesAndCollectsThreeDistinctCutsWithThreeSuccesses() throws Exception {
        var tree=scan(naturalOak()).tree().orElseThrow();
        var remaining=new ArrayList<>(tree.logs().stream().map(SurvivalWalk::block).toList());
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();
        for(int x=-7;x<=7;x++) for(int z=-7;z<=7;z++) for(int y=-2;y<=7;y++)
            cells.put(stand.add(x,y,z),y<0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
        tree.logs().forEach(p->cells.put(p,BlockSnapshot.Cell.SOLID));
        var bot=UUID.randomUUID();var feet=stand;int now=0,expansions=0;
        var terminal=new ArrayList<SurvivalSkills.Result>();
        try(var gateway=new PathGateway()) {
            for(int call=0;call<3;call++) {
                var target=IndependentAutonomy.treeTarget(remaining,Set.of(),p->false,SurvivalWalk.block(feet));
                assertEquals(SurvivalWalk.block(root.add(0,call,0)),target);
                var snapshot=new BlockSnapshot(cells,70,72);var at=feet;
                var candidates=SurvivalWalk.interactionStances(feet,SurvivalWalk.cell(target),1.62).stream()
                    .filter(p->snapshot.cell(p).passable() && snapshot.cell(p.add(0,1,0)).passable() && SurvivalWalk.groundStance(p,stand))
                    .sorted(Comparator.comparingDouble(p->p.distanceSquared(at))).toList();
                var goals=SurvivalWalk.verifiedInteractionGoals(feet,candidates,snapshot::stand,false);
                var budget=new TickBudget();budget.begin(now);
                var plan=gateway.submit(snapshot,new PathGateway.Request(feet,goals.get(0),512,0),goals,budget).get(5,TimeUnit.SECONDS);
                assertEquals(PathGateway.Status.FOUND,plan.status());expansions+=plan.expansions();
                for(var step:plan.steps()) { feet=step.to();assertEquals(71,feet.y());assertTrue(SurvivalWalk.groundStance(feet,stand));now+=6; }
                now+=150;cells.put(SurvivalWalk.cell(target),BlockSnapshot.Cell.AIR);remaining.remove(target);
                var receipts=new HarvestPickupLedger<String>(bot,64,6000);var drop=UUID.randomUUID();var unrelated=UUID.randomUUID();
                receipts.track(drop,"oak_log",1,now);
                assertNull(receipts.pickup(bot,unrelated,64,0,now));
                assertEquals(Status.RUNNING,IndependentAutonomy.chopResult(1,0,false));
                var receipt=receipts.pickup(bot,drop,1,0,now+10);assertNotNull(receipt);
                terminal.add(new SurvivalSkills.Result(Skill.CHOP_TREE,IndependentAutonomy.chopResult(1,receipt.count(),false),"tree_log_collected",now+10));
                for(int rest=0;rest<=40;rest++)
                    assertFalse(IndependentAutonomy.campMayRelocate(!remaining.isEmpty(),now+10+rest,now+50),"camp must not steal the stand between successful chops");
                now+=50;
            }
        }
        assertEquals(3,terminal.stream().filter(r->r.status()==Status.SUCCESS && r.skill()==Skill.CHOP_TREE).count());
        assertTrue(expansions>0);assertTrue(now<1200);assertEquals(71,feet.y());
        assertFalse(IndependentAutonomy.campMayRelocate(false,now,now+40),"even a depleted tree retains the normal rest deadline");
        assertTrue(IndependentAutonomy.campMayRelocate(false,now+40,now+40));
    }

    List<String> calls(String owner,String method) throws Exception {
        var code=new ClassNode();try(var in=getClass().getResourceAsStream("/dev/societybots/"+owner+".class")) { assertNotNull(in);new ClassReader(in).accept(code,0); }
        return code.methods.stream().filter(m->m.name.equals(method)).flatMap(m->Arrays.stream(m.instructions.toArray()))
            .filter(i->i instanceof MethodInsnNode).map(i->((MethodInsnNode)i).name).toList();
    }
    @Test void liveDispatcherPrefersGroundChopBeforeCampAndBrainAndChecksPickupsBeforeMotorWait() throws Exception {
        var tick=calls("fabric/IndependentAutonomy","tick");
        assertTrue(tick.indexOf("preferLocalChop")<tick.indexOf("campStep"));
        assertTrue(tick.indexOf("preferLocalChop")<tick.indexOf("think"));
        assertTrue(tick.indexOf("campMayRelocate")<tick.indexOf("campStep"));
        var choose=calls("fabric/IndependentAutonomy","chooseResource");
        assertTrue(choose.indexOf("acquireGroundTree")<choose.indexOf("chooseEscape"));
        assertTrue(choose.indexOf("beginSkill")<choose.indexOf("acquireGroundTree"),"craft wood dependency runs as CHOP_TREE");
        var collect=calls("fabric/IndependentAutonomy","collect");
        assertTrue(collect.indexOf("removeIf")<collect.indexOf("tick"),"poll real items before returning MOVING");
        assertTrue(collect.indexOf("chopResult")<collect.indexOf("tick"));
        var failed=calls("fabric/IndependentAutonomy","treeWalkFailed");
        assertFalse(failed.contains("chooseEscape"));assertFalse(failed.contains("finishSkill"));
        assertTrue(calls("fabric/IndependentAutonomy","advance").contains("verifiedGround"));
        assertFalse(calls("fabric/IndependentAutonomy","advance").contains("standable"),"harvest uses actual contact, not floor(getY()) cell center");
        var scout=calls("fabric/IndependentAutonomy","prepareScout");
        assertTrue(scout.indexOf("groundStance")<scout.indexOf("toExactPoint"),"reject far endpoints before committing to a bounded ground route");
    }
}
