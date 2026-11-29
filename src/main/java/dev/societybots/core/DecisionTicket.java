package dev.societybots.core;

import java.util.*;
import java.util.regex.Pattern;

/** Model selects a choice issued by the server, never a destination or an executable command. */
public final class DecisionTicket {
    private static final Pattern REPLY = Pattern.compile(
            "\\s*\\{\\s*\"request_id\"\\s*:\\s*\"([a-f0-9-]{36})\"\\s*,\\s*\"choice_id\"\\s*:\\s*\"([a-z0-9_]{1,24})\"\\s*}\\s*");
    private static final Pattern REVERSED = Pattern.compile(
            "\\s*\\{\\s*\"choice_id\"\\s*:\\s*\"([a-z0-9_]{1,24})\"\\s*,\\s*\"request_id\"\\s*:\\s*\"([a-f0-9-]{36})\"\\s*}\\s*");
    private final UUID id = UUID.randomUUID();
    private final UUID actor;
    private final long revision, issued, ttl;
    private final Set<String> choices;
    private boolean used;
    public DecisionTicket(UUID actor, long revision, long now, long ttl, Set<String> choices) {
        this.actor = Objects.requireNonNull(actor);
        this.revision = revision;
        this.issued = now;
        if(ttl <= 0 || choices.isEmpty() || choices.size()>16
                || choices.stream().anyMatch(c->!c.matches("[a-z0-9_]{1,24}")))
            throw new IllegalArgumentException("invalid decision limits");
        this.ttl=ttl; this.choices=Set.copyOf(choices);
    }
    public UUID id() { return id; }
    public Optional<String> take(String raw, UUID currentActor, long currentRevision, long now) {
        if (used || !actor.equals(currentActor)) return Optional.empty();
        used=true;
        long age=now-issued;
        if (raw==null || raw.length()>256 || revision!=currentRevision || age<0 || age>=ttl) return Optional.empty();
        var m=REPLY.matcher(raw);
        if(m.matches()) return select(m.group(1),m.group(2));
        m=REVERSED.matcher(raw);
        return m.matches()?select(m.group(2),m.group(1)):Optional.empty();
    }
    private Optional<String> select(String request,String choice) {
        return id.toString().equals(request)&&choices.contains(choice)?Optional.of(choice):Optional.empty();
    }
}
