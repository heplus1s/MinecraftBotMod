package dev.societybots.core;

/** Per-order bookkeeping. Counts only committed chest-to-bot and bot-to-chest transfers. */
public final class TransitManifest {
    private int carried, delivered;

    public int carried() { return carried; }
    public int delivered() { return delivered; }

    public int pickupLimit(int remaining) {
        return carried == 0 && remaining > 0 ? Math.min(remaining, 64) : 0;
    }

    public void picked(int count, int remaining) {
        if (count < 1 || count > pickupLimit(remaining)) throw new IllegalArgumentException("pickup");
        carried=count;
    }

    public int deliveryLimit(int remaining) {
        return Math.max(0, Math.min(remaining, carried));
    }

    public void deposited(int count, int remaining) {
        if (count < 1 || count > deliveryLimit(remaining)) throw new IllegalArgumentException("delivery");
        delivered=Math.addExact(delivered,count);
        carried-=count;
    }
}
