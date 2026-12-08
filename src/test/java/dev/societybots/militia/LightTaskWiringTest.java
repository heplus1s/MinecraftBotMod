package dev.societybots.militia;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Live adapter contracts offline; actual terrain and companion-mod behavior remain pkg9 acceptance. */
class LightTaskWiringTest {
    private ClassNode type(String name) throws Exception {
        var cls=new ClassNode();
        try(var in=getClass().getResourceAsStream("/dev/societybots/"+name+".class")) {
            assertNotNull(in,name); new ClassReader(in).accept(cls,0);
        }
        return cls;
    }
    private List<AbstractInsnNode> code(String type,String method) throws Exception {
        return type(type).methods.stream().filter(m->m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m->Arrays.stream(m.instructions.toArray())).toList();
    }
    private List<MethodInsnNode> calls(String type,String method) throws Exception {
        return code(type,method).stream().filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
    }
    private void requires(String type,String method,String... methods) throws Exception {
        var names=calls(type,method).stream().map(c->c.name).toList();
        for(var name:methods) assertTrue(names.contains(name),method+" -> "+name);
    }
    @Test void idleAndWorkTicksHaveNoModelRequestAndChatIsTheOnlyLightTransportCaller() throws Exception {
        for(String type:List.of("militia/LightUnitEntity","militia/LightIdleActivity","militia/WorkerWork","militia/LightUnitArcade","fabric/LightWork")) {
            var cls=type(type);
            for(var method:cls.methods) for(var instruction:method.instructions) if(instruction instanceof MethodInsnNode call) {
                assertFalse(call.owner.endsWith("/LightTaskChat"),type+" must not synthesize speech from a tick");
                assertFalse(call.name.equals("requestLightTask") || call.owner.endsWith("/ModelLanes")
                        || call.owner.endsWith("/LocalModel") || call.owner.endsWith("/SocietyBotsMod"),type+":"+method.name);
            }
        }
        assertEquals(1,calls("militia/LightTaskChat","handle").stream().filter(c->c.name.equals("requestLightTask")).count());
        requires("fabric/SocietyBotsMod","requestLightTask","submit","call","content");
        requires("fabric/SocietyBotsMod","call","sendAsync","timeout","orTimeout");
    }
    @Test void asyncReplyRechecksOwnerContractWorldLifeAndTaskRevisionBeforeExecution() throws Exception {
        requires("militia/LightTaskChat","handle","taskAuthorized","getPlayer","isAlive","getServerWorld","getEntity",
                "contract","taskRevision","beginTaskUtterance","execute","assignOwnerTask");
        requires("militia/LightUnitEntity","assignOwnerTask","isOnThread","taskAuthorized","crewAssigned","controlsLight");
        requires("militia/LightUnitEntity","ownerTaskStep","taskAuthorized");
    }
    @Test void stopCancelsMovementAndWorkPreparationWhileRetainingAllPhysicalCargo() throws Exception {
        requires("militia/LightUnitEntity","assignOwnerTask","clearOwnerTask","clear","stopWalking");
        var instructions=code("militia/LightUnitEntity","assignOwnerTask");
        for(String field:List.of("kind","source","target","fetchSeed","taskOwner","cell"))
            assertTrue(instructions.stream().anyMatch(i->i instanceof FieldInsnNode f && f.getOpcode()==Opcodes.PUTFIELD && f.name.equals(field)),field);
        assertTrue(code("militia/LightUnitEntity","ownerTaskStep").stream()
                .anyMatch(i->i instanceof FieldInsnNode f && f.name.equals("STOP")));
        requires("militia/LightUnitEntity","ownerTaskStep","pause");
        requires("militia/LightUnitEntity","pause","stopWalking");
        requires("militia/LightUnitEntity","assignOwnerTask","assign");
        requires("militia/LightUnitEntity","clearOwnerTask","cancel");
        assertFalse(calls("militia/LightUnitEntity","assignOwnerTask").stream()
                .anyMatch(c->Set.of("removeStack","setStack","dropStack","decrement").contains(c.name)));
        requires("militia/LightUnitEntity","assignOwnerTask","addStack","copy","equipStack");
        // Stop is applied in the intake itself, before asynchronous reply registration.
        requires("militia/LightTaskChat","handle","request","assignOwnerTask","whenComplete");
    }
    @Test void physicalActionsReuseTerrainPathsAndProtectLoadedWorldAndInventories() throws Exception {
        requires("militia/LightUnitEntity","ownerTaskStep","nearOrWalk","naturalTarget","approachHarvest","harvestNatural","addStack","spend");
        requires("militia/LightUnitEntity","approachHarvest","visibleHarvest","naturalApproach","loadedCorridor","standable","movementPermitted","walkPath","safeNavigationPath","startWalking");
        requires("militia/LightUnitEntity","visibleHarvest","squaredDistanceTo","raycast");
        requires("militia/LightUnitEntity","nearOrWalk","loadedCorridor","farmApproachPath","safeNavigationPath","startWalking");
        requires("fabric/LightWork","safeNatural","loaded","mayActAutonomously","mayPlacePublicRemains","reserved","villagesIn","constructionClear","noForeignConstructionInBand","occupied");
        requires("fabric/LightWork","ownerWorksite","loaded","ownsTitle","mayDoExplicitWork","reserved","villagesIn");
        requires("fabric/LightWork","harvestNatural","naturalTarget","getDroppedStacks","breakBlock");
        requires("militia/LightUnitEntity","step","farm","haul","ownerWorksite");
        requires("militia/LightUnitEntity","farm","harvestWheat","sowWheat");
        requires("militia/LightUnitEntity","haul","take","deliver");
        for(var type:List.of("militia/LightTaskChat","fabric/LightWork")) for(var method:type(type).methods)
            for(var i:method.instructions) if(i instanceof MethodInsnNode call)
                assertFalse(Set.of("teleport","requestTeleport","setPosition","setChunkForced","getChunk").contains(call.name),call.name);
    }
    @Test void persistedTasksReadNbtWithoutAnyModelOrChunkRequest() throws Exception {
        requires("militia/LightUnitEntity","writeCustomDataToNbt","id","putUuid","savePos");
        requires("militia/LightUnitEntity","readCustomDataFromNbt","clearOwnerTask","valueOf","readPos");
        assertFalse(calls("militia/LightUnitEntity","readCustomDataFromNbt").stream()
                .anyMatch(c->Set.of("requestLightTask","getChunk","setChunkForced").contains(c.name)));
    }
}
