package dev.societybots.core;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Game-money upkeep only. State must be durably recorded before Bank is allowed to post. */
public final class Provisioning {
    public enum Kind { FOOD, WORK_MATERIAL, EQUIPMENT }
    public enum Source { STOCK, CRAFT, REQUEST }
    public enum Receipt { PAID, DECLINED, UNKNOWN }
    public enum Stage { PENDING, PAID, DECLINED }
    public record Unit(UUID id, UUID owner, boolean military) {
        public Unit { Objects.requireNonNull(id); Objects.requireNonNull(owner); }
        public UUID treasury() { return wallet("unit",owner,id); }
    }
    public record Member(UUID id, UUID unit, BotOccupation role) {
        public Member {
            Objects.requireNonNull(id); Objects.requireNonNull(unit); Objects.requireNonNull(role);
        }
    }
    public record Need(UUID id, Unit unit, UUID resident, Kind kind, String item, int count) {
        public Need {
            Objects.requireNonNull(id); Objects.requireNonNull(unit); Objects.requireNonNull(resident);
            Objects.requireNonNull(kind);
            if(item==null || !item.matches("[a-z0-9_.-]{1,32}:[a-z0-9_/.-]{1,80}")
                    || count<1 || count>2304) throw new IllegalArgumentException("invalid item need");
        }
    }
    public record Posting(UUID key, Unit unit, UUID from, UUID to, BigInteger amount, Stage stage) {
        public Posting {
            Objects.requireNonNull(key); Objects.requireNonNull(unit); Objects.requireNonNull(from);
            Objects.requireNonNull(to); Objects.requireNonNull(stage);
            if(from.equals(to) || !validAmount(amount)
                    || !(from.equals(unit.owner()) && to.equals(unit.treasury()) || from.equals(unit.treasury())))
                throw new IllegalArgumentException("invalid funding movement");
        }
        public String reference() { return "societybots-upkeep:"+unit.id()+":"+key; }
        public boolean incoming() { return to.equals(unit.treasury()); }
        public Posting as(Stage next) { return new Posting(key,unit,from,to,amount,next); }
    }
    public interface Directory {
        /** Resolve once from current authoritative live contract, never from the model's text. */
        Optional<Member> active(UUID resident);
        /** Owner-configured cap from authoritative state, never supplied by the delegate. */
        default BigInteger delegationLimit(Unit unit, UUID manager) { return BigInteger.ZERO; }
    }
    public interface Journal {
        Optional<Need> need(UUID key);
        Optional<Posting> posting(UUID key);
        Collection<Posting> postings(Unit unit);
        /** Insert only if absent; return true only after durable write. */
        boolean open(Need need);
        boolean prepare(Posting posting);
        /** Compare-and-set the expected pending operation to its durable result. */
        boolean finish(Posting pending, Posting finished);
    }
    public interface Bank {
        /** Idempotent exact posting in central notes with the supplied stable reference. */
        Receipt transfer(Posting posting);
        /** Read only. An unrecorded or unreachable receipt is not proof of failure. */
        Receipt receipt(Posting posting);
    }

