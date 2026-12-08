package dev.societybots.militia;

import dev.societybots.core.LightTaskOrders;
import java.io.*;
import java.util.*;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LightNamesTest {
    @Test void naturalTwoCharacterLibraryFarExceedsPopulationAndHasNoDigits() {
        var names=LightNames.library();
        assertTrue(names.size()>2048);
        assertEquals(names.size(),new HashSet<>(names).size());
        assertTrue(names.stream().allMatch(name->name.matches("[\\p{IsHan}]{2}")));
        assertTrue(names.containsAll(List.of("林川","周禾","陈木","沈青","陆岩","苏明","顾远","许安","梁石","唐枫")));
    }
    @Test void newUnitsAvoidAllLivingNamesEvenWhenUuidHashesCollide() {
        var state=new LightUnitNames(); var ids=new ArrayList<UUID>(); var used=new HashSet<String>();
        for(int i=0;i<128;i++) {
            var id=new UUID(i,i); // Same hash: deliberately exercise collision resolution.
            assertEquals(0,id.hashCode());
            String name=state.create(id,ids); ids.add(id);
            assertTrue(used.add(name),name);
            assertEquals(name,state.remember(id,"唐枫"));
        }
        assertEquals(128,used.size());
    }
    @Test void livingUnloadedLegacyNamesAreReservedBeforeNewAllocation() {
        var state=new LightUnitNames(); var old=new UUID(1,1); var fresh=new UUID(2,2);
        assertNotEquals(LightNames.legacy(old),state.create(fresh,List.of(old)));
        assertEquals(LightNames.legacy(old),state.remember(old,""));
    }
    @Test void identityChangesOnlyPrefixAndRelicUsesLifelongName() {
        String name="周禾";
        assertEquals("自由民·周禾",LightNames.display(name,LightUnitRecord.Status.FREE_CIVILIAN,LightUnitLedger.Kind.WORKER));
        assertEquals("轻量工人·周禾",LightNames.display(name,LightUnitRecord.Status.OWNED,LightUnitLedger.Kind.WORKER));
        assertEquals("领地卫兵·周禾",LightNames.display(name,LightUnitRecord.Status.OWNED,LightUnitLedger.Kind.SOLDIER));
        assertEquals("周禾的遗物",LightNames.relic(name));
    }
    @Test void namesSurviveBinaryNbtAndSavedNamesCannotBeChangedByLaterTransitions() throws Exception {
        var state=new LightUnitNames(); var id=UUID.randomUUID(); state.remember(id,"林川");
        var bytes=new ByteArrayOutputStream(); NbtIo.write(state.writeNbt(new NbtCompound()),new DataOutputStream(bytes));
        var loaded=LightUnitNames.read(NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        assertFalse(loaded.isDirty());
        assertEquals("林川",loaded.remember(id,"周禾"));
        assertEquals("林川",loaded.create(id,List.of()));
    }
    @Test void namelessLegacyIsDeterministicAcrossLoadOrderAndIsMarkedForSaving() {
        var a=new LightUnitNames(); var b=new LightUnitNames(); var one=UUID.randomUUID(); var two=UUID.randomUUID();
        a.remember(one,""); a.remember(two,""); b.remember(two,""); b.remember(one,"");
        assertEquals(a.remember(one,""),b.remember(one,""));
        assertEquals(LightNames.legacy(two),a.remember(two,"123"));
        assertTrue(a.isDirty()); assertTrue(b.isDirty());
        var loaded=LightUnitNames.read(a.writeNbt(new NbtCompound()));
        assertEquals(a.remember(one,""),loaded.remember(one,""));
    }
    @Test void directPersonalNameSelectsExactUnitAndFeedsExistingSevenTaskParser() {
        var people=Map.of(UUID.randomUUID(),"周禾",UUID.randomUUID(),"林川");
        for(var command:Map.of("过来跟我走",LightTaskOrders.Task.FOLLOW,"在这里集合",LightTaskOrders.Task.RALLY,
                "去砍周围的树",LightTaskOrders.Task.CHOP,"采集浆果",LightTaskOrders.Task.GATHER,
                "在这里种田",LightTaskOrders.Task.FARM,"把箱子里的东西搬过去",LightTaskOrders.Task.HAUL,"停工",LightTaskOrders.Task.STOP).entrySet()) {
            String raw="周禾，"+command.getKey();
            var matched=people.entrySet().stream().filter(p->LightNames.addressedBody(raw,p.getValue()).isPresent()).toList();
            assertEquals(1,matched.size()); assertEquals("周禾",matched.get(0).getValue());
            assertEquals(command.getValue(),LightTaskOrders.rules(LightNames.addressedBody(raw,"周禾").orElseThrow()).orElseThrow());
        }
        assertEquals("过来跟我走",LightNames.addressedBody("@轻量工人·周禾：过来跟我走","周禾").orElseThrow());
        assertTrue(LightNames.addressedBody("林川 停工","周禾").isEmpty());
    }
}
