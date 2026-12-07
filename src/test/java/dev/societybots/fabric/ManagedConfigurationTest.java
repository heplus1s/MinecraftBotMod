package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.militia.LightUnitLedger;
import dev.societybots.militia.LightUnitRecord;
import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ManagedConfigurationTest {
    final UUID owner=UUID.randomUUID(), other=UUID.randomUUID(), leader=UUID.randomUUID();
    @BeforeAll static void version() { SharedConstants.createGameVersion(); }
    LightUnitLedger.Unit unit(LightUnitLedger.Kind kind) {
        return new LightUnitLedger.Unit(UUID.randomUUID(),owner,UUID.randomUUID(),kind,0,false,0,0,false,null);
    }
    ManagedEmployees.Mode mode(LightUnitLedger.Kind kind) {
        var profession=kind==LightUnitLedger.Kind.WORKER?BotOccupation.Profession.HOUSEHOLD_STEWARD:BotOccupation.Profession.OFFICER;
        var siteKind=kind==LightUnitLedger.Kind.WORKER?WorkSites.Kind.DEPOT:WorkSites.Kind.HOSTILE_SITE;
        return new ManagedEmployees.Mode(owner,UUID.randomUUID(),profession,"主工位",
            new WorkSites.Pin(siteKind,"minecraft:overworld",new BlockPos(8,64,8),siteKind==WorkSites.Kind.DEPOT?0:4));
    }
    ManagedEmployees.State read(Path file) throws Exception { return ManagedEmployees.State.read(NbtIo.readCompressed(file.toFile()).getCompound("data")); }

    @Test void directOwnerTogglesWorkerAndSoldierWithNonemptyDatAndRestart(@TempDir Path data) throws Exception {
        var file=data.resolve("societybots_managed_employees.dat");
        for(var kind:LightUnitLedger.Kind.values()) {
            var state=new ManagedEmployees.State(); var unit=unit(kind); var mode=mode(kind);
            assertTrue(state.configureLight(owner,unit,leader,mode,true));
            state.save(file.toFile());
            assertTrue(Files.size(file)>0);
            var restored=read(file);
            assertEquals(new ManagedEmployees.LightAffiliation(owner,unit.contract(),leader),restored.lights.get(unit.id()));
            assertEquals(mode,restored.modes.get(leader));
            assertTrue(restored.configureLight(owner,unit,null,null,false));
            restored.save(file.toFile());
            assertTrue(Files.size(file)>0);
            assertTrue(read(file).lights.isEmpty());
        }
    }

    @Test void foreignOwnerCannotEnableOrDisableAndNeverWrites(@TempDir Path data) throws Exception {
        var state=new ManagedEmployees.State(); var unit=unit(LightUnitLedger.Kind.WORKER); var mode=mode(unit.kind());
        var file=data.resolve("societybots_managed_employees.dat");
        assertFalse(state.configureLight(other,unit,leader,mode,true));
        assertFalse(state.isDirty()); assertTrue(state.modes.isEmpty()); assertTrue(state.lights.isEmpty());
        state.save(file.toFile()); assertFalse(Files.exists(file));
        assertTrue(state.configureLight(owner,unit,leader,mode,true)); state.save(file.toFile());
        byte[] original=Files.readAllBytes(file);
        assertFalse(state.configureLight(other,unit,null,null,false)); state.save(file.toFile());
        assertArrayEquals(original,Files.readAllBytes(file));
        assertEquals(1,state.lights.size());
    }

    @Test void rejectsNonDirectAndWrongManagerBeforeMutation() {
        var state=new ManagedEmployees.State(); var unit=unit(LightUnitLedger.Kind.WORKER);
        assertFalse(state.configureLight(owner,null,leader,mode(unit.kind()),true));
        assertFalse(state.configureLight(owner,unit,leader,mode(LightUnitLedger.Kind.SOLDIER),true));
        var personal=new LightUnitLedger.Unit(unit.id(),owner,unit.contract(),unit.kind(),720000,false,0,0,false,null,LightUnitRecord.OWNED,LightUnitLedger.Funding.PERSONAL_BOT);
        assertFalse(state.configureLight(owner,personal,leader,mode(unit.kind()),true));
        var listed=new LightUnitLedger.Unit(unit.id(),owner,unit.contract(),unit.kind(),0,false,0,0,true,null);
        assertFalse(state.configureLight(owner,listed,leader,mode(unit.kind()),true));
        assertFalse(state.isDirty()); assertTrue(state.modes.isEmpty()); assertTrue(state.lights.isEmpty());
    }
}
