package dev.societybots.core;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

/** One instance per world; an unreadable ledger must not silently come up empty. */
public final class PayrollJournal implements Payroll.Journal {
    private static final String MAGIC="societybots-payroll-v1";
    static final int MAX=4096;
    private final Path file;
    private final Map<UUID,Payroll.State> records=new LinkedHashMap<>();
    private final Map<UUID,UUID> dismissalOwners=new LinkedHashMap<>();
    public enum Dismissal { READY, INELIGIBLE, PENDING_WAGE, WAGE_DUE }
    public record DismissalCleanup(UUID worker,UUID owner,UUID contract) {}
    private PayrollJournal(Path file) { this.file=file.toAbsolutePath(); }

    public static PayrollJournal read(Path file) throws IOException {
        var j=new PayrollJournal(file);
        if (Files.notExists(file)) return j;
        if (Files.size(file)>2_000_000) throw new IOException("oversized payroll journal");
        var lines=Files.readAllLines(file);
        if (lines.isEmpty() || !lines.get(0).equals(MAGIC) || lines.size()>MAX+1)
            throw new IOException("invalid payroll journal header");
        try {
            for (var line:lines.subList(1,lines.size())) {
                var row=line.split("\t",-1);
                if (row.length<10 || row.length>13) throw new IllegalArgumentException("invalid payroll row");
                var contract=UUID.fromString(row[0]);
                var worker=UUID.fromString(row[1]);
                var price=new WagePricing.ContractPrice(worker,row[4],new BigDecimal(row[5]),Long.parseLong(row[6]));
                var scheme=Employment.Scheme.valueOf(row[3]);
                var owner=row[2].isEmpty()?null:UUID.fromString(row[2]);
                int misses=Integer.parseInt(row[7]);
                if (scheme==Employment.Scheme.INDEPENDENT && misses!=0)
                    throw new IllegalArgumentException("independent payroll");
                var terms=misses>0?new Employment.Terms(price.wage(),price.interval(),misses):null;
                var pending=row[9].split(";",-1);
                if (pending.length!=2 && pending.length!=3) throw new IllegalArgumentException("invalid payroll status");
                var entry=new Employment(contract,worker,owner,scheme,terms,Long.parseLong(row[8]),Integer.parseInt(pending[0]));
                var reference=pending[1].isEmpty()?null:pending[1];
                var route=pending.length==3?Payroll.Channel.valueOf(pending[2]):
                        reference==null?null:Payroll.Channel.HOUSEHOLD_BANK;
                var job=row.length>=11 && !row[10].isEmpty()?BotOccupation.Profession.valueOf(row[10]):null;
                int attempt=0; long retry=0;
                if(row.length==12 || row.length==13 && !row[11].isEmpty()) {
                    var extra=row[11].split(";",-1);
                    if(extra.length!=2) throw new IllegalArgumentException("invalid payroll retry");
                    attempt=Integer.parseInt(extra[0]); retry=Long.parseLong(extra[1]);
                }
                var state=new Payroll.State(entry,price,reference,route,job,attempt,retry);
                if (j.records.putIfAbsent(worker,state)!=null) throw new IllegalArgumentException("duplicate worker");
                if(row.length==13) {
                    var releasedOwner=UUID.fromString(row[12]);
                    if(scheme!=Employment.Scheme.INDEPENDENT || releasedOwner.equals(worker) || job!=null)
                        throw new IllegalArgumentException("invalid dismissal cleanup");
                    j.dismissalOwners.put(worker,releasedOwner);
                }
            }
        } catch (IllegalArgumentException invalid) { throw new IOException("invalid payroll journal record",invalid); }
        return j;
    }
    public List<Payroll.State> entries() { return List.copyOf(records.values()); }
    /** Completed periods and previously attempted wages are protected. Pending results keep their original reference. */
    public static Dismissal dismissalStatus(Payroll.State state,UUID owner,long now) {
        if(state==null || owner==null || now<0 || state.agreement().scheme()!=Employment.Scheme.WAGED
                || !owner.equals(state.agreement().employer())) return Dismissal.INELIGIBLE;
        if(state.pending()!=null) return Dismissal.PENDING_WAGE;
        return state.attempt()>0 || state.agreement().due(now).isPresent()?Dismissal.WAGE_DUE:Dismissal.READY;
    }
    /** Release and queue bank/seat cleanup in one durable payroll transition. Caller authenticated the owner. */
    public boolean dismiss(Payroll.State expected,UUID owner,long now) {
        if(dismissalStatus(expected,owner,now)!=Dismissal.READY) return false;
        var e=expected.agreement();
        var worker=e.bot();
        if(dismissalOwners.containsKey(worker)) return false;
        var independent=new Employment(e.contractId(),worker,null,Employment.Scheme.INDEPENDENT,null,0,0);
        var next=new Payroll.State(independent,expected.price(),null);
        if(!records.replace(worker,expected,next)) return false;
        dismissalOwners.put(worker,owner);
        if(save()) return true;
        dismissalOwners.remove(worker);
        records.put(worker,expected);
        return false;
    }
    public boolean dismissalCleanupPending(UUID worker) { return dismissalOwners.containsKey(worker); }
    public List<DismissalCleanup> dismissalCleanups() {
        return dismissalOwners.entrySet().stream().map(e->new DismissalCleanup(e.getKey(),e.getValue(),
                records.get(e.getKey()).agreement().contractId())).toList();
    }
    public boolean finishDismissalCleanup(DismissalCleanup expected) {
        var current=records.get(expected.worker());
        if(current==null || current.agreement().scheme()!=Employment.Scheme.INDEPENDENT
                || !current.agreement().contractId().equals(expected.contract())
                || !dismissalOwners.remove(expected.worker(),expected.owner())) return false;
        if(save()) return true;
        dismissalOwners.put(expected.worker(),expected.owner());
        return false;
    }
    /** Caller must authenticate contract acceptance and authorization before creating a schedule. */
    public boolean add(Payroll.State state) {
        var worker=state.agreement().bot();
        if (state.pending()!=null || state.agreement().terms()==null
                || records.size()>=MAX || records.putIfAbsent(worker,state)!=null) return false;
        if (save()) return true;
        records.remove(worker); return false;
    }
    /** Rehire or buy out a released resident only if the same independent status is still current.
     * Eligibility, consent and any checkout receipt are validated by the calling transaction. */
    public boolean activateReleased(UUID expectedIndependentId, Payroll.State signed) {
        var e=signed.agreement();
        var prior=records.get(e.bot());
        if(prior==null || dismissalOwners.containsKey(e.bot()) || prior.agreement().scheme()!=Employment.Scheme.INDEPENDENT
                || !prior.agreement().contractId().equals(expectedIndependentId)
                || e.contractId().equals(expectedIndependentId) || e.terms()==null || signed.pending()!=null) return false;
        records.put(e.bot(),signed);
        if(save()) return true;
        records.put(e.bot(),prior);
        return false;
    }
    @Override public boolean replace(Payroll.State expected,Payroll.State next) {
        var worker=expected.agreement().bot();
        if (dismissalOwners.containsKey(worker) || !expected.price().equals(next.price())
                || !expected.agreement().contractId().equals(next.agreement().contractId())
                || (next.agreement().scheme()!=Employment.Scheme.INDEPENDENT && expected.signedJob()!=next.signedJob())
                || !records.replace(worker,expected,next)) return false;
        if (save()) return true;
        records.put(worker,expected); return false;
    }
    private boolean save() {
        Path stage=null;
        try {
            var body=new StringBuilder(MAGIC).append('\n');
            for (var s:records.values()) {
                var e=s.agreement();
                body.append(e.contractId()).append('\t').append(e.bot()).append('\t')
                        .append(e.employer()==null?"":e.employer()).append('\t').append(e.scheme()).append('\t')
                        .append(s.price().currency()).append('\t').append(s.price().wage().toPlainString()).append('\t')
                        .append(s.price().interval()).append('\t').append(e.terms()==null?0:e.terms().allowedMisses())
                        .append('\t').append(e.nextPeriod()).append('\t').append(e.consecutiveMisses()).append(';')
                        .append(s.pending()==null?"":s.pending());
                if (s.pendingChannel()!=null) body.append(';').append(s.pendingChannel());
                var dismissed=dismissalOwners.get(e.bot());
                if(s.signedJob()!=null || s.attempt()>0 || dismissed!=null) body.append('\t').append(s.signedJob()==null?"":s.signedJob().name());
                if(s.attempt()>0) body.append('\t').append(s.attempt()).append(';').append(s.retryAfter());
                if(dismissed!=null) body.append('\t').append('\t').append(dismissed);
                body.append('\n');
            }
            stage=Files.createTempFile(file.getParent(),"bot-payroll-",".tmp");
            Files.writeString(stage,body);
            try (var channel=FileChannel.open(stage,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(stage,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException unavailable) { return false; }
        finally { if(stage!=null) try { Files.deleteIfExists(stage); } catch(IOException ignored) { } }
    }
}