    private final Directory residents;
    private final Journal journal;
    private final Bank bank;
    public Provisioning(Directory residents, Journal journal, Bank bank) {
        this.residents=Objects.requireNonNull(residents); this.journal=Objects.requireNonNull(journal); this.bank=Objects.requireNonNull(bank);
    }
    public static Source source(int required,int stock,int craftable) {
        if(required<1 || stock<0 || craftable<0) throw new IllegalArgumentException("resource counts");
        return stock>=required?Source.STOCK:(long)stock+craftable>=required?Source.CRAFT:Source.REQUEST;
    }
    public boolean request(Need need, Member live, int stock, int craftable) {
        return live.id().equals(need.resident()) && eligible(need.unit(),live)
                && residents.active(live.id()).filter(live::equals).isPresent()
                && source(need.count(),stock,craftable)==Source.REQUEST && journal.open(need);
    }
    /** A manager is only a routing destination, not an authorization to debit anyone. */
    public Optional<UUID> recipient(Need n, UUID preferredManager) {
        var target=residents.active(n.resident()).filter(member->eligible(n.unit(),member)).orElse(null);
        if(target==null) return Optional.empty();
        if(preferredManager!=null && canAllocate(n.unit(),target,preferredManager)) return Optional.of(preferredManager);
        return Optional.of(n.unit().owner());
    }
    private boolean canAllocate(Unit unit, Member target, UUID actor) {
        var manager=residents.active(actor).orElse(null);
        if(manager==null || !manager.id().equals(actor) || !manager.role().managesFundsFor(unit.owner())) return false;
        return unit.military()?validAmount(residents.delegationLimit(unit,actor))
                :manager.role().mayDirect(target.role(),manager.unit(),target.unit()).orElse(null)
                        ==BotOccupation.Delegation.HOUSEHOLD_TASK;
    }
    public synchronized Receipt fund(Unit unit, UUID authenticatedOwner, UUID operation, BigInteger amount) {
        if(!unit.owner().equals(authenticatedOwner) || !validAmount(amount)) return Receipt.DECLINED;
        return submit(new Posting(operation,unit,unit.owner(),unit.treasury(),amount,Stage.PENDING));
    }
    /** Funding assistance only credits a purpose-bound resident wallet, never a delegate or an arbitrary recipient. */
    public synchronized Receipt allocate(UUID authenticatedActor, UUID request, BigInteger amount) {
        if(!validAmount(amount)) return Receipt.DECLINED;
        var need=journal.need(request).orElse(null);
        if(need==null) return Receipt.DECLINED;
        var target=residents.active(need.resident()).orElse(null);
        if(target==null || !eligible(need.unit(),target)) return Receipt.DECLINED;
        if(!need.unit().owner().equals(authenticatedActor)) {
            var limit=residents.delegationLimit(need.unit(),authenticatedActor);
            if(!canAllocate(need.unit(),target,authenticatedActor) || !validAmount(limit) || amount.compareTo(limit)>0)
                return Receipt.DECLINED;
        }
        var p=new Posting(request,need.unit(),need.unit().treasury(),wallet("member",need.unit().id(),need.resident()),amount,Stage.PENDING);
        var previous=journal.posting(request);
        if(previous.isEmpty() && available(need.unit()).compareTo(amount)<0) return Receipt.DECLINED;
        return submit(p);
    }
    public synchronized Receipt reconcile(Unit unit, UUID authenticatedOwner, UUID operation) {
        if(!unit.owner().equals(authenticatedOwner)) return Receipt.DECLINED;
        var existing=journal.posting(operation).filter(p->p.unit().equals(unit)).orElse(null);
        if(existing==null) return Receipt.DECLINED;
        return submit(existing.as(Stage.PENDING));
    }
    public BigInteger available(Unit unit) {
        var balance=BigInteger.ZERO;
        for(var p:journal.postings(unit)) {
            if(p.incoming() && p.stage()==Stage.PAID) balance=balance.add(p.amount());
            if(!p.incoming() && p.stage()!=Stage.DECLINED) balance=balance.subtract(p.amount());
        }
        return balance.max(BigInteger.ZERO);
    }
    private Receipt submit(Posting request) {
        var old=journal.posting(request.key()).orElse(null);
        if(old!=null) {
            if(!old.as(Stage.PENDING).equals(request)) return Receipt.DECLINED;
            return switch(old.stage()) {
                case PAID -> Receipt.PAID; case DECLINED -> Receipt.DECLINED;
                case PENDING -> settle(old,observe(old));
            };
        }
        if(!journal.prepare(request)) return Receipt.UNKNOWN;
        Receipt response;
        try { response=Objects.requireNonNull(bank.transfer(request)); }
        catch(RuntimeException ex) { response=Receipt.UNKNOWN; }
        return settle(request,response);
    }
    private Receipt observe(Posting pending) {
        try { return Objects.requireNonNull(bank.receipt(pending)); }
        catch(RuntimeException ex) { return Receipt.UNKNOWN; }
    }
    private Receipt settle(Posting pending,Receipt receipt) {
        if(receipt==Receipt.UNKNOWN) return receipt;
        return journal.finish(pending,pending.as(receipt==Receipt.PAID?Stage.PAID:Stage.DECLINED))
                ?receipt:Receipt.UNKNOWN;
    }
    private static boolean eligible(Unit unit, Member member) {
        return member.unit().equals(unit.id()) && unit.owner().equals(member.role().controller())
                && member.role().contract()==Employment.Scheme.BUYOUT
                && (unit.military()?member.role().profession().enlisted()
                    :!member.role().profession().military() && member.role().labor()==BotOccupation.Labor.OWNED_LABOR);
    }
    private static UUID wallet(String kind,UUID from,UUID to) {
        return UUID.nameUUIDFromBytes(("societybots-upkeep:"+kind+":"+from+":"+to).getBytes(StandardCharsets.UTF_8));
    }
    private static boolean validAmount(BigInteger amount) {
        return amount!=null && amount.signum()>0 && amount.compareTo(BigInteger.valueOf(1_000_000_000))<=0;
    }
}
