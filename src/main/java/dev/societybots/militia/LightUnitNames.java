package dev.societybots.militia;

import java.io.IOException;
import java.util.*;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.PersistentState;

/** Names for unloaded units too, separate from the existing bank/employment ledger format. */
final class LightUnitNames extends PersistentState {
    private final Map<UUID, String> names = new HashMap<>();
    static LightUnitNames get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(
                LightUnitNames::read, LightUnitNames::new, "societybots-light-names");
    }
    String remember(UUID id, String saved) {
        String existing = names.get(id);
        if (existing != null) return existing;
        String name = LightNames.valid(saved) ? saved : LightNames.legacy(id);
        names.put(id, name); markDirty(); return name;
    }
    String create(UUID id, Collection<UUID> living) {
        if (names.containsKey(id)) return names.get(id);
        var occupied = new HashSet<String>();
        for (UUID other : living) if (!other.equals(id)) occupied.add(remember(other, ""));
        String name = LightNames.unused(id, occupied);
        names.put(id, name); markDirty(); return name;
    }
    static String name(MinecraftServer server, UUID id) { return get(server).remember(id, ""); }
    static String display(MinecraftServer server, LightUnitLedger.Unit unit) {
        return LightNames.display(name(server, unit.id()), unit.campaign().status(), unit.kind());
    }
    static String create(MinecraftServer server, UUID id) throws IOException {
        return get(server).create(id, LightUnitEconomy.book(server).entries().stream().map(LightUnitLedger.Unit::id).toList());
    }
    @Override public NbtCompound writeNbt(NbtCompound nbt) {
        var list = new NbtList();
        names.forEach((id, name) -> {
            var entry = new NbtCompound(); entry.putUuid("unit", id); entry.putString("name", name); list.add(entry);
        });
        nbt.put("names", list); return nbt;
    }
    static LightUnitNames read(NbtCompound nbt) {
        var state = new LightUnitNames(); var list = nbt.getList("names", 10);
        for (int i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            if (entry.containsUuid("unit") && LightNames.valid(entry.getString("name")))
                state.names.putIfAbsent(entry.getUuid("unit"), entry.getString("name"));
        }
        return state;
    }
}
