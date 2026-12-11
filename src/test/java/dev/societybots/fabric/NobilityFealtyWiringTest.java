package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import dev.societybots.core.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.tree.*;
import static dev.societybots.core.DiplomacyLedger.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class NobilityFealtyWiringTest {
    @TempDir Path temp;
    @Test void unavailableConsentRejectsBothFealtyActionsEvenForExistingAllies() throws Exception {
        UUID left=UUID.randomUUID(),right=UUID.randomUUID();
        for(var action:List.of(INVITE,PLEDGE)) {
            var ledger=new DiplomacyLedger(temp.resolve(action.name()+".tsv"));
            java.util.function.Function<UUID,OwnershipRules.Role> roles=id->OwnershipRules.Role.INDEPENDENT;
            java.util.function.Function<UUID,NobilityLedger.Rank> ranks=id->NobilityLedger.Rank.LORD;
            assertTrue(ledger.transact(left,right,ALLY,0,roles,ranks).isEmpty());
            assertTrue(ledger.transact(right,ledger.incoming(right,0).get(0).id(),ACCEPT,1,roles,ranks).isEmpty());
            assertEquals(DiplomacyLedger.Relation.ALLIED,ledger.relationship(left,right,roles));
            assertTrue(ledger.transact(left,right,action,500,roles,ranks).isEmpty());
            var proposal=ledger.incoming(right,500).get(0);
            assertFalse(LiveDiplomacy.consentFallbackAccepts(proposal.action()));
            assertTrue(ledger.transact(right,proposal.id(),LiveDiplomacy.consentFallbackAccepts(action)?ACCEPT:REJECT,501,roles,ranks).isEmpty());
            assertTrue(ledger.liege(left).isEmpty());assertTrue(ledger.liege(right).isEmpty());
            assertEquals(DiplomacyLedger.Relation.ALLIED,ledger.relationship(left,right,roles));
        }
        for(var action:DiplomacyLedger.Action.values())
            assertEquals(action==ALLY || action==TRUCE,LiveDiplomacy.consentFallbackAccepts(action),action.name());
    }
    List<MethodInsnNode> calls(String type,String method) throws Exception {
        return InstructionRouteAssertions.code(type,method).stream().filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
    }
    @Test void fallbackIsUsedByConsentFailureAndKingChecksGuardProposalUiAndWarSettlement() throws Exception {
        InstructionRouteAssertions.calls("fabric/LiveDiplomacy","install","fabric/LiveDiplomacy","consentFallbackAccepts");
        assertEquals(2,calls("fabric/LiveDiplomacy","mayProposePact").stream().filter(m->m.name.equals("mayPledge")).count());
        assertEquals(2,calls("fabric/LiveDiplomacy","target").stream().filter(m->m.name.equals("mayProposePact")).count());
        InstructionRouteAssertions.calls("fabric/LiveDiplomacy","warPledge","fabric/LiveNobility","mayPledge");
        InstructionRouteAssertions.calls("fabric/LiveDiplomacy","warPledge","fabric/LiveNobility","fealtyRanks");
        assertTrue(InstructionRouteAssertions.type("fabric/LiveWars").methods.stream()
            .flatMap(m->Arrays.stream(m.instructions.toArray())).anyMatch(i->i instanceof MethodInsnNode m
                && m.owner.equals("dev/societybots/fabric/LiveNobility") && m.name.equals("mayPledge")));
        for(var method:List.of("action","decide")) {
            var transactions=calls("fabric/LiveDiplomacy",method).stream().filter(m->m.name.equals("transact")).toList();
            assertFalse(transactions.isEmpty());
            assertTrue(transactions.stream().allMatch(m->m.desc.contains("Ljava/util/function/Function;Ljava/util/function/Function;")),"all live transactions pass both role and rank functions");
        }
    }
    @Test void invalidOfficeCleanupRunsBeforeUiCrownSnapshotsAndAlsoOnTickAndDeath() throws Exception {
        for(var method:List.of("tick","view"))
            InstructionRouteAssertions.calls("fabric/LiveNobility",method,"fabric/LiveNobility","clearInvalidOffices");
        var view=calls("fabric/LiveNobility","view").stream().map(m->m.name).toList();
        assertTrue(view.indexOf("clearInvalidOffices")<view.indexOf("crown"));
        InstructionRouteAssertions.calls("fabric/LiveNobility","clearInvalidOffices","fabric/LiveNobility","officeEligible");
        InstructionRouteAssertions.calls("fabric/LiveNobility","clearInvalidOffices","core/NobilityLedger","retainChancellors");
        InstructionRouteAssertions.calls("fabric/LiveNobility","office","core/NobilityLedger","appoint");
        InstructionRouteAssertions.calls("fabric/LiveNobility","install","core/NobilityLedger","appoint");
        InstructionRouteAssertions.calls("fabric/LiveNobility","officeEligible","net/minecraft/server/network/ServerPlayerEntity","isAlive");
        for(var method:List.of("clearInvalidOffices","office","install"))
            InstructionRouteAssertions.calls("fabric/LiveNobility",method,"fabric/LiveNobility","refreshTitleViews");
        InstructionRouteAssertions.calls("fabric/LiveNobility","refreshTitleViews","fabric/StaffNetwork","refreshTitles");
    }
    @Test void coronationStillChecksVassalsAtApplicationAndApprovalAndDefaultIsThree() throws Exception {
        var court=calls("fabric/LiveNobility","apply");
        assertEquals(2,court.stream().filter(m->m.name.equals("lords")).count());
        assertTrue(court.stream().anyMatch(m->m.name.equals("coronate")));
        var type=Class.forName("dev.societybots.fabric.LiveNobility$Settings");
        var field=type.getDeclaredField("DEFAULT");field.setAccessible(true);
        var count=type.getDeclaredMethod("vassals");count.setAccessible(true);
        assertEquals(3,count.invoke(field.get(null)));
    }
}
