package dev.societybots.fabric;

import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.OwnershipRules;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

final class RangedImpactPolicyTest {
    @TempDir Path temp;

    @Test void indirectEffectsRejectTeamAlliesAndNeutralEvenWhenAHostileTargetIsPresent() throws Exception {
        UUID shooter = new UUID(0, 1), ally = new UUID(0, 2), neutral = new UUID(0, 3), enemy = new UUID(0, 4);
        Map<UUID, OwnershipRules.Role> players = Map.of(shooter, OwnershipRules.Role.HUMAN,
                ally, OwnershipRules.Role.HUMAN, neutral, OwnershipRules.Role.HUMAN, enemy, OwnershipRules.Role.HUMAN);
        Function<UUID, OwnershipRules.Role> role = players::get;
        DiplomacyLedger diplomacy = new DiplomacyLedger(temp.resolve("diplomacy.tsv"));
        assertTrue(diplomacy.transact(shooter, ally, DiplomacyLedger.Action.ALLY, 0, role).isEmpty());
        assertTrue(diplomacy.transact(ally, diplomacy.incoming(ally, 1).get(0).id(),
                DiplomacyLedger.Action.ACCEPT, 1, role).isEmpty());
        assertTrue(diplomacy.transact(shooter, enemy, DiplomacyLedger.Action.WAR, 500, role).isEmpty());
        assertEquals(DiplomacyLedger.Relation.ALLIED, diplomacy.relationship(shooter, ally, role));
        assertEquals(DiplomacyLedger.Relation.NEUTRAL, diplomacy.relationship(shooter, neutral, role));
        assertEquals(DiplomacyLedger.Relation.HOSTILE, diplomacy.relationship(shooter, enemy, role));
        assertFalse(impactAllowed(diplomacy, shooter, shooter, role, true));
        assertFalse(impactAllowed(diplomacy, shooter, ally, role, false));
        assertFalse(impactAllowed(diplomacy, shooter, neutral, role, false));
        assertFalse(impactAllowed(diplomacy, shooter, enemy, role, true)); // vanilla scoreboard team
        assertTrue(impactAllowed(diplomacy, shooter, enemy, role, false));
        var war = diplomacy.declaration(shooter, enemy).orElseThrow();
        assertTrue(diplomacy.ceaseWar(shooter, enemy, war.id(), 501)); // reevaluate at each impact
        assertFalse(impactAllowed(diplomacy, shooter, enemy, role, false));
    }

    private static boolean impactAllowed(DiplomacyLedger ledger, UUID shooter, UUID victim,
                                         Function<UUID, OwnershipRules.Role> role, boolean scoreboardTeammates) {
        return CombatBoundary.allowsRangedVictim(scoreboardTeammates,
                ledger.relationship(shooter, victim, role) == DiplomacyLedger.Relation.HOSTILE);
    }
}
