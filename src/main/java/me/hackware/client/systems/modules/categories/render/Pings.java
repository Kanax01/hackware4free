package me.hackware.client.systems.modules.categories.render;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Static ping storage. Rendering is handled by {@code IRC} directly.
 */
public final class Pings {

    private Pings() {}

    private static final long FADE_DURATION_MS = 10_000;
    private static final List<PingEntry> PINGS = new CopyOnWriteArrayList<>();

    public static void addPing(double x, double y, double z, String sender, String dimension, int durationSeconds) {
        PINGS.add(new PingEntry(x, y, z, sender, dimension, System.currentTimeMillis() + FADE_DURATION_MS));
    }

    public static List<PingEntry> getActivePings() { return PINGS; }

    public static void expireOld() {
        long now = System.currentTimeMillis();
        PINGS.removeIf(p -> now >= p.expireAt);
    }

    public static void clear() { PINGS.clear(); }

    public static class PingEntry {
        public final double x, y, z;
        public final String sender;
        public final String dimension;
        public final long expireAt;

        public PingEntry(double x, double y, double z, String sender, String dimension, long expireAt) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.sender = sender;
            this.dimension = dimension;
            this.expireAt = expireAt;
        }

        /** 1.0 → fully visible, fades linearly to 0.0 over 10 seconds. */
        public float getFade() {
            long remaining = expireAt - System.currentTimeMillis();
            if (remaining <= 0) return 0f;
            if (remaining >= FADE_DURATION_MS) return 1f;
            return remaining / (float) FADE_DURATION_MS;
        }
    }
}
