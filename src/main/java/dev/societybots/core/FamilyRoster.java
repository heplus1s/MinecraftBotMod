package dev.societybots.core;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Voluntary household membership for access selection only; never conveys payroll or ownership. */
public final class FamilyRoster {
    static final int LIMIT=4096;
    private final Path file;
    private final Map<UUID,UUID> memberToOwner=new LinkedHashMap<>();
    private FamilyRoster(Path file) { this.file=file.toAbsolutePath(); }
    public static FamilyRoster read(Path file) throws IOException {
        var roster=new FamilyRoster(file);
        if(Files.notExists(file)) return roster;
        if(Files.size(file)>400000) throw new IOException("household roster too large");
        var lines=Files.readAllLines(file);
        if(lines.isEmpty() || !lines.get(0).equals("societybots-family-v1") || lines.size()>LIMIT+1)
            throw new IOException("household roster header");
        try {
            for(var line:lines.subList(1,lines.size())) {
                var parts=line.split("\t",-1);
                if(parts.length!=2) throw new IllegalArgumentException("row");
                var member=UUID.fromString(parts[0]);
                var owner=UUID.fromString(parts[1]);
                if(member.equals(owner) || roster.memberToOwner.putIfAbsent(member,owner)!=null)
                    throw new IllegalArgumentException("duplicate member");
            }
        } catch(IllegalArgumentException invalid) { throw new IOException("invalid household roster",invalid); }
        return roster;
    }
    public boolean includes(UUID owner,UUID member) {
        return owner!=null && owner.equals(memberToOwner.get(member));
    }
    /** Call only once the invited member has accepted the specified owner's offer. */
    public boolean join(UUID owner,UUID member) {
        if(owner==null || member==null || owner.equals(member) || memberToOwner.size()>=LIMIT
                || memberToOwner.putIfAbsent(member,owner)!=null) return false;
        if(save()) return true;
        memberToOwner.remove(member); return false;
    }
    public boolean remove(UUID actor,UUID member) {
        var owner=memberToOwner.get(member);
        if(owner==null || !(owner.equals(actor) || member.equals(actor))) return false;
        memberToOwner.remove(member);
        if(save()) return true;
        memberToOwner.put(member,owner); return false;
    }
    private boolean save() {
        Path stage=null;
        try {
            var serialized=new StringBuilder("societybots-family-v1\n");
            memberToOwner.forEach((member,owner)->serialized.append(member).append('\t').append(owner).append('\n'));
            stage=Files.createTempFile(file.getParent(),"societybots-house-",".tmp");
            Files.writeString(stage,serialized);
            Files.move(stage,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch(IOException invalid) { return false; }
        finally { if(stage!=null) try { Files.deleteIfExists(stage); } catch(IOException ignored) { } }
    }
}
