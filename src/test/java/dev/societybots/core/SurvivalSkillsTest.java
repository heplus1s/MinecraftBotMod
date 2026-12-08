package dev.societybots.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurvivalSkillsTest {
    @Test void allSevenWireIdsAreStableAndRoundTrip() {
        assertEquals(List.of("chop_tree", "mine_resource", "craft_and_smelt", "forage_and_eat",
                "explore_wilderness", "sell_at_shop", "advance_career"), SurvivalSkills.ids());
        for (var skill : SurvivalSkills.Skill.values()) assertSame(skill, SurvivalSkills.find(skill.id()).orElseThrow());
        assertEquals(7, SurvivalSkills.ids().stream().distinct().count());
    }
    @Test void rejectsUnknownOrNonCanonicalModelOutput() {
        for (String id : List.of("spawn_worker", "teleport", "CHOP_TREE", " chop_tree", "chop_tree ", ""))
            assertTrue(SurvivalSkills.find(id).isEmpty(), id);
        assertTrue(SurvivalSkills.find(null).isEmpty());
    }
    @Test void runningAndTerminalResultsKeepSkillAndDependencyReason() {
        for (var status : SurvivalSkills.Status.values()) {
            var result = new SurvivalSkills.Result(SurvivalSkills.Skill.CRAFT_AND_SMELT, status, "smelt_fuel", 123);
            assertEquals("craft_and_smelt", result.id());
            assertEquals(status != SurvivalSkills.Status.RUNNING, result.terminal());
            assertEquals("smelt_fuel", result.reason());
            assertEquals(123, result.tick());
        }
        assertThrows(NullPointerException.class, () -> new SurvivalSkills.Result(null, SurvivalSkills.Status.SUCCESS, "", 0));
    }
}
