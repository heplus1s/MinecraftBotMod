package dev.societybots.core;

import java.io.*;
import java.math.BigInteger;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

/** One instance per world, on the server thread. Corrupt input never falls back to an empty journal. */
public final class UpkeepJournal implements Provisioning.Journal {
    private static final int FORMAT=0x53425531;
    private static final int MAX=8_192;
    private final Path file;
    private final Map<UUID,Provisioning.Need> needs=new LinkedHashMap<>();
    private final Map<UUID,Provisioning.Posting> postings=new LinkedHashMap<>();
    private UpkeepJournal(Path file){ this.file=file.toAbsolutePath(); }
    public static UpkeepJournal read(Path file) throws IOException {
        var journal=new UpkeepJournal(file);
        if(Files.notExists(file)) return journal;
        if(Files.size(file)>4_000_000) throw new IOException("upkeep journal too large");
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if(in.readInt()!=FORMAT) throw new IOException("invalid journal format");
            for(int i=0,n=size(in);i<n;i++) {
                var key=uuid(in);
                var need=new Provisioning.Need(key,unit(in),uuid(in),Provisioning.Kind.valueOf(in.readUTF()),in.readUTF(),in.readInt());
                if(journal.needs.putIfAbsent(key,need)!=null) throw new IOException("duplicate need");
            }
            for(int i=0,n=size(in);i<n;i++) {
                var key=uuid(in);
                var p=new Provisioning.Posting(key,unit(in),uuid(in),uuid(in),
                        new BigInteger(in.readUTF()),Provisioning.Stage.valueOf(in.readUTF()));
                var need=journal.needs.get(key);
                if(journal.postings.putIfAbsent(key,p)!=null || (p.incoming()?need!=null:
                        need==null || !need.unit().equals(p.unit()))) throw new IOException("invalid journal posting");
            }
            if(in.read()!=-1) throw new IOException("trailing journal data");
        } catch(IllegalArgumentException ex) { throw new IOException("invalid journal data",ex); }
        return journal;
    }
    @Override public Optional<Provisioning.Need> need(UUID id) { return Optional.ofNullable(needs.get(id)); }
    @Override public Optional<Provisioning.Posting> posting(UUID id) { return Optional.ofNullable(postings.get(id)); }
    @Override public Collection<Provisioning.Posting> postings(Provisioning.Unit unit) {
        return postings.values().stream().filter(p->p.unit().equals(unit)).toList();
    }
    @Override public boolean open(Provisioning.Need need) {
        if(needs.size()>=MAX || postings.containsKey(need.id()) || needs.putIfAbsent(need.id(),need)!=null) return false;
        if(save()) return true;
        needs.remove(need.id()); return false;
    }
    @Override public boolean prepare(Provisioning.Posting p) {
        var need=needs.get(p.key());
        if(postings.size()>=MAX || p.stage()!=Provisioning.Stage.PENDING
                || (p.incoming()?need!=null:need==null || !p.unit().equals(need.unit()))
                || postings.putIfAbsent(p.key(),p)!=null) return false;
        if(save()) return true;
        postings.remove(p.key()); return false;
    }
    @Override public boolean finish(Provisioning.Posting pending, Provisioning.Posting finished) {
        if(pending.stage()!=Provisioning.Stage.PENDING || finished.stage()==Provisioning.Stage.PENDING
                || !pending.as(finished.stage()).equals(finished) || !postings.replace(pending.key(),pending,finished)) return false;
        if(save()) return true;
        postings.put(pending.key(),pending); return false;
    }
    private boolean save() {
        Path temp=null;
        try {
            temp=Files.createTempFile(file.getParent(),"bot-upkeep-",".tmp");
            try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(FORMAT);
                out.writeInt(needs.size());
                for(var n:needs.values()) {
                    uuid(out,n.id()); unit(out,n.unit()); uuid(out,n.resident());
                    out.writeUTF(n.kind().name()); out.writeUTF(n.item()); out.writeInt(n.count());
                }
                out.writeInt(postings.size());
                for(var p:postings.values()) {
                    uuid(out,p.key()); unit(out,p.unit()); uuid(out,p.from()); uuid(out,p.to());
                    out.writeUTF(p.amount().toString()); out.writeUTF(p.stage().name());
                }
            }
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
            Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch(IOException failure) { return false; }
        finally { if(temp!=null) try { Files.deleteIfExists(temp); } catch(IOException ignored) { } }
    }
    private static int size(DataInputStream in) throws IOException {
        int v=in.readInt(); if(v<0 || v>MAX) throw new IOException("invalid record count"); return v;
    }
    private static UUID uuid(DataInputStream in) throws IOException { return new UUID(in.readLong(),in.readLong()); }
    private static void uuid(DataOutputStream out,UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits());
    }
    private static Provisioning.Unit unit(DataInputStream in) throws IOException {
        return new Provisioning.Unit(uuid(in),uuid(in),in.readBoolean());
    }
    private static void unit(DataOutputStream out,Provisioning.Unit unit) throws IOException {
        uuid(out,unit.id()); uuid(out,unit.owner()); out.writeBoolean(unit.military());
    }
}
