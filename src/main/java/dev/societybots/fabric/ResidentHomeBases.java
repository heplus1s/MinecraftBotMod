package dev.societybots.fabric;

import dev.societybots.core.HomeBasePolicy.Stage;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;

/** Global UUID identity, dimension-scoped coordinates. Reading NBT never touches a chunk. */
final class ResidentHomeBases extends PersistentState {
    record Base(String dimension, long position, Stage stage, boolean temporary) {
        Base {
            if (Identifier.tryParse(dimension) == null || stage == null) throw new IllegalArgumentException("home base");
        }
        BlockPos pos() { return BlockPos.fromLong(position); }
        Base stage(Stage next) { return new Base(dimension, position, next, temporary); }
    }
    private final Map<UUID, Base> bases = new HashMap<>();

    static ResidentHomeBases get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(
                ResidentHomeBases::read, ResidentHomeBases::new, "societybots-personal-bases");
    }
    Base base(UUID id) { return bases.get(id); }
    void put(UUID id, Base base) { bases.put(id, base); markDirty(); }
    boolean occupied(UUID resident, String dimension, BlockPos center) {
        return bases.entrySet().stream().anyMatch(entry -> !resident.equals(entry.getKey())
                && !entry.getValue().temporary() && entry.getValue().dimension().equals(dimension)
                && entry.getValue().pos().isWithinDistance(center, 16));
    }

    @Override public NbtCompound writeNbt(NbtCompound nbt) {
        var list = new NbtList();
        bases.forEach((id, base) -> {
            var entry = new NbtCompound();
            entry.putUuid("resident", id);
            entry.putString("dimension", base.dimension());
            entry.putLong("position", base.position());
            entry.putString("stage", base.stage().name());
            entry.putBoolean("temporary", base.temporary());
            list.add(entry);
        });
        nbt.put("bases", list);
        return nbt;
    }
    static ResidentHomeBases read(NbtCompound nbt) {
        var state = new ResidentHomeBases();
        var list = nbt.getList("bases", 10);
        for (int i = 0; i < Math.min(4096, list.size()); i++) {
            var entry = list.getCompound(i);
            if (!entry.containsUuid("resident") || !entry.contains("position", 4)) continue;
            try {
                state.bases.putIfAbsent(entry.getUuid("resident"), new Base(entry.getString("dimension"),
                        entry.getLong("position"), Stage.valueOf(entry.getString("stage")), entry.getBoolean("temporary")));
            } catch (IllegalArgumentException invalid) { /* Retain valid residents when one entry is corrupt. */ }
        }
        return state;
    }
}
