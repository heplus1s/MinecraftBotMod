package dev.societybots.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-bot provenance for real item pickup events; independent of inventory totals and job batches. */
public final class HarvestPickupLedger<T> {
    public record Credit<T>(T item, int count) {}
    private record Portion(int remaining, int expires) {}
    private record Drop<T>(T item, List<Portion> portions) {
        int remaining() {
            return portions.stream().mapToInt(Portion::remaining).sum();
        }
    }

    private final UUID owner;
    private final int capacity;
    private final int lifetime;
    private final Map<UUID, Drop<T>> drops = new LinkedHashMap<>();

    public HarvestPickupLedger(UUID owner, int capacity, int lifetime) {
        if (owner == null || capacity <= 0 || lifetime <= 0) throw new IllegalArgumentException();
        this.owner = owner;
        this.capacity = capacity;
        this.lifetime = lifetime;
    }

    public void track(UUID entity, T item, int count, int now) {
        expire(now);
        if (entity == null || item == null || count <= 0 || drops.containsKey(entity)) return;
        drops.put(entity, new Drop<>(item, new ArrayList<>(List.of(new Portion(count, now + lifetime)))));
        trim();
    }

    /** Called after insertion, before vanilla restores the count of a fully consumed stack. */
    public Credit<T> pickup(UUID picker, UUID entity, int before, int remaining, int now) {
        expire(now);
        Drop<T> drop = drops.get(entity);
        if (drop == null || before <= 0 || remaining < 0 || remaining >= before) return null;
        int consumed = Math.min(drop.remaining(), before - remaining);
        take(drop, consumed);
        take(drop, Math.max(0, drop.remaining() - remaining));
        if (drop.portions().isEmpty()) drops.remove(entity);
        // Other players consume provenance too, but never earn credit for this bot.
        return owner.equals(picker) ? new Credit<>(drop.item(), consumed) : null;
    }

    /** Move only tracked units when vanilla merges item entities, preserving the original lifetime. */
    public void merge(UUID target, UUID source, int moved, int sourceRemaining, int now) {
        expire(now);
        Drop<T> from = drops.get(source);
        if (from == null || target.equals(source) || moved <= 0 || sourceRemaining < 0) return;
        Drop<T> into = drops.get(target);
        if (into != null && !into.item().equals(from.item())) return;
        List<Portion> transferred = take(from, moved);
        take(from, Math.max(0, from.remaining() - sourceRemaining));
        if (from.portions().isEmpty()) drops.remove(source);
        if (into == null) drops.put(target, new Drop<>(from.item(), transferred));
        else into.portions().addAll(transferred);
        trim();
    }

    public void expire(int now) {
        drops.values().removeIf(drop -> {
            drop.portions().removeIf(portion -> now - portion.expires() >= 0);
            return drop.portions().isEmpty();
        });
    }

    public int size() {
        return drops.size();
    }

    private static List<Portion> take(Drop<?> drop, int count) {
        List<Portion> taken = new ArrayList<>();
        var portions = drop.portions().listIterator();
        while (portions.hasNext() && count > 0) {
            Portion portion = portions.next();
            int n = Math.min(count, portion.remaining());
            taken.add(new Portion(n, portion.expires()));
            if (n == portion.remaining()) portions.remove();
            else portions.set(new Portion(portion.remaining() - n, portion.expires()));
            count -= n;
        }
        return taken;
    }

    private void trim() {
        // Bound both UUIDs and provenance portions, including partial merges.
        int size = drops.values().stream().mapToInt(drop -> drop.portions().size()).sum();
        var oldest = drops.values().iterator();
        while (size > capacity && oldest.hasNext()) {
            size -= oldest.next().portions().size();
            oldest.remove();
        }
    }
}
