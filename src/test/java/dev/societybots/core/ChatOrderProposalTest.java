package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatOrderProposalTest {
    private final UUID bot=UUID.randomUUID();
    private final Map<String,UUID> names=Map.of("周禾",bot,"林川",UUID.randomUUID());
    @Test void modelExtractsOnlyTheMentionedLiveTargetAndGroundedIntent() {
        var draft=ChatOrderProposal.accept("周禾 给我整点钻石",names,"{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"\"}").orElseThrow();
        assertEquals(List.of(bot),draft.workers()); assertEquals(ChatWorkOrder.Kind.MINE_DIAMONDS,draft.kind());
        assertTrue(ChatWorkOrder.readyToStart(draft).missing().isEmpty());
    }
    @Test void hallucinatedTargetsLocationsIntentsAndAuthorityAreRejected() {
        String text="周禾 去东矿区弄点钻石";
        for(String json:List.of(
                "{\"target\":\"林川\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"东矿区\"}",
                "{\"target\":\"不存在\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"东矿区\"}",
                "{\"target\":\"周禾\",\"intent\":\"COLLECT_WOOD\",\"site\":\"东矿区\"}",
                "{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"西矿区\"}",
                "{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"\"}",
                "{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"东矿区\",\"authorized\":true}"))
            assertTrue(ChatOrderProposal.accept(text,names,json).isEmpty(),json);
    }
    @Test void unavailableTimeoutMalformedAndInvalidModelOutputsUseOfflineRules() {
        String text="帮我去东矿区弄点钻石 周禾";
        var fallback=ChatOrderProposal.fallback(text,names).orElseThrow();
        assertEquals("东矿区",fallback.areaOrMarker());
        for(String response:List.of("","timeout","not json","[]","{\"target\":\"林川\"}",
                "{\"target\":\"周禾\",\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"东矿区\"}"))
            assertEquals(fallback,ChatOrderProposal.resolve(text,names,response).orElseThrow(),response);
    }
    @Test void explicitFieldsAndFeetRemainGroundedInBothPaths() {
        String text="周禾 从你脚下弄12颗钻石，放进主仓库";
        var draft=ChatOrderProposal.fallback(text,names).orElseThrow();
        assertEquals(ChatWorkOrder.BOT_FEET,draft.areaOrMarker()); assertEquals(12,draft.quota()); assertEquals("主仓库",draft.warehouse());
        assertEquals(draft,ChatOrderProposal.accept(text,names,"{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"@bot_feet\"}").orElseThrow());
    }
    @Test void multipleTargetsUnsupportedSpeechAndQuestionsDoNotLetTheModelChoose() {
        for(String text:List.of("周禾和林川 整点钻石","给我整点钻石","周禾不要弄钻石","周禾怎么挖钻石？","周禾把钻石送到仓库"))
            assertFalse(ChatOrderProposal.eligible(text,names),text);
    }
}
