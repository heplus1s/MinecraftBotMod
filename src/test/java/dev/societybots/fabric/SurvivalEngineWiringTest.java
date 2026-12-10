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
        requires("fabric/IndependentAutonomy","prepareTree","TickBudget","scan");
        requires("fabric/SurvivalWalk","capture","PathGateway","submit");
        requires("fabric/SurvivalWalk","capture","BlockSnapshot","<init>");
        requires("fabric/SurvivalWalk","tick","SurvivalWalk","liveFooting");
        requires("fabric/SurvivalWalk","tick","SurvivalWalk","sweptSupport");
        requires("fabric/SurvivalWalk","liveFooting","BlockSnapshot","supportedCorners");
        requires("fabric/SurvivalWalk","clear","IndependentAutonomy","mayHarvest");
        requires("fabric/SurvivalWalk","clear","ServerPlayerInteractionManager","tryBreakBlock");
        requires("fabric/SurvivalScaffolds","pillar","LandAuthority","mayPlacePublicRemains");
        requires("fabric/SurvivalWalk","tick","ScaffoldUp","tickTree");
        requires("fabric/IndependentAutonomy","workTick","ScaffoldTearDown","tickTree");
    }
    @Test void asyncCoreContainsNoMinecraftWorldOrClientDependencyAndQueueIsBounded() throws Exception {
        for(String name:List.of("PathGateway","BlockSnapshot","TargetScanner","PriorityScheduler","TaskNode","ResourceTask","CraftTask","FailureBlacklist")) {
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
