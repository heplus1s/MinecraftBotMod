package dev.societybots.core;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.core.BotOccupation.Profession.*;

class ProfessionChainsTest {
    @Test void canonicalEightMatchLegacySpecialtyPresets() {
        assertEquals(List.of(MINER, BUILDER, TRANSPORTER, CLERK, HOUSEHOLD_STEWARD,
                SOLDIER, OFFICER, CAVALRY), ProfessionChains.PROFESSIONS);
        assertEquals(SpawnPreset.LEGACY_COUNT - 1, ProfessionChains.PROFESSIONS.size());
        for (int i=0;i<ProfessionChains.PROFESSIONS.size();i++)
            assertEquals(SpawnPreset.values()[i+1], SpawnPreset.forProfession(ProfessionChains.PROFESSIONS.get(i)));
    }
    @Test void workPrecedesDispositionAndReports() {
        assertEquals(List.of("MINE","COLLECT","DEPOSIT_OR_SELL"),ProfessionChains.steps(MINER));
        assertEquals(List.of("PLACE","VERIFY","REPORT"),ProfessionChains.steps(BUILDER));
        assertEquals(List.of("PICKUP","DELIVER","REPORT"),ProfessionChains.steps(TRANSPORTER));
        assertEquals(List.of("STOCKTAKE","REPORT"),ProfessionChains.steps(CLERK));
        assertEquals(List.of("STOCKTAKE","HOUSEHOLD_REVIEW","REPORT"),ProfessionChains.steps(HOUSEHOLD_STEWARD));
        assertEquals(List.of("MARCH","OBSERVE_OR_FIGHT","GUARD","REPORT"),ProfessionChains.steps(SOLDIER));
        assertEquals(List.of("MUSTER","MARCH","OBSERVE_OR_FIGHT","GUARD","REPORT"),ProfessionChains.steps(OFFICER));
        assertEquals(List.of("MOUNT","MARCH","OBSERVE_OR_FIGHT","GUARD","REPORT"),ProfessionChains.steps(CAVALRY));
        assertTrue(ProfessionChains.steps(FARMER).isEmpty());
    }
    @Test void shopGateRequiresLoadedShopCounterAndRecordedOutput() {
        assertFalse(ProfessionChains.maySell(false,true,8,8));
        assertFalse(ProfessionChains.maySell(true,false,8,8));
        assertFalse(ProfessionChains.maySell(true,true,0,64));
        assertFalse(ProfessionChains.maySell(true,true,8,3));
        assertTrue(ProfessionChains.maySell(true,true,4,4));
    }
    @Test void noHomeNoReserveNoRecruitment() {
        var free=AdvancedArbitration.Level.FREE_AUTONOMY;
        assertFalse(ProfessionChains.mayRecruit(true,false,true,false,free));
        assertFalse(ProfessionChains.mayRecruit(false,true,true,false,free));
        assertFalse(ProfessionChains.mayRecruit(true,true,false,false,free));
        assertFalse(ProfessionChains.mayRecruit(true,true,true,true,free));
        assertFalse(ProfessionChains.mayRecruit(true,true,
                IndependentAutonomyPolicy.canRecruit(BigDecimal.TEN,BigDecimal.ZERO,1),false,free));
        assertTrue(ProfessionChains.mayRecruit(true,true,true,false,free));
    }
    @Test void optionalProfessionAndRecruitmentCannotPreemptHigherPriority() {
        for (var level: AdvancedArbitration.Level.values()) {
            boolean free=level==AdvancedArbitration.Level.FREE_AUTONOMY;
            assertEquals(free,ProfessionChains.mayRun(level));
            assertEquals(free,ProfessionChains.mayRecruit(true,true,true,false,level));
        }
        assertEquals(AdvancedArbitration.Level.SELF_PRESERVATION,AdvancedArbitration.choose(true,true,true,false));
        assertEquals(AdvancedArbitration.Level.BINDING_WORK,AdvancedArbitration.choose(false,true,true,false));
    }
}
