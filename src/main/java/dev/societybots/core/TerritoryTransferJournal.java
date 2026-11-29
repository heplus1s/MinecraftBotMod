package dev.societybots.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Durable pre-transfer fence. A row is removed only after confirmed ownership AND job cleanup. */
public final class TerritoryTransferJournal {
    private static final String HEADER = "societybots-territory-work-fence-v1";
    private final Path path;
    private final Map<Parcel, Change> pending = new HashMap<>();
    private final Map<Binding, Completion> invalidations = new HashMap<>();
    private long epoch;
    private record Binding(Parcel parcel, UUID owner) {}
    private record Completion(long epoch, UUID winner, UUID operation) {}

    public record Parcel(String dimension, int chunkX, int chunkZ) {
        public Parcel {
            if (dimension == null || !dimension.matches("[a-z0-9_.-]+:[a-z0-9/_.-]+"))
                throw new IllegalArgumentException("Invalid dimension");
        }
    }

    public record Change(Parcel parcel, UUID oldOwner, UUID winner, UUID operation) {
        public Change {
            Objects.requireNonNull(parcel);
            Objects.requireNonNull(oldOwner);
            Objects.requireNonNull(winner);
            Objects.requireNonNull(operation);
            if (oldOwner.equals(winner)) throw new IllegalArgumentException("Unchanged owner");
        }
    }

    private TerritoryTransferJournal(Path path) { this.path = path.toAbsolutePath(); }

    public static TerritoryTransferJournal read(Path path) throws IOException {
        TerritoryTransferJournal journal = new TerritoryTransferJournal(path);
        if (Files.notExists(path)) return journal;
        if (Files.size(path) > 32_000_000) throw new IOException("Territory fence is too large");
        List<String> rows = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (rows.isEmpty() || !HEADER.equals(rows.get(0))) throw new IOException("Unknown territory fence format");
        try {
            if (rows.size() < 2) throw new IllegalArgumentException("Missing transfer generation");
            journal.epoch = Long.parseLong(rows.get(1));
            if (journal.epoch < 0) throw new IllegalArgumentException("Negative transfer generation");
            for (String row : rows.subList(2, rows.size())) {
                String[] f = row.split("\t", -1);
                if (f.length < 6) throw new IllegalArgumentException("Bad record");
                Parcel parcel = new Parcel(f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]));
                UUID owner = UUID.fromString(f[4]);
                if ("P".equals(f[0]) && f.length == 7) {
                    Change change = new Change(parcel, owner, UUID.fromString(f[5]), UUID.fromString(f[6]));
                    if (journal.pending.putIfAbsent(parcel, change) != null) throw new IllegalArgumentException("Duplicate parcel");
                } else if ("I".equals(f[0]) && f.length == 8) {
                    long version = Long.parseLong(f[5]);
                    if (version <= 0 || version > journal.epoch
                            || journal.invalidations.putIfAbsent(new Binding(parcel, owner), new Completion(version, UUID.fromString(f[6]), UUID.fromString(f[7]))) != null)
                        throw new IllegalArgumentException("Invalid tombstone");
                } else throw new IllegalArgumentException("Unknown record");
            }
        } catch (RuntimeException ex) {
            throw new IOException("Invalid territory fence", ex);
        }
        return journal;
    }

    public List<Change> pending() { return List.copyOf(pending.values()); }

    public boolean fenced(Parcel parcel, UUID owner) {
        Change row = pending.get(parcel);
        return row != null && (row.oldOwner.equals(owner) || row.winner.equals(owner));
    }

    public long epoch() { return epoch; }

    public boolean revoked(Parcel parcel, UUID owner, long bindingEpoch) {
        Completion tombstone = invalidations.get(new Binding(parcel, owner));
        return bindingEpoch < 0 || bindingEpoch > epoch || (tombstone != null && tombstone.epoch > bindingEpoch);
    }

    public boolean completed(Change change) {
        Completion tombstone = invalidations.get(new Binding(change.parcel, change.oldOwner));
        return tombstone != null && tombstone.winner.equals(change.winner) && tombstone.operation.equals(change.operation);
    }

    public boolean invalidated(Parcel parcel, UUID owner, long bindingEpoch) {
        return fenced(parcel, owner) || revoked(parcel, owner, bindingEpoch);
    }

    public boolean matches(Change row) { return row.equals(pending.get(row.parcel)); }

    public boolean stage(Change row) throws IOException {
        if (pending.containsKey(row.parcel)) return matches(row);
        if (completed(row)) return false;
        if (pending.size() >= 1024 || pending.values().stream().anyMatch(other -> other.operation.equals(row.operation))) return false;
        Map<Parcel, Change> next = new HashMap<>(pending);
        next.put(row.parcel, row);
        write(next, invalidations, epoch);
        pending.put(row.parcel, row);
        return true;
    }

    public boolean finish(Change row) throws IOException {
        if (!matches(row)) return false;
        Map<Parcel, Change> next = new HashMap<>(pending);
        next.remove(row.parcel);
        Map<Binding, Completion> nextInvalidations = new HashMap<>(invalidations);
        long nextEpoch = Math.addExact(epoch, 1);
        Completion done = new Completion(nextEpoch, row.winner, row.operation);
        nextInvalidations.put(new Binding(row.parcel, row.oldOwner), done);
        write(next, nextInvalidations, nextEpoch);
        pending.remove(row.parcel);
        invalidations.put(new Binding(row.parcel, row.oldOwner), done);
        epoch = nextEpoch;
        return true;
    }

    public boolean abort(Change row) throws IOException {
        if (!matches(row)) return false;
        Map<Parcel, Change> next = new HashMap<>(pending);
        next.remove(row.parcel);
        write(next, invalidations, epoch);
        pending.remove(row.parcel);
        return true;
    }

    private static Comparator<Parcel> parcelOrder() {
        return Comparator.comparing(Parcel::dimension).thenComparingInt(Parcel::chunkX).thenComparingInt(Parcel::chunkZ);
    }

    private static String key(Parcel parcel) {
        return parcel.dimension + "\t" + parcel.chunkX + "\t" + parcel.chunkZ;
    }

    private void write(Map<Parcel, Change> next, Map<Binding, Completion> nextInvalidations, long nextEpoch) throws IOException {
        StringBuilder data = new StringBuilder(HEADER).append('\n').append(nextEpoch).append('\n');
        next.values().stream().sorted(Comparator.comparing(Change::parcel, parcelOrder())).forEach(c ->
                data.append("P\t").append(key(c.parcel)).append('\t').append(c.oldOwner).append('\t')
                    .append(c.winner).append('\t').append(c.operation).append('\n'));
        nextInvalidations.entrySet().stream().sorted(Map.Entry.comparingByKey(
                Comparator.comparing(Binding::parcel, parcelOrder()).thenComparing(Binding::owner))).forEach(e ->
                data.append("I\t").append(key(e.getKey().parcel)).append('\t').append(e.getKey().owner)
                    .append('\t').append(e.getValue().epoch).append('\t').append(e.getValue().winner)
                    .append('\t').append(e.getValue().operation).append('\n'));
        if (data.length() >= 32_000_000) throw new IOException("Territory fence capacity reached");
        Path temp = Files.createTempFile(path.getParent(), ".territory-fence-", ".tmp");
        try {
            Files.writeString(temp, data, StandardCharsets.UTF_8);
            try (FileChannel file = FileChannel.open(temp, StandardOpenOption.WRITE)) { file.force(true); }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
