package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.core.BotOccupation.Profession.*;
import static dev.societybots.core.AdvancedArbitration.Level.*;

class ManagedModeTest {
    UUID owner=UUID.randomUUID(),unit=UUID.randomUUID();
    BotOccupation role(BotOccupation.Profession job) {
        return new BotOccupation(Employment.Scheme.WAGED,owner,BotOccupation.Labor.STANDARD,job,BotOccupation.Branch.AUTO);
    }
    @Test void allActorAndTargetLevelPairsRespectArbitration() {
        for(var actor:AdvancedArbitration.Level.values()) for(var target:AdvancedArbitration.Level.values()) {
            boolean allowed=(actor==HIRED_STANDBY||actor==FREE_AUTONOMY)&&(target==HIRED_STANDBY||target==FREE_AUTONOMY);
            assertEquals(allowed,ManagedMode.mayDirect(actor,target));
            assertEquals(allowed,ManagedMode.mayAssign(role(HOUSEHOLD_STEWARD),role(CLERK),unit,unit,actor,target,BotOccupation.Delegation.HOUSEHOLD_TASK));
            assertEquals(allowed,ManagedMode.mayAssign(role(OFFICER),role(SOLDIER),unit,unit,actor,target,BotOccupation.Delegation.MILITARY_DUTY));
        }
        assertFalse(ManagedMode.mayDirect(null,FREE_AUTONOMY));
    }
    @Test void delegationRequiresSameHouseholdAndMatchingExistingRoles() {
        assertFalse(ManagedMode.mayAssign(role(OFFICER),role(CLERK),unit,unit,HIRED_STANDBY,HIRED_STANDBY,BotOccupation.Delegation.MILITARY_DUTY));
        assertFalse(ManagedMode.mayAssign(role(HOUSEHOLD_STEWARD),role(CLERK),unit,UUID.randomUUID(),HIRED_STANDBY,HIRED_STANDBY,BotOccupation.Delegation.HOUSEHOLD_TASK));
        assertTrue(ManagedMode.mayAssign(role(OFFICER),role(CAVALRY),unit,unit,HIRED_STANDBY,FREE_AUTONOMY,BotOccupation.Delegation.MILITARY_DUTY));
    }
    @Test void legalHouseholdStockReviewUsesOfferResponseAndProceed() {
        UUID steward=UUID.randomUUID(),worker=UUID.randomUUID();
        var people=Map.of(steward,new Provisioning.Member(steward,unit,role(HOUSEHOLD_STEWARD)),worker,new Provisioning.Member(worker,unit,role(CLERK)));
        var levels=new HashMap<UUID,AdvancedArbitration.Level>();levels.put(steward,HIRED_STANDBY);levels.put(worker,HIRED_STANDBY);
        var service=new HouseholdSteward(new HouseholdSteward.Directory() {
            public Optional<Provisioning.Member> active(UUID id) { return Optional.ofNullable(people.get(id)); }
            public HouseholdSteward.Eligibility evaluate(HouseholdSteward.Order order) {
                return new HouseholdSteward.Eligibility(ManagedMode.mayDirect(levels.get(steward),levels.get(worker)),true,
                        new WorkRelations.Conditions(WorkRelations.Pay.CURRENT,true,false,false));
            }
        },ignored->Optional.empty());
        var order=new HouseholdSteward.Order(UUID.randomUUID(),new Provisioning.Unit(unit,owner,false),steward,worker,HouseholdSteward.TaskKind.STOCK,"depot:stock",HouseholdSteward.Stage.OFFERED);
        assertTrue(service.offer(steward,order).isPresent());
        assertEquals(HouseholdSteward.Stage.ACCEPTED,service.respond(worker,order.id(),true).orElseThrow().stage());
        assertTrue(service.mayProceed(worker,order.id()));
        levels.put(worker,BINDING_WORK);assertFalse(service.mayProceed(worker,order.id()));
        levels.put(worker,HIRED_STANDBY);levels.put(steward,SELF_PRESERVATION);assertFalse(service.mayProceed(worker,order.id()));
    }
}
