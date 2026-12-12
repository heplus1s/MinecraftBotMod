package dev.societybots.fabric;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline adapter contracts; live terrain and paid companion integration remain in Case 1–5. */
class ResidentCampWiringTest {
    private ClassNode read(String type) throws Exception {
        var cls = new ClassNode();
        try (var in = getClass().getResourceAsStream("/dev/societybots/fabric/"+type+".class")) {
            assertNotNull(in); new ClassReader(in).accept(cls,0);
        }
        return cls;
    }
    private List<MethodInsnNode> calls(String type, String method) throws Exception {
        return read(type).methods.stream().filter(m -> method == null || m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m -> Arrays.stream(m.instructions.toArray())).filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i).toList();
    }
    private void requires(String type,String method,String... names) throws Exception {
        var namesCalled = new HashSet<>(calls(type,method).stream().map(c -> c.name).toList());
        // Method references such as stack::decrement are invokedynamic bootstrap handles.
        read(type).methods.stream().filter(m -> m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m -> Arrays.stream(m.instructions.toArray())).filter(i -> i instanceof InvokeDynamicInsnNode)
                .map(i -> (InvokeDynamicInsnNode)i).flatMap(i -> Arrays.stream(i.bsmArgs))
                .filter(i -> i instanceof Handle).map(i -> ((Handle)i).getName()).forEach(namesCalled::add);
        for (String name : names) assertTrue(namesCalled.contains(name),type+"."+method+" -> "+name);
    }
    @Test void searchUsesLoadedTerrainClaimsVillagesConstructionAndReservations() throws Exception {
        requires("ResidentCamp","observe","areaLoaded","legalArea","getWorldChunk","sampleHeightmap","select","safeStart","put");
        requires("ResidentCamp","legalArea","areaLoaded","getWorldChunk","villagesIn","noForeignConstructionInBand",
                "mayPlacePublicRemains","mayTraverse","canPlayerModifyAt","reserved","constructionClear","occupied","standable","legal");
        requires("ResidentCamp","areaLoaded","loaded");
        requires("ResidentCamp","safeHome","base","equals","safeStart");
        requires("ChatOrderIntake","defaultStart","safeHome","safeStart");
    }
    @Test void persistenceAndRevalidationNeverForceChunksOrTeleport() throws Exception {
        for (String type : List.of("ResidentHomeBases","ResidentCamp")) {
            assertFalse(calls(type,null).stream().anyMatch(c -> Set.of("getChunk","getWorldChunk","setChunkForced","addTicket","teleport","requestTeleport","setPosition").contains(c.name)
                    && !(type.equals("ResidentCamp") && c.name.equals("getWorldChunk"))));
        }
        requires("ResidentHomeBases","get","getOverworld","getPersistentStateManager","getOrCreate");
        assertFalse(calls("ResidentHomeBases","read").stream().anyMatch(c -> c.owner.contains("/world/") || c.name.contains("Chunk")));
    }
    @Test void realPlacementSeedsHoeAndBucketUsePhysicalInventoryAndWitnesses() throws Exception {
        requires("ResidentCamp","placeOrCraft","getStack","getCount","hasNbt","place","decrement","markDirty");
        requires("ResidentCamp","placeCells","permitted","isAir","getOtherEntities","isWithinDistance","setBlockState","rememberConstruction","updateNeighbors");
        requires("ResidentCamp","farmStep","slot","permitted","getFluidState","setBlockState","damage","place","decrement","rememberConstruction");
        requires("ResidentCamp","waterStep","ultrawarm","ownPlanks","permitted","placeFluid","setStack","rememberConstruction");
        requires("ResidentCamp","craft","craft","stage0Craft");
        requires("IndependentAutonomy","craft","getRecipeManager","matches","getRemainder","removeStack","markDirty");
    }
    @Test void explicitOrdersGateBuildingAndPaidCareerCannotSkipCamp() throws Exception {
        requires("ResidentCamp","advance","homeWorkAllowed","legalArea","stations","advance","stationStep","farmStep");
        requires("IndependentAutonomy","homeWorkAllowed","eligible","explicitOrder","preempted","isCreative");
        requires("IndependentAutonomy","tick","observe","campStep","preempted");
        requires("IndependentAutonomy","campStep","advance","toExactPoint","restrict");
        requires("VillageSettlements","buildFormalHome","homeWorkAllowed","readyForPaidHome","personalResidence");
        requires("VillageSettlements","personalResidence","acquireResidence","residenceApproved");
        requires("ResidentCamp","readyForPaidHome","paidResidenceApproved","legalArea","stations","farmAndShelter");
        requires("ResidentCamp","paidResidenceApproved","pendingResidenceCenter","residenceApproved");
    }
    @Test void mutableOwnCampStatesStayRecognizableAcrossRestart() throws Exception {
        requires("VillageSettlements","witnessState","contains","with","getDefaultState");
        requires("VillageSettlements","terrainSurvey","witnessState");
        requires("VillageSettlements","constructionClear","witnessState");
        requires("VillageSettlements","witnessedConstruction","available","getBlockState","witnessState");
        requires("VillageSettlements","writeNbt","fromBlockState");
        requires("VillageSettlements","read","toBlockState");
    }
    @Test void lordResidenceUsesCurrentLandTitleAndRetainsTransferAndWorkChecks() throws Exception {
        requires("NobilityCommands","verifyResidence","human","getBlockPos","verifyResidence");
        requires("VillageSettlements","verifyResidence","bindingEpoch","rememberConstruction","markDirty","save");
        requires("VillageSettlements","lordResidence","getOverworld","lordResidence","residenceMatches");
        requires("VillageSettlements$ResidenceSite","new","fenced","available","ownsResidence");
        requires("LandAuthority","ownsResidence","title","allowsResidence","mayWorkAsOwner","getPlayer","human",
                "getGameProfile","getName","getWorld","fenced","workSealed");
        requires("VillageSettlements","mayBuild","fenced","available","owns","mayWorkAsOwner");
        requires("VillageLandPurchases","owns","ownsTitle");
        for (var method : List.of("ownsTitle","mayEnterCombat","hasForeignTitle")) {
            assertFalse(calls("LandAuthority",method).stream()
                    .anyMatch(c -> Set.of("ownsResidence","allowsResidence").contains(c.name)));
        }
        for (var method : List.of("lordResidence","verifyResidence")) {
            assertFalse(calls("VillageSettlements",method).stream().anyMatch(c -> c.owner.endsWith("/VillageLandPurchases")
                    || Set.of("initialGrant","movement","readBalance","unclaimed","observe","observeBatch").contains(c.name)));
        }
    }
}
