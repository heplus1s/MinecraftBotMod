package dev.societybots.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.core.AdvancedArbitration.Level.*;

final class AdvancedArbitrationTest {
    @Test void stableFiveLevels() {
        assertArrayEquals(new AdvancedArbitration.Level[]{SELF_PRESERVATION,BINDING_WORK,STAGE0,HIRED_STANDBY,FREE_AUTONOMY},AdvancedArbitration.Level.values());
        assertEquals(SELF_PRESERVATION,AdvancedArbitration.choose(true,true,true,true));
        assertEquals(BINDING_WORK,AdvancedArbitration.choose(false,true,true,true));
        assertEquals(STAGE0,AdvancedArbitration.choose(false,false,true,true));
        assertEquals(HIRED_STANDBY,AdvancedArbitration.choose(false,false,false,true));
        assertEquals(FREE_AUTONOMY,AdvancedArbitration.choose(false,false,false,false));
    }
    @Test void hiredIdleSelfCareAndAcceptedWork() {
        for (boolean stage : new boolean[]{false,true}) {
            assertEquals(SELF_PRESERVATION,AdvancedArbitration.choose(true,false,stage,true));
            assertEquals(SELF_PRESERVATION,AdvancedArbitration.choose(true,true,stage,true));
            assertEquals(BINDING_WORK,AdvancedArbitration.choose(false,true,stage,true));
            assertEquals(BINDING_WORK,AdvancedArbitration.choose(false,true,stage,false));
        }
        assertEquals(SurvivalPolicy.Need.FORAGE,SurvivalPolicy.decide(false,false,10,20,false));
        assertEquals(SurvivalPolicy.Need.EAT,SurvivalPolicy.decide(false,false,10,20,true));
        assertEquals(SurvivalPolicy.Need.RETREAT,SurvivalPolicy.decide(false,true,10,20,true));
    }
    @Test void woodToIronSequenceAndRecovery() {
        assertEquals(Stage0Policy.Step.WOOD,Stage0Policy.next(false,false,false,false,false));
        assertEquals(Stage0Policy.Step.STONE_TOOLS,Stage0Policy.next(true,false,false,false,false));
        assertEquals(Stage0Policy.Step.FURNACE,Stage0Policy.next(true,true,false,false,false));
        assertEquals(Stage0Policy.Step.SMELT,Stage0Policy.next(true,true,true,false,false));
        assertEquals(Stage0Policy.Step.IRON_TOOLS,Stage0Policy.next(true,true,true,true,false));
        assertEquals(Stage0Policy.Step.COMPLETE,Stage0Policy.next(true,true,true,true,true));
        assertEquals(Stage0Policy.Step.COMPLETE,Stage0Policy.next(false,false,false,false,true));
        assertEquals(Stage0Policy.Step.FURNACE,Stage0Policy.next(false,true,false,true,false));
        assertEquals(Stage0Policy.Step.FURNACE,Stage0Policy.next(true,true,false,true,false));
    }
}
