package dev.societybots.core;

import dev.societybots.core.TerritoryTransferJournal.Change;
import dev.societybots.core.TerritoryTransferJournal.Parcel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class TerritoryTransferJournalTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("bot-territory-fence-test");
        Path path = directory.resolve("work-fences.tsv");
        try {
            UUID a = UUID.randomUUID(), b = UUID.randomUUID(), unrelated = UUID.randomUUID();
            Parcel overworld = new Parcel("minecraft:overworld", -7, 8);
            Parcel nether = new Parcel("minecraft:the_nether", -7, 8);
            Change first = new Change(overworld, a, b, UUID.randomUUID());
            Change second = new Change(overworld, b, a, UUID.randomUUID());
            TerritoryTransferJournal state = TerritoryTransferJournal.read(path);
            check(state.epoch() == 0 && state.stage(first));
            state = TerritoryTransferJournal.read(path);
            check(state.stage(first) && state.fenced(overworld, a) && state.fenced(overworld, b));
            check(!state.fenced(nether, a) && !state.fenced(overworld, unrelated));
            check(!state.stage(second) && !state.revoked(overworld, a, 0));
            check(state.abort(first) && state.epoch() == 0 && !state.invalidated(overworld, a, 0));
            check(state.stage(first) && state.finish(first));
            state = TerritoryTransferJournal.read(path);
            check(state.completed(first) && !state.stage(first) && state.epoch() == 1);
            check(state.revoked(overworld, a, 0) && !state.revoked(overworld, b, 0));
            check(!state.revoked(nether, a, 0));
            check(state.stage(second) && state.finish(second));
            state = TerritoryTransferJournal.read(path);
            check(state.completed(second) && state.epoch() == 2);
            check(state.revoked(overworld, a, 0) && !state.invalidated(overworld, a, 2));
            check(state.revoked(overworld, b, 1) && !state.invalidated(overworld, b, 2));
            Files.writeString(path, "not a fence");
            try { TerritoryTransferJournal.read(path); throw new AssertionError("Accepted corrupt state"); }
            catch (java.io.IOException expected) {}
            System.out.println("TERRITORIAL_WORK_DURABLE_FENCE_PASS");
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(directory);
        }
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
