package dev.societybots.core;

import java.util.*;

/** Intended for one server thread. Callers canonicalize resource keys across all use cases. */
public final class BotLeases {
    public record Resource(String dimension, int x, int y, int z) {
        public Resource { Objects.requireNonNull(dimension); }
    }
    public record Lease(Resource resource, UUID actor, UUID token, long issued, long duration) {
        private boolean current(long now) { long age=now-issued; return age>=0 && age<duration; }
    }
    private final Map<Resource,Lease> claims=new HashMap<>();
    public Optional<Lease> claim(Resource resource, UUID actor, long now, long duration) {
        Objects.requireNonNull(resource); Objects.requireNonNull(actor);
        if(duration <= 0) throw new IllegalArgumentException("invalid lease duration");
        claims.values().removeIf(l->!l.current(now));
        if(claims.containsKey(resource)) return Optional.empty();
        // One active work lease per actor; no lock chains or waiting on other Bots.
        if(claims.values().stream().anyMatch(l->l.actor().equals(actor))) return Optional.empty();
        var lease=new Lease(resource,actor,UUID.randomUUID(),now,duration);
        claims.put(resource,lease);
        return Optional.of(lease);
    }
    public boolean holds(Lease lease, UUID actor, long now) {
        return lease!=null && lease.actor().equals(actor) && lease.current(now) && lease.equals(claims.get(lease.resource()));
    }
    public boolean release(Lease lease, UUID actor) {
        return lease!=null && lease.actor().equals(actor) && claims.remove(lease.resource(),lease);
    }
}
