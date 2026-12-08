package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatOrderLanguageTest {
    private final UUID bot=UUID.randomUUID(), other=UUID.randomUUID();
    private final Map<String,UUID> names=Map.of("周禾",bot,"林川",other,"Miner",bot);
    private ChatWorkOrder.Draft parse(String text) { return ChatWorkOrder.parse(text,names).orElseThrow(()->new AssertionError(text)); }
    @Test void addressPlacementAtSignsPolitenessAndPunctuationResolveIdentically() {
        var expected=parse("周禾去挖钻石");
        for(String text:List.of("@周禾，帮我挖点钻石吧！","帮我挖钻石 周禾","周禾 挖钻石",
                "  ＠周禾　： 麻烦 请 帮我 挖钻石 ！！", "去挖钻石，周禾。", "周禾；去挖钻石"))
            assertEquals(expected,parse(text),text);
        assertEquals(expected,parse("ｍｉｎｅｒ，挖钻石"));
    }
    @Test void siteAndExplicitQuantityDepotSurvivePunctuationCleanup() {
        var draft=parse("请 周禾，去东矿区，帮我挖钻石，挖到３２颗就停，放进主仓库！");
        assertEquals("东矿区",draft.areaOrMarker()); assertEquals(32,draft.quota()); assertEquals("主仓库",draft.warehouse());
        assertTrue(draft.missing().isEmpty());
    }
    @Test void casualMiningAndWoodStartWithBoundedDefaultsAndOneShortAcknowledgement() {
        for(String text:List.of("周禾去挖钻石","帮我砍点木头 周禾","周禾采集原木")) {
            var draft=ChatWorkOrder.readyToStart(parse(text));
            assertEquals(ChatWorkOrder.Location.BOT_FEET,draft.location());
            assertEquals(256,draft.quota()); assertTrue(draft.missing().isEmpty()); assertNull(draft.warehouse());
            String ack=ChatWorkOrder.startAcknowledgement(draft.kind(),true,false);
            assertTrue(ack.length()<24); assertTrue(ack.startsWith("好，")); assertFalse(ack.contains("?"));
        }
    }
    @Test void firstNamelessTurnBindsToNamedFollowupWithoutLosingIntent() {
        var unbound=ChatWorkOrder.parseBody("帮我挖尽可能多的钻石",List.of()).orElseThrow();
        assertTrue(unbound.workers().isEmpty());
        var addressed=Mentions.address("周禾 从你脚下挖",names.keySet());
        var bound=ChatWorkOrder.forWorkers(unbound,addressed.names().stream().map(names::get).toList());
        var revised=ChatWorkOrder.readyToStart(ChatWorkOrder.revise(bound,addressed.body()).orElseThrow());
        assertEquals(List.of(bot),revised.workers()); assertEquals(unbound.kind(),revised.kind());
        assertEquals(ChatWorkOrder.BOT_FEET,revised.areaOrMarker()); assertTrue(revised.missing().isEmpty());
    }
    @Test void laterNamedPlaceAndIntentReplaceTheSameBotsDraft() {
        var draft=ChatWorkOrder.readyToStart(parse("周禾去挖钻石"));
        var place=Mentions.address("改去东矿区，周禾",names.keySet());
        var moved=ChatWorkOrder.revise(draft,place.body()).orElseThrow();
        assertEquals("东矿区",moved.areaOrMarker()); assertEquals(draft.workers(),moved.workers());
        assertEquals(draft.quota(),moved.quota());
        var feet=ChatWorkOrder.revise(moved,"从你脚下挖").orElseThrow();
        assertEquals(ChatWorkOrder.BOT_FEET,feet.areaOrMarker());
        var changed=ChatWorkOrder.readyToStart(ChatWorkOrder.revise(feet,"改成去西侧林地砍树").orElseThrow());
        assertEquals(ChatWorkOrder.Kind.COLLECT_WOOD,changed.kind()); assertEquals("西侧林地",changed.areaOrMarker());
        assertEquals(draft.workers(),changed.workers());
    }
    @Test void locationCorrectionDoesNotFillTheWarehouseSlot() {
        var draft=parse("周禾 去东矿区挖钻石，挖到12颗就停");
        assertEquals(ChatWorkOrder.Draft.Missing.WAREHOUSE,draft.missing().orElseThrow());
        var revised=ChatWorkOrder.revise(draft,"从你脚下挖").orElseThrow();
        assertEquals(ChatWorkOrder.BOT_FEET,revised.areaOrMarker()); assertNull(revised.warehouse());
        assertEquals(12,revised.quota());
    }
    @Test void unknownAndOverlappingNamesNeverInventTargets() {
        assertTrue(ChatWorkOrder.parse("@不存在 挖钻石",names).isEmpty());
        assertEquals(Set.of("周禾"),Mentions.namedBots("周禾去挖钻石",Set.of("周禾","周")));
        assertTrue(Mentions.namedBots("aa@Miner",names.keySet()).isEmpty());
        assertTrue(Mentions.namedBots("hello miner or aa@Miner",names.keySet()).isEmpty());
        assertTrue(ChatWorkOrder.parse("挖钻石",names).isEmpty());
    }
    @Test void questionsNegationsQuotesAndHypotheticalsDoNotBecomeWork() {
        for(String text:List.of("周禾不要挖钻石","周禾怎么挖钻石？","周禾 如果去东矿区挖钻石", "周禾说过挖钻石", "周禾「去挖钻石」")) {
            assertTrue(ChatWorkOrder.parse(text,names).isEmpty(),text);
            assertFalse(ChatOrderProposal.eligible(text,names),text);
        }
    }
    @Test void defaultStartPrefersOnlyAnExistingSafeHomeOtherwiseUsesSelf() {
        assertEquals("home",ChatWorkOrder.defaultStart("home","self",p->true).orElseThrow());
        assertEquals("self",ChatWorkOrder.defaultStart(null,"self",p->true).orElseThrow());
        assertEquals("self",ChatWorkOrder.defaultStart("home","self",p->p.equals("self")).orElseThrow());
        assertTrue(ChatWorkOrder.defaultStart("home","self",p->false).isEmpty());
    }
    @Test void bareNamedPlaceOverridesTheReadyOrderLocation() {
        var draft=ChatWorkOrder.readyToStart(parse("周禾 挖钻石"));
        var address=Mentions.address("周禾 东矿区",names.keySet());
        assertEquals("东矿区",ChatWorkOrder.revise(draft,address.body()).orElseThrow().areaOrMarker());
    }
    @Test void existingProfessionParserAcceptsCanonicalChineseNameAndWidthNormalization() {
        var address=Mentions.address("帮我去东农田种田 2 次，周禾",names.keySet());
        var request=ProfessionOrderText.read("＠"+address.names().iterator().next()+"，"+address.body()).orElseThrow();
        assertEquals("周禾",request.bot()); assertEquals("东农田",request.site()); assertEquals(2,request.quantity());
    }
}
