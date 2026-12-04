package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ChatWorkOrderTest {
    private final UUID bot=UUID.randomUUID();
    private ChatWorkOrder.Draft parse(String body) {
        return ChatWorkOrder.parse("@Miner，"+body,Map.of("Miner",bot)).orElseThrow();
    }
    @Test void canonicalConversationBecomesAnIronStairPlan() {
        var draft=parse("挖尽可能多的钻石");
        assertEquals(ChatWorkOrder.Kind.MINE_DIAMONDS,draft.kind());
        assertTrue(draft.asManyAsPossible());
        assertEquals(256,draft.quota());
        assertEquals(ChatWorkOrder.Draft.Missing.AREA,draft.missing().orElseThrow());
        assertThrows(IllegalArgumentException.class,()->DiamondMinePlan.confirmed(draft));
        var bound=draft.supplement("从你脚下开始挖").orElseThrow();
        assertEquals(ChatWorkOrder.Location.BOT_FEET,bound.location());
        assertEquals(ChatWorkOrder.BOT_FEET,bound.areaOrMarker());
        assertTrue(bound.missing().isEmpty());
        assertTrue(bound.asManyAsPossible());
        assertNull(bound.warehouse());
        var plan=DiamondMinePlan.confirmed(bound);
        assertEquals(DiamondMinePlan.Tool.IRON_PICKAXE_OR_BETTER,plan.minimumTool());
        assertEquals(DiamondMinePlan.Method.STAIR_STEP,plan.method());
        assertEquals(AdvancedArbitration.Level.BINDING_WORK,AdvancedArbitration.choose(false,true,true,true));
        assertEquals(AdvancedArbitration.Level.SELF_PRESERVATION,AdvancedArbitration.choose(true,true,true,true));
    }
    @Test void strictOrdersRetainQuantityAndRegisteredWarehouseSlots() {
        var draft=parse("去东矿区挖钻石，挖到32颗就停，放进主仓库");
        assertFalse(draft.asManyAsPossible());
        assertEquals("东矿区",draft.areaOrMarker());
        assertEquals(32,draft.quota());
        assertEquals("主仓库",draft.warehouse());
        assertTrue(draft.missing().isEmpty());
        var bare=parse("挖钻石");
        var area=bare.supplement("从你脚下开始挖").orElseThrow();
        assertEquals(ChatWorkOrder.Draft.Missing.QUANTITY,area.missing().orElseThrow());
        var quantity=area.supplement("12颗").orElseThrow();
        assertEquals(ChatWorkOrder.Location.BOT_FEET,quantity.location());
        assertEquals(ChatWorkOrder.Draft.Missing.WAREHOUSE,quantity.missing().orElseThrow());
        assertTrue(quantity.supplement("主仓库").orElseThrow().missing().isEmpty());
        assertTrue(quantity.supplement("从你脚下开始挖").isEmpty());
        assertTrue(bare.supplement("not a label").isEmpty());
        assertTrue(ChatWorkOrder.parse("挖尽可能多的钻石",Map.of("Miner",bot)).isEmpty());
    }
    @Test void gatherLocationSlotReusesUnderFootToken() {
        var wood=parse("去北方林地砍树");
        assertEquals(ChatWorkOrder.Kind.COLLECT_WOOD,wood.kind());
        assertEquals(ChatWorkOrder.Location.BOT_FEET,wood.supplement("从你脚下开始挖。").orElseThrow().location());
    }
    @Test void everyStairMovesHorizontallyAndDescendsOnlyOneBlock() {
        var seen=new HashSet<DiamondMinePlan.Step>();
        for(int i=0;i<=192;i++) {
            var point=DiamondMinePlan.step(i);
            assertTrue(seen.add(point));
            assertTrue(point.x()>=0 && point.x()<=6 && point.z()>=0 && point.z()<=6);
            if(i>0) assertTrue(DiamondMinePlan.adjacentDescent(DiamondMinePlan.step(i-1),point));
        }
        assertThrows(IllegalArgumentException.class,()->DiamondMinePlan.step(193));
    }
}
