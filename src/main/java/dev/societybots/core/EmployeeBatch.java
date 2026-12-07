package dev.societybots.core;

import java.util.*;

/** Bounded set operation shared by the employee screen and server adapters. */
public final class EmployeeBatch {
    private EmployeeBatch() {}
    public static final int MAX = 64;
    public enum Command { STANDBY, STOP, FARM, HAUL, SPECIALTY, RECALL, MANAGED_ON, MANAGED_OFF }
    public enum Outcome { APPLIED, SKIPPED, FAILED }
    public record Request(Command command, Set<UUID> employees, String site, String destination, String variant) {
        public Request {
            Objects.requireNonNull(command);
            employees = Collections.unmodifiableSet(new LinkedHashSet<>(employees));
            if (employees.isEmpty() || employees.size() > MAX || employees.contains(null)) throw new IllegalArgumentException("employee set");
            for (String s : List.of(site, destination, variant)) if (s.length() > 64) throw new IllegalArgumentException("batch field");
        }
    }
    public record Result(Command command, Map<UUID, Outcome> outcomes) {
        public Result { outcomes = Collections.unmodifiableMap(new LinkedHashMap<>(outcomes)); }
        public int count(Outcome outcome) { return (int) outcomes.values().stream().filter(outcome::equals).count(); }
        public int applied() { return count(Outcome.APPLIED); }
        public int skipped() { return count(Outcome.SKIPPED); }
        public int failed() { return count(Outcome.FAILED); }
    }
    public interface Port {
        boolean authorized(UUID employee);
        boolean apply(UUID employee, Request request);
    }
    public static Result execute(Request request, Port port) {
        var results = new LinkedHashMap<UUID, Outcome>();
        for (UUID id : request.employees()) {
            try { results.put(id, !port.authorized(id) ? Outcome.SKIPPED
                    : port.apply(id, request) ? Outcome.APPLIED : Outcome.FAILED); }
            catch (RuntimeException unavailable) { results.put(id, Outcome.FAILED); }
        }
        return new Result(request.command(), results);
    }
}
