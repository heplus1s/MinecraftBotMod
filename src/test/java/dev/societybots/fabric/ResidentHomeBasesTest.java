package dev.societybots.fabric;

import dev.societybots.core.HomeBasePolicy.Stage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.UUID;
import net.minecraft.nbt.*;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResidentHomeBasesTest {
    @Test void binaryNbtRoundTripPreservesIdentityDimensionPositionStageAndTemporaryFlag() throws Exception {
        var state = new ResidentHomeBases();
        var ids = new java.util.ArrayList<UUID>();
        for (var stage : Stage.values()) {
            var id = UUID.randomUUID(); ids.add(id);
            state.put(id,new ResidentHomeBases.Base("minecraft:overworld",new BlockPos(-123,72,401).asLong(),stage,false));
        }
        var temporary = UUID.randomUUID(); ids.add(temporary);
        state.put(temporary,new ResidentHomeBases.Base("minecraft:the_nether",new BlockPos(1,60,-10).asLong(),Stage.A,true));
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(state.writeNbt(new NbtCompound()),new DataOutputStream(bytes));
        var loaded = ResidentHomeBases.read(NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        for (var id : ids) assertEquals(state.base(id),loaded.base(id));
        assertTrue(state.isDirty());
        assertFalse(loaded.isDirty());
    }
    @Test void skipsMalformedEntriesAndLeavesValidResidentsIntact() {
        var state = new ResidentHomeBases(); var id = UUID.randomUUID();
        state.put(id,new ResidentHomeBases.Base("minecraft:overworld",0,Stage.B,false));
        var nbt = state.writeNbt(new NbtCompound()); var entries = nbt.getList("bases",10);
        var badStage = entries.getCompound(0).copy(); badStage.putUuid("resident",UUID.randomUUID()); badStage.putString("stage","FREE_LAND"); entries.add(badStage);
        var badDimension = entries.getCompound(0).copy(); badDimension.putUuid("resident",UUID.randomUUID()); badDimension.putString("dimension","invalid dimension"); entries.add(badDimension);
        entries.add(new NbtCompound());
        var loaded = ResidentHomeBases.read(nbt);
        assertEquals(state.base(id),loaded.base(id));
        assertEquals(1,loaded.writeNbt(new NbtCompound()).getList("bases",10).size());
    }
    @Test void offlineResidentsKeepTheirPersonalSpaceAndDimensionsDoNotOverlap() {
        var state = new ResidentHomeBases(); var id = UUID.randomUUID(); var other = UUID.randomUUID();
        state.put(id,new ResidentHomeBases.Base("minecraft:overworld",new BlockPos(8,64,8).asLong(),Stage.A,false));
        assertTrue(state.occupied(other,"minecraft:overworld",new BlockPos(12,64,12)));
        assertFalse(state.occupied(id,"minecraft:overworld",new BlockPos(12,64,12)));
        assertFalse(state.occupied(other,"minecraft:the_nether",new BlockPos(12,64,12)));
        state.put(id,new ResidentHomeBases.Base("minecraft:overworld",new BlockPos(8,64,8).asLong(),Stage.A,true));
        assertFalse(state.occupied(other,"minecraft:overworld",new BlockPos(12,64,12)));
    }
}
