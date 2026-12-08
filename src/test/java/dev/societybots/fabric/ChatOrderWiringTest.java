package dev.societybots.fabric;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Adapter contract tests complement the executable parser/turn tests without starting Minecraft. */
class ChatOrderWiringTest {
    private ClassNode read(String type) throws Exception {
        var cls=new ClassNode();
        try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/"+type+".class")) {
            assertNotNull(input); new ClassReader(input).accept(cls,0);
        }
        return cls;
    }
    private List<MethodInsnNode> calls(String type,String method) throws Exception {
        return read(type).methods.stream().filter(m->m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
    }
    private void requires(String type,String method,String... names) throws Exception {
        var actual=calls(type,method).stream().map(c->c.name).toList();
        for(String name:names) assertTrue(actual.contains(name),type+"."+method+" -> "+name);
    }
    @Test void namedOrUnboundFollowupRetainsThreadAndUsesPlayerOrderPreemption() throws Exception {
        requires("ChatOrderIntake","handle","address","pending","forWorkers","revise","code","canAsk","preempt","describe");
        requires("ChatOrderIntake","rememberUnaddressed","parseBody","put");
        requires("ChatOrderIntake","preempt","playerOrder");
        requires("IndependentAutonomy","playerOrder","interrupt","cancelSurvivalDecision","finishSkill");
        requires("ChatOrderIntake","markDispatched","put","code");
    }
    @Test void missingAreaDispatchesAndDefaultsReadOnlyFromLoadedSafeSelfOrExistingHome() throws Exception {
        requires("ChatOrderIntake","describe","gathering","dispatch");
        requires("ChatOrderIntake","dispatch","readyToStart","defaultStart","start","started","startAcknowledgement","markDispatched");
        requires("ChatOrderIntake","defaultStart","settledHome","safeStart","botFeet","defaultStart");
        requires("ChatOrderIntake","safeStart","getWorldChunk","villagesIn","loaded","standable","canPlayerModifyAt",
                "mayPlacePublicRemains","reserved","constructionClear","noForeignConstructionInBand");
        assertFalse(calls("ChatOrderIntake","defaultStart").stream().anyMatch(c->Set.of("teleport","requestTeleport","getChunk","setChunkForced","advanceCareerHome").contains(c.name)));
    }
    @Test void correctionStopsOldMotionAndInvalidatesInFlightWorkWhileKeepingProgress() throws Exception {
        requires("WorkAssignments","start","canAsk","safeStart","civilianWork","code","owner","stop","playerOrder");
        var method=read("WorkAssignments").methods.stream().filter(m->m.name.startsWith("lambda$start$")).toList();
        var writes=method.stream().flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof FieldInsnNode)
                .map(i->(FieldInsnNode)i).filter(i->i.getOpcode()==org.objectweb.asm.Opcodes.PUTFIELD).map(i->i.name).toList();
        assertTrue(writes.containsAll(List.of("group","revision","inFlight","motion","breaking","stairIndex")));
        assertFalse(writes.contains("delivered")); assertFalse(writes.contains("cargo"));
    }
    @Test void modelStaysAsyncBoundedAndReturnsThroughAuthorityCheckedIntake() throws Exception {
        requires("SocietyBotsMod","requestGatherOrder","eligible","fallback","signed","ordinaryStamp","playerOrder","submit","whenComplete",
                "execute","getPlayer","resolve","accept","stage");
        requires("SocietyBotsMod","call","sendAsync","timeout","orTimeout");
        requires("ChatOrderIntake","accept","stage","describe");
        requires("ChatOrderIntake","stage","canAsk","put","preempt");
        assertFalse(calls("SocietyBotsMod","requestGatherOrder").stream().anyMatch(c->(c.owner.contains("concurrent/") && Set.of("join","get").contains(c.name) || Set.of("sleep","send").contains(c.name))));
    }
    @Test void everyBreakRetainsClaimConstructionVillageAndRealItemChecks() throws Exception {
        requires("WorkAssignments","mayBreak","getWorldChunk","villagesIn","loaded","mayWork","mayPlacePublicRemains","constructionClear","noForeignConstructionInBand");
        requires("WorkAssignments","ready","mayBreak","safeCut");
        requires("WorkAssignments","progress","tryBreakBlock");
    }
}
