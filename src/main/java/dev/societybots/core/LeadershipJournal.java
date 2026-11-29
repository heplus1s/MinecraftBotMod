package dev.societybots.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

/** World-local leadership practice. Keep one instance per world, on the server thread. */
public final class LeadershipJournal {
    private static final String MAGIC="societybots-leadership-v1";
    private static final int MAX=4096;
    private record Key(UUID resident,StaffTables.Seat seat) {}
    private final Path file;
    private final Map<Key,LeadershipTraining.Practice> entries=new LinkedHashMap<>();

    private LeadershipJournal(Path file) { this.file=file.toAbsolutePath(); }

    public static LeadershipJournal read(Path file) throws IOException {
        var journal=new LeadershipJournal(file);
        if(Files.notExists(file)) return journal;
        if(Files.size(file)>2_200_000) throw new IOException("oversized leadership journal");
        var lines=Files.readAllLines(file);
        if(lines.isEmpty() || !MAGIC.equals(lines.get(0)) || lines.size()>MAX+1)
            throw new IOException("invalid leadership journal");
        try {
            for(var line:lines.subList(1,lines.size())) {
                var cells=line.split("\t",-1);
                if(cells.length!=3) throw new IllegalArgumentException("leadership row");
                var key=new Key(UUID.fromString(cells[0]),StaffTables.Seat.valueOf(cells[1]));
                var receipts=new HashSet<UUID>();
                for(var raw:cells[2].split(",",-1)) {
                    if(!receipts.add(UUID.fromString(raw))) throw new IllegalArgumentException("duplicate practice receipt");
                }
                var practice=new LeadershipTraining.Practice(key.resident(),key.seat(),receipts);
                if(journal.entries.putIfAbsent(key,practice)!=null) throw new IllegalArgumentException("duplicate role");
            }
        } catch(IllegalArgumentException invalid) { throw new IOException("invalid leadership record",invalid); }
        return journal;
    }

    public LeadershipTraining.Practice practice(UUID resident,StaffTables.Seat seat) {
        var key=new Key(resident,seat);
        var current=entries.get(key);
        return current==null?new LeadershipTraining.Practice(resident,seat,Set.of()):current;
    }

    /** Not a network operation: the server adapter must attest authorization and actual completion. */
    public boolean credit(UUID resident,StaffTables.Seat seat,UUID actor,StaffTables.Seat duty,UUID receipt,
                          boolean verifiedCompletion) throws IOException {
        var key=new Key(resident,seat);
        var before=practice(resident,seat);
        var after=before.credit(actor,duty,receipt,verifiedCompletion);
        if(before==after) return false;
        if(entries.size()>=MAX && !entries.containsKey(key)) throw new IOException("leadership journal full");
        var proposed=new LinkedHashMap<>(entries);
        proposed.put(key,after);
        save(proposed);
        entries.put(key,after);
        return true;
    }

    private void save(Map<Key,LeadershipTraining.Practice> next) throws IOException {
        var body=new StringBuilder(MAGIC).append('\n');
        for(var p:next.values()) {
            body.append(p.resident()).append('\t').append(p.seat()).append('\t')
                    .append(String.join(",",p.receipts().stream().map(UUID::toString).sorted().toList())).append('\n');
        }
        var staged=Files.createTempFile(file.getParent(),"bot-leadership-",".tmp");
        try {
            Files.writeString(staged,body);
            try(var channel=FileChannel.open(staged,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(staged,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(staged); }
    }
}
