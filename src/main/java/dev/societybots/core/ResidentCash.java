package dev.societybots.core;

import java.util.*;

/** Pure small cash exchange planner; only consented live inventory handoffs may execute a plan. */
public final class ResidentCash {
    private ResidentCash() {}
    public static final int DEFAULT_LIMIT=100;
    public static final List<Integer> FACES=List.of(100,50,20,10,5,1);
    public record Wallet(Map<Integer,Integer> notes) {
        public Wallet {
            notes=Map.copyOf(notes);
            if(notes.entrySet().stream().anyMatch(e->!FACES.contains(e.getKey()) || e.getValue()<0 || e.getValue()>2304))
                throw new IllegalArgumentException("invalid cash sheet counts");
        }
        public int total() { return notes.entrySet().stream().mapToInt(e->e.getKey()*e.getValue()).sum(); }
    }
    public record Plan(Wallet tender, Wallet change) {
        public int net() { return tender.total()-change.total(); }
    }
    public record Offer(UUID id, UUID buyer, UUID seller, String item, int quantity,int price,
                        long expiresAt, Set<UUID> approvals) {
        public Offer {
            Objects.requireNonNull(id); Objects.requireNonNull(buyer); Objects.requireNonNull(seller);
            approvals=Set.copyOf(approvals);
            if(buyer.equals(seller) || item==null || !item.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+")
                    || quantity<1 || quantity>64 || price<1 || price>10_000
                    || approvals.stream().anyMatch(a->!buyer.equals(a) && !seller.equals(a)))
                throw new IllegalArgumentException("invalid cash offer");
        }
        public Offer accept(UUID actor, long tick) {
            if(tick>=expiresAt || !(buyer.equals(actor)||seller.equals(actor))) return this;
            var next=new HashSet<>(approvals); next.add(actor);
            return new Offer(id,buyer,seller,item,quantity,price,expiresAt,next);
        }
        public boolean ready(long tick) { return tick<expiresAt && approvals.contains(buyer) && approvals.contains(seller); }
    }
    public static boolean eligible(Employment.Scheme s) {
        return s==Employment.Scheme.INDEPENDENT || s==Employment.Scheme.WAGED;
    }
    /** Prefer exact payment; otherwise minimize overpayment, then the number of notes handled. */
    public static Optional<Plan> choose(int price,int limit,Wallet buyer,Wallet seller) {
        if(price<1 || limit<1 || limit>10_000 || price>limit) return Optional.empty();
        var pay=reachable(buyer,price+99);
        var refund=reachable(seller,99);
        for(int offset=0;offset<100;offset++) {
            int total=price+offset;
            if(pay[total]!=null && refund[offset]!=null)
                return Optional.of(new Plan(decode(pay[total]),decode(refund[offset])));
        }
        return Optional.empty();
    }
    /** Bounded amounts, bounded counts, no branching over arbitrary inventories or item payloads. */
    private static int[][] reachable(Wallet held,int max) {
        var dp=new int[max+1][];
        var fewest=new int[max+1];
        Arrays.fill(fewest,Integer.MAX_VALUE);
        dp[0]=new int[FACES.size()];
        fewest[0]=0;
        for(int i=0;i<FACES.size();i++) {
            int face=FACES.get(i);
            int count=Math.min(max/face,held.notes().getOrDefault(face,0));
            for(int batch=1;count>0;batch*=2) {
                int used=Math.min(batch,count), value=used*face;
                count-=used;
                for(int sum=max;sum>=value;sum--) if(dp[sum-value]!=null && fewest[sum-value]+used<fewest[sum]) {
                    dp[sum]=dp[sum-value].clone();
                    dp[sum][i]+=used;
                    fewest[sum]=fewest[sum-value]+used;
                }
            }
        }
        return dp;
    }
    private static Wallet decode(int[] counts) {
        var result=new HashMap<Integer,Integer>();
        for(int i=0;i<counts.length;i++) if(counts[i]!=0) result.put(FACES.get(i),counts[i]);
        return new Wallet(result);
    }
}
