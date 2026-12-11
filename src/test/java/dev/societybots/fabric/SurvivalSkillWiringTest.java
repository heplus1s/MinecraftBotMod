package dev.societybots.fabric;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Verify live adapter gates offline; world movement and companion settlement still need E-disk QA. */
class SurvivalSkillWiringTest {
    private List<MethodInsnNode> calls(String type,String method) throws Exception {
        var cls=new ClassNode();
        try (var input=getClass().getResourceAsStream("/dev/societybots/"+type+".class")) {
            assertNotNull(input); new ClassReader(input).accept(cls,0);
        }
        return cls.methods.stream().filter(m -> m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m -> Arrays.stream(m.instructions.toArray()))
                .filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i).toList();
    }
    private void requires(String type,String method,String... names) throws Exception {
        var invoked=calls(type,method).stream().map(c -> c.name).toList();
        for (String name:names) assertTrue(invoked.contains(name),method+" -> "+name);
    }
    @Test void shopUsesCounterHeightLoadedGeometryAndExistingWalkingWithoutVisitorHeightLock() throws Exception {
        requires("fabric/WorldCounters","nearbyShopStand","rememberShops","recalled","registered","approaches",
                "standable","loadedBetween","raycast","toExactPoint","restrict");
        var calls=calls("fabric/WorldCounters","nearbyShopStand");
        assertFalse(calls.stream().anyMatch(c -> c.name.equals("getBlockY") && c.owner.endsWith("/ServerPlayerEntity")));
        assertFalse(calls.stream().anyMatch(c -> List.of("teleport","requestTeleport","setPosition","getChunk").contains(c.name)));
        requires("fabric/WorldCounters","rememberShops","withinRange","registered","observe","loaded");
        requires("fabric/IndependentAutonomy","tick","observeShops");
    }
    @Test void playerOrdersGateRequestsAndAutonomousTicks() throws Exception {
        requires("fabric/IndependentAutonomy","requestSkill","isOnThread","eligible","explicitOrder","preempted");
        requires("fabric/IndependentAutonomy","preempted","explicitOrder");
        var explicit=calls("fabric/IndependentAutonomy","explicitOrder");
        for (String type:List.of("WorkAssignments","LiveWork","ConstructionWork","MilitaryWork","ProfessionActions"))
            assertTrue(explicit.stream().anyMatch(c -> c.owner.endsWith("/"+type) && c.name.equals("busy")),type);
    }
    @Test void survivalBrainUsesAsyncLocalTransportAndTheExistingSkillGate() throws Exception {
        requires("fabric/IndependentAutonomy","think","ready","lastSkillResult","snapshot","begin",
                "requestSurvivalDecision","ordinaryStamp");
        requires("fabric/IndependentAutonomy","pollDecision","isDone","poll","current","getPlayer","ordinaryStamp","eligible","preempted");
        requires("fabric/IndependentAutonomy","tick","pollDecision");
        requires("fabric/IndependentAutonomy","applyDecision","requestSkill");
        requires("fabric/SocietyBotsMod","requestSurvivalDecision","submit","call","content");
        requires("fabric/SocietyBotsMod","call","sendAsync","timeout","orTimeout");
        for (String method:List.of("think","requestSurvivalDecision")) {
            String type=method.equals("think")?"fabric/IndependentAutonomy":"fabric/SocietyBotsMod";
            assertFalse(calls(type,method).stream().anyMatch(c -> List.of("join","get","send","sleep").contains(c.name)));
        }
    }
    @Test void acceptedExplicitEntryPointsInvalidateSurvivalBeforeExecution() throws Exception {
        for (String type:List.of("WorkAssignments", "ConstructionWork", "MilitaryWork", "ProfessionActions",
                "BlueprintProjects", "QuickWarOrders", "ChatOrderIntake", "LiveWork")) {
            // Lambdas may move as the work adapters evolve; inspect every overload/lambda in this class.
            var cls=new ClassNode();
            try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/"+type+".class")) {
                assertNotNull(input); new ClassReader(input).accept(cls,0);
            }
            assertTrue(cls.methods.stream().flatMap(m -> Arrays.stream(m.instructions.toArray()))
                    .filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i)
                    .anyMatch(c -> c.owner.endsWith("/IndependentAutonomy") && c.name.equals("playerOrder")),type);
        }
        requires("fabric/IndependentAutonomy","playerOrder","interrupt","cancelSurvivalDecision","finishSkill");
        requires("fabric/IndependentAutonomy","explicitOrder","pendingOrder","hasOrder","pendingChatOrder");
    }
    @Test void treeAndStairActionsRetainLiveSafetyAndVanillaConsumption() throws Exception {
        requires("fabric/IndependentAutonomy","prepareTree","loaded","ownedOrUntouched");
        requires("fabric/IndependentAutonomy","continueTree","toInteraction","restrict");
        requires("fabric/IndependentAutonomy","safeExcavation","ownedOrUntouched","mayPlacePublicRemains",
                "noForeignConstructionInBand","loaded","getFluidState","hasBlockEntity");
        requires("fabric/IndependentAutonomy","chooseStair","safeExcavation","toExactPoint","getFluidState");
        requires("fabric/IndependentAutonomy","ensureTable","knownBench","toInteraction","stage0Place");
        requires("fabric/IndependentAutonomy","knownBench","loaded","ownedOrUntouched");
        requires("fabric/IndependentAutonomy","advance","calcBlockBreakingDelta","harvestMatches","tryBreakBlock");
        requires("fabric/IndependentAutonomy","smelt","getFirstMatch","transferOne","insertStack","removeStack");
        requires("fabric/IndependentAutonomy","transferOne","split");
        requires("fabric/CraftProfessions","stage0Place","rememberConstruction","decrement");
        requires("fabric/VillageSettlements","noForeignConstructionInBand","getWorldChunk","terrainSurvey");
    }
    @Test void careerUsesExistingLandHouseBankBuyoutAndQualifiedNobilityPaths() throws Exception {
        requires("fabric/IndependentAutonomy","plan","advanceCareerHome","purchaseForCareer","advanceCareer");
        requires("fabric/VillageSettlements","advanceCareerHome","buildFormalHome");
        requires("militia/LightUnitEconomy","purchaseForCareer","mayRecruit","beginBotPurchase");
        requires("militia/LightUnitEconomy","beginBotPurchase","settle");
        requires("fabric/LiveNobility","advanceCareer","qualification","apply");
        for (String type:List.of("fabric/IndependentAutonomy","militia/LightUnitEconomy"))
            assertFalse(calls(type,type.startsWith("fabric")?"plan":"purchaseForCareer").stream()
                    .anyMatch(c -> c.name.toLowerCase(Locale.ROOT).contains("spawn")));
    }
}
