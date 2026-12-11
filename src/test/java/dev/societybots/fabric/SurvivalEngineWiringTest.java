package dev.societybots.fabric;

import java.util.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalEngineWiringTest {
    ClassNode code(String name) throws Exception {
        var c=new ClassNode();try(var in=getClass().getResourceAsStream("/dev/societybots/"+name+".class")) { assertNotNull(in);new ClassReader(in).accept(c,0); }return c;
    }
    List<MethodInsnNode> calls(ClassNode c,String name) {
        return c.methods.stream().filter(m->m.name.equals(name) || m.name.startsWith("lambda$"+name+"$"))
            .flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
    }
    void requires(String type,String method,String owner,String name) throws Exception {
        assertTrue(calls(code(type),method).stream().anyMatch(c->c.owner.endsWith("/"+owner) && c.name.equals(name)),type+"."+method+" -> "+owner+"."+name);
    }
    @Test void autonomousResourceAndScoutRoutesOnlyUseSnapshotGatewayWithLiveAuthorityAndFourCornerMotor() throws Exception {
        var autonomy=code("fabric/IndependentAutonomy");
        for(var m:autonomy.methods) for(var i:m.instructions) if(i instanceof MethodInsnNode call) assertFalse(call.owner.endsWith("/WorkWalk"));
        requires("fabric/IndependentAutonomy","chooseResource","TargetScanner","step");
        requires("fabric/IndependentAutonomy","chooseResource","IndependentAutonomy","cheapApproach");
        requires("fabric/IndependentAutonomy","acquireGroundTree","GroundTreeScanner","step");
        requires("survival/GroundTreeScanner","step","TickBudget","scan");
        requires("fabric/SurvivalWalk","capture","PathGateway","submit");
        requires("fabric/SurvivalWalk","capture","BlockSnapshot","<init>");
        requires("fabric/SurvivalWalk","tick","SurvivalWalk","liveFooting");
        requires("fabric/SurvivalWalk","tick","SurvivalWalk","sweptSupport");
        requires("fabric/SurvivalWalk","liveFooting","BlockSnapshot","supportedCorners");
        requires("fabric/SurvivalWalk","clear","SurvivalWalk","clearable");
        requires("fabric/SurvivalWalk","clearable","IndependentAutonomy","mayHarvest");
        requires("fabric/SurvivalWalk","clearable","SurvivalWalk","allowed");
        requires("fabric/SurvivalWalk","clearable","ServerWorld","canPlayerModifyAt");
        requires("fabric/SurvivalWalk","clear","ServerPlayerInteractionManager","tryBreakBlock");
        requires("fabric/SurvivalScaffolds","pillar","LandAuthority","mayPlacePublicRemains");
        requires("fabric/SurvivalWalk","tick","ScaffoldUp","tickTree");
        requires("fabric/IndependentAutonomy","workTick","ScaffoldTearDown","tickTree");
    }
    @Test void asyncCoreContainsNoMinecraftWorldOrClientDependencyAndQueueIsBounded() throws Exception {
        for(String name:List.of("PathGateway","BlockSnapshot","TargetScanner","GroundTreeScanner","PriorityScheduler","TaskNode","ResourceTask","CraftTask","FailureBlacklist")) {
            var c=code("survival/"+name);
            for(var m:c.methods) for(var i:m.instructions) {
                if(i instanceof MethodInsnNode call) assertFalse(call.owner.startsWith("net/minecraft/"),name+" -> "+call.owner);
                if(i instanceof TypeInsnNode type) assertFalse(type.desc.startsWith("net/minecraft/"));
            }
        }
        requires("survival/PathGateway","<init>","ArrayBlockingQueue","<init>");
        requires("survival/PathGateway","submit","CompletableFuture","supplyAsync");
        requires("survival/PathGateway","search","TickBudget","node");
    }
    @Test void survivalProbePublishesDrainedPathLoadPeak() throws Exception {
        requires("fabric/SurvivalRuntime","probe","PathGateway","drainPeakQueueDepth");
        for(String metric:List.of("drainPeakNodes","drainPeakScans","drainPeakActions"))
            requires("fabric/SurvivalRuntime","probe","TickBudget",metric);
        var probe=calls(code("fabric/SurvivalRuntime"),"probe");
        int nodes=-1,drain=-1;
        for(int i=0;i<probe.size();i++) {
            if(probe.get(i).owner.endsWith("/TickBudget") && probe.get(i).name.equals("drainPeakNodes")) nodes=i;
            if(probe.get(i).owner.endsWith("/PathGateway") && probe.get(i).name.equals("drainPeakQueueDepth")) drain=i;
        }
        assertFalse(probe.stream().anyMatch(c->c.owner.endsWith("/TickBudget") && List.of("nodes","scans","actions").contains(c.name)),
            "probe metrics must retain work performed between sampling ticks");
        assertTrue(nodes>=0 && drain>nodes,"read expansion tokens before consuming their worker's load peak");
    }
    @Test void transientCurrentFootingFailureCannotShortCircuitCaptureOrPendingPlan() throws Exception {
        // Check the real adapter's dispatch order without booting a Minecraft server.
        var tick=calls(code("fabric/SurvivalWalk"),"tick");
        int capture=-1,receive=-1,ground=-1,footing=-1,edge=-1,motor=-1,lastMotor=-1;
        for(int i=0;i<tick.size();i++) {
            var call=tick.get(i);
            if(call.owner.endsWith("/SurvivalWalk") && call.name.equals("capture")) capture=i;
            if(call.owner.equals("java/util/concurrent/CompletableFuture") && call.name.equals("getNow")) receive=i;
            if(call.name.equals("isOnGround")) ground=i;
            if(call.owner.endsWith("/SurvivalWalk") && call.name.equals("currentFooting") && footing<0) footing=i;
            if(call.owner.endsWith("/PathGateway$Step") && call.name.equals("to") && footing>=0 && edge<0) edge=i;
            if(call.owner.endsWith("/CarpetMotion") && call.name.equals("move")) { if(motor<0) motor=i;lastMotor=i; }
        }
        assertTrue(capture>=0 && receive>=0);
        assertTrue(ground>capture && ground>receive,
            "current support must not reject snapshot capture, a pending future, or its completed plan");
        assertTrue(footing>ground && motor>footing && edge>footing && lastMotor>edge,
            "grounded contact precedes both same-cell centering and normal plan-step movement");
        requires("fabric/SurvivalWalk","capture","PathGateway","submit");
    }
    @Test void staleTreeWalkUsesAlternativesAndLiveHarvestChecksInsteadOfImmediatelyFailingSkill() throws Exception {
        requires("fabric/IndependentAutonomy","advance","IndependentAutonomy","treeWalkFailed");
        requires("fabric/IndependentAutonomy","continueTree","IndependentAutonomy","treeTarget");
        var failed=calls(code("fabric/IndependentAutonomy"),"treeWalkFailed");
        assertTrue(failed.stream().anyMatch(c->c.name.equals("add")));
        assertTrue(failed.stream().anyMatch(c->c.name.equals("stop")));
        assertFalse(failed.stream().anyMatch(c->List.of("finishSkill","blacklist","failed").contains(c.name)),
            "a single blocked approach must preserve the skill and the other surveyed logs");
        var advance=calls(code("fabric/IndependentAutonomy"),"advance");
        for(String gate:List.of("safeWalk","reachable","canPlayerModifyAt","ownedOrUntouched","harvestMatches","tryBreakBlock"))
            assertTrue(advance.stream().anyMatch(c->c.name.equals(gate)),gate);
    }
    @Test void case1AdapterUsesMultiGoalGatewayAndGroundResourceScoutAdmission() throws Exception {
        var walk=code("fabric/SurvivalWalk");
        for(String method:List.of("capture","tick"))
            assertTrue(calls(walk,method).stream().anyMatch(c->c.owner.endsWith("/PathGateway") && c.name.equals("submit")
                && c.desc.contains("Ljava/util/Collection;")),method+" must pass the actual alternative goals to A*");
        requires("fabric/IndependentAutonomy","cheapApproach","SurvivalWalk","interactionStances");
        requires("fabric/IndependentAutonomy","chooseScout","IndependentAutonomy","groundResourceScout");
    }
    @Test void strictChopUsesReceiptsBeforePlanningAndKeepsGroundLimitsThroughPickup() throws Exception {
        var autonomy=code("fabric/IndependentAutonomy");
        var tick=calls(autonomy,"workTick");
        int receipt=-1,plan=-1,advance=-1;
        for(int i=0;i<tick.size();i++) {
            if(tick.get(i).name.equals("chopResult")) receipt=i;
            if(tick.get(i).name.equals("plan")) plan=i;
            if(tick.get(i).name.equals("advance")) advance=i;
        }
        assertTrue(receipt>=0 && receipt<plan && receipt<advance,"confirmed pickup must finish before another route or cut");
        requires("fabric/IndependentAutonomy","neededResource","IndependentAutonomy","needsToolDependency");
        requires("fabric/IndependentAutonomy","advance","HarvestPickupLedger","track");
        requires("fabric/IndependentAutonomy","pickedUp","HarvestPickupLedger","pickup");
        requires("fabric/IndependentAutonomy","mergedDrops","HarvestPickupLedger","merge");
        requires("fabric/IndependentAutonomy","continueTree","SurvivalWalk","grounded");
        requires("fabric/IndependentAutonomy","collect","SurvivalWalk","toGroundPickup");
        requires("fabric/SurvivalWalk","capture","SurvivalWalk","pillars");
        requires("fabric/SurvivalWalk","supportSurfaces","SurvivalWalk","treeSupport");
        assertTrue(calls(code("fabric/SurvivalWalk"),"capture").stream()
            .anyMatch(c->c.owner.endsWith("/BlockSnapshot") && c.name.equals("<init>") && c.desc.equals("(Ljava/util/Map;II)V")));
    }
    @Test void distantTreeAndResourceJobsTickTheirRouteBeforeHarvestReachCheck() throws Exception {
        for(String method:List.of("chooseResource","continueTree")) {
            requires("fabric/IndependentAutonomy",method,"SurvivalWalk","toInteraction");
            requires("fabric/IndependentAutonomy",method,"IndependentAutonomy$Job","<init>");
        }
        requires("fabric/IndependentAutonomy","chooseResource","IndependentAutonomy","continueTree");
        requires("fabric/IndependentAutonomy","workTick","IndependentAutonomy","advance");
        var advance=calls(code("fabric/IndependentAutonomy"),"advance");
        int walk=-1,reach=-1;
        for(int i=0;i<advance.size();i++) {
            var call=advance.get(i);
            if(call.owner.endsWith("/SurvivalWalk") && call.name.equals("tick")) walk=i;
            if(call.owner.endsWith("/SurvivalWalk") && call.name.equals("reachable")) reach=i;
        }
        assertTrue(walk>=0 && reach>walk,"distant jobs must advance the route before requiring harvest reach");
    }
    @Test void householdFreeCivilianPurchaseAuthorizesDistinctGrantAndChecksDurableReceiptBeforePosting() throws Exception {
        requires("militia/LightUnitEconomy","commit","HouseholdBank","authorizeLightPurchase");
        requires("militia/LightUnitEconomy","settle","HouseholdBank","lightPurchaseReceipt");
        requires("militia/LightUnitEconomy","settle","HouseholdBank","lightPurchase");
        requires("fabric/HouseholdBank","lightPurchase","HouseholdPurchase","settle");
        requires("fabric/HouseholdBank","authorizeLightPurchase","HouseholdPurchase$Request","mandate");
        var economy=code("militia/LightUnitEconomy");
        var settlement=calls(economy,"settle");
        int receipt=-1,post=-1;
        for(int i=0;i<settlement.size();i++) { if(settlement.get(i).name.equals("lightPurchaseReceipt")) receipt=i;if(settlement.get(i).name.equals("lightPurchase")) post=i; }
        assertTrue(receipt>=0 && post>receipt);
    }
}
