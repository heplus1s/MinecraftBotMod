package dev.societybots.core;

import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static dev.societybots.core.DiplomacyLedger.Action.*;
import static dev.societybots.core.NobilityLedger.Rank.*;
import static org.junit.jupiter.api.Assertions.*;

class NobilityFealtyTest {
    @TempDir Path temp;
    final UUID king=UUID.randomUUID(),lord=UUID.randomUUID();
    final Function<UUID,OwnershipRules.Role> roles=id->OwnershipRules.Role.HUMAN;
    NobilityLedger nobles() throws Exception { return NobilityLedger.read(temp.resolve("nobility.tsv")); }
    DiplomacyLedger diplomacy() throws Exception { return DiplomacyLedger.read(temp.resolve("diplomacy.tsv")); }
    void coronate(NobilityLedger nobles,UUID id) throws Exception {
        if(nobles.rank(id)==FREE) assertTrue(nobles.grant(id));
        assertTrue(nobles.open(NobilityLedger.Kind.KING,id,null,null,null,null,0));
        assertTrue(nobles.coronate(nobles.pending(0).stream().filter(o->o.from().equals(id)).findFirst().orElseThrow()));
    }
    void pledge(DiplomacyLedger ledger,NobilityLedger nobles,UUID from,UUID to,long time) throws Exception {
        assertTrue(ledger.transact(from,to,PLEDGE,time,roles,nobles::rank).isEmpty());
        var proposal=ledger.incoming(to,time).stream().filter(p->p.from().equals(from)).findFirst().orElseThrow();
        assertTrue(ledger.transact(to,proposal.id(),ACCEPT,time+1,roles,nobles::rank).isEmpty());
    }
    @Test void kingWithoutVassalsCannotPledgeOrBeInvitedButCanReceiveVassals() throws Exception {
        var nobles=nobles();coronate(nobles,king);assertTrue(nobles.grant(lord));var ledger=diplomacy();
        assertTrue(ledger.vassals(king).isEmpty());
        assertTrue(ledger.transact(king,lord,PLEDGE,0,roles,nobles::rank).isPresent());
        assertTrue(ledger.transact(lord,king,INVITE,0,roles,nobles::rank).isPresent());
        assertTrue(ledger.allPending(0).isEmpty());assertTrue(ledger.liege(king).isEmpty());
        pledge(ledger,nobles,lord,king,1);
        assertEquals(king,ledger.liege(lord).orElseThrow());
        assertTrue(ledger.liege(king).isEmpty());
    }
    @Test void acceptanceRechecksBothPledgeDirectionsIfVassalWasCrownedWhilePending() throws Exception {
        for(var action:List.of(PLEDGE,INVITE)) {
            var folder=Files.createDirectory(temp.resolve(action.name()));
            var nobles=NobilityLedger.read(folder.resolve("n.tsv"));assertTrue(nobles.grant(king));assertTrue(nobles.grant(lord));
            var ledger=DiplomacyLedger.read(folder.resolve("d.tsv"));
            UUID from=action==PLEDGE?king:lord,to=action==PLEDGE?lord:king;
            assertTrue(ledger.transact(from,to,action,0,roles,nobles::rank).isEmpty());
            var pending=ledger.incoming(to,0).get(0);coronate(nobles,king);
            var before=Files.readString(folder.resolve("d.tsv"));
            assertTrue(ledger.transact(to,pending.id(),ACCEPT,1,roles,nobles::rank).isPresent());
            assertTrue(ledger.liege(king).isEmpty());assertEquals(before,Files.readString(folder.resolve("d.tsv")));
        }
    }
    @Test void rankEvidenceIsRequiredForFealtyThroughLegacyEntrypoints() throws Exception {
        var ledger=diplomacy();assertTrue(ledger.transact(king,lord,PLEDGE,0,roles).isPresent());
        assertTrue(ledger.transact(lord,king,INVITE,0,roles).isPresent());
        assertFalse(DiplomacyLedger.vassalRankAllows(KING));assertFalse(DiplomacyLedger.vassalRankAllows(null));
        assertTrue(DiplomacyLedger.vassalRankAllows(LORD));assertTrue(DiplomacyLedger.vassalRankAllows(FREE));
    }
    @Test void kingCannotBecomeVassalThroughWarSettlementAndWarRemainsOpen() throws Exception {
        var nobles=nobles();coronate(nobles,king);assertTrue(nobles.grant(lord));var ledger=diplomacy();
        assertTrue(ledger.transact(king,lord,WAR,0,roles,nobles::rank).isEmpty());
        var war=ledger.declaration(king,lord).orElseThrow();var before=Files.readString(temp.resolve("diplomacy.tsv"));
        assertFalse(ledger.ceaseWarWithPledge(king,lord,war.id(),1,king,lord,roles,nobles::rank));
        assertFalse(ledger.ceaseWarWithPledge(king,lord,war.id(),1,king,lord,roles));
        assertEquals(before,Files.readString(temp.resolve("diplomacy.tsv")));assertTrue(ledger.declaration(king,lord).isPresent());
        assertTrue(ledger.ceaseWarWithPledge(king,lord,war.id(),2,lord,king,roles,nobles::rank));
        assertEquals(king,ledger.liege(lord).orElseThrow());assertTrue(ledger.liege(king).isEmpty());
    }
    @Test void crownAndKingRankSurviveAllThreeVassalsLeavingAndReload() throws Exception {
        var nobles=nobles();assertTrue(nobles.grant(king));var ledger=diplomacy();
        var vassals=List.of(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        for(var id:vassals) { assertTrue(nobles.grant(id));pledge(ledger,nobles,id,king,0); }
        assertEquals(3,ledger.vassals(king).size());coronate(nobles,king);var crown=nobles.crown(king).orElseThrow();
        for(var id:vassals) {
            assertTrue(ledger.transact(id,king,LEAVE,500,roles,nobles::rank).isEmpty());
            assertEquals(KING,nobles.rank(king));assertEquals(crown,nobles.crown(king).orElseThrow());
        }
        assertTrue(ledger.vassals(king).isEmpty());
        nobles.observeBatch(Map.of(king,new NobilityLedger.Observation(false,true,false)),1000);
        assertEquals(KING,nobles().rank(king));assertEquals(crown,nobles().crown(king).orElseThrow());
        assertTrue(diplomacy().vassals(king).isEmpty());assertFalse(nobles.grant(king));
    }
    @Test void invalidChancellorIsRemovedFromPersistedCrownWithoutAffectingTitle() throws Exception {
        var nobles=nobles();coronate(nobles,king);var second=UUID.randomUUID();coronate(nobles,second);
        var chancellor=UUID.randomUUID();var qualified=UUID.randomUUID();
        assertTrue(nobles.appoint(nobles.crown(king).orElseThrow(),chancellor));
        assertTrue(nobles.appoint(nobles.crown(second).orElseThrow(),qualified));
        assertFalse(nobles.retainChancellors(Set.of(chancellor,qualified)));
        assertTrue(nobles.retainChancellors(Set.of(qualified)));
        assertTrue(nobles.office(chancellor).isEmpty());assertNull(nobles.crown(king).orElseThrow().chancellor());
        assertEquals(qualified,nobles.crown(second).orElseThrow().chancellor());
        assertNull(nobles().crown(king).orElseThrow().chancellor());assertTrue(nobles().office(chancellor).isEmpty());
        assertEquals(2,nobles().crowns().size());assertEquals(KING,nobles().rank(king));
        assertFalse(nobles.retainChancellors(Set.of(qualified)));
    }
}
