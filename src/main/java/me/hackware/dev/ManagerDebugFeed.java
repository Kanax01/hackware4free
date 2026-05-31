package me.hackware.dev;

import me.hackware.client.BuildConstants;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Singleton ring buffer capturing RotationManager and SwapManager operations
 * for the Debug tab's Manager feed. Only active in dev builds.
 */
public final class ManagerDebugFeed {

    private static final ManagerDebugFeed INSTANCE = new ManagerDebugFeed();
    public static ManagerDebugFeed get() { return INSTANCE; }

    private ManagerDebugFeed() {}

    // ─── Config ───
    private static final int RING_SIZE = 8192;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    // ─── Ring buffer ───
    private final ManagerEntry[] ring = new ManagerEntry[RING_SIZE];
    private int writePos = 0;
    private int totalCount = 0;

    // ─── Logging API (called from managers) ───

    public void logRotation(String action, String moduleId, double priority, float yaw, float pitch, String mode) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        details.add("priority: " + String.format(Locale.US, "%.1f", priority));
        details.add("yaw: " + String.format(Locale.US, "%.2f", yaw));
        details.add("pitch: " + String.format(Locale.US, "%.2f", pitch));
        details.add("mode: " + mode);
        put(new ManagerEntry("Rotation", action, moduleId, System.currentTimeMillis(), details));
    }

    public void logRotationRelease(String moduleId) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        put(new ManagerEntry("Rotation", "release", moduleId, System.currentTimeMillis(), details));
    }

    public void logRotationExpired(String moduleId) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        put(new ManagerEntry("Rotation", "expired", moduleId, System.currentTimeMillis(), details));
    }

    public void logSilentDispatch(String moduleId, float yaw, float pitch, double x, double y, double z) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        details.add("yaw: " + String.format(Locale.US, "%.2f", yaw));
        details.add("pitch: " + String.format(Locale.US, "%.2f", pitch));
        details.add("pos: " + String.format(Locale.US, "%.1f, %.1f, %.1f", x, y, z));
        put(new ManagerEntry("Rotation", "silent-send", moduleId, System.currentTimeMillis(), details));
    }

    public void logSwapBegin(String moduleId, String item, String swapMode, boolean instant) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        details.add("item: " + item);
        details.add("mode: " + swapMode);
        details.add("instant: " + instant);
        put(new ManagerEntry("Swap", "begin", moduleId, System.currentTimeMillis(), details));
    }

    public void logSwapEnd(String moduleId, boolean instant) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("module: " + moduleId);
        details.add("instant: " + instant);
        put(new ManagerEntry("Swap", "end", moduleId, System.currentTimeMillis(), details));
    }

    public void logPlacement(String action, String caller, String item, String pos,
                             String hitPos, String hitSide, String neighbour, boolean airPlace) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("caller: " + caller);
        details.add("item: " + item);
        details.add("pos: " + pos);
        details.add("hitPos: " + hitPos);
        details.add("hitSide: " + hitSide);
        details.add("neighbour: " + neighbour);
        details.add("airPlace: " + airPlace);
        put(new ManagerEntry("Place", action, caller, System.currentTimeMillis(), details));
    }

    public void logPlacementBatch(String caller, String item, int count, int placed) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("caller: " + caller);
        details.add("item: " + item);
        details.add("requested: " + count);
        details.add("placed: " + placed);
        put(new ManagerEntry("Place", "batch", caller, System.currentTimeMillis(), details));
    }

    public void logMovement(String action, String caller, String info) {
        if (!BuildConstants.DEV_BUILD) return;
        List<String> details = new ArrayList<>();
        details.add("caller: " + caller);
        details.add(info);
        put(new ManagerEntry("Movement", action, caller, System.currentTimeMillis(), details));
    }

    public void logInteraction(String action, String caller, List<String> details) {
        if (!BuildConstants.DEV_BUILD) return;
        put(new ManagerEntry("Interaction", action, caller, System.currentTimeMillis(), details));
    }

    // ─── Ring buffer ops ───

    private synchronized void put(ManagerEntry entry) {
        ring[writePos] = entry;
        writePos = (writePos + 1) % RING_SIZE;
        totalCount++;
    }

    public synchronized List<ManagerEntry> getRecentEntries(int max) {
        int count = Math.min(Math.min(totalCount, RING_SIZE), max);
        List<ManagerEntry> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int idx = (writePos - 1 - i + RING_SIZE) % RING_SIZE;
            ManagerEntry e = ring[idx];
            if (e != null) result.add(e);
        }
        return result;
    }

    public synchronized void clear() {
        Arrays.fill(ring, null);
        writePos = 0;
        totalCount = 0;
    }

    // ─── Entry class ───

    public static final class ManagerEntry {
        public final String type;       // "Rotation" or "Swap"
        public final String action;     // "submit", "release", "expired", "silent-send", "begin", "end"
        public final String moduleId;
        public final long timestampMs;
        public final List<String> details;
        private final int id;
        private static int nextId = 0;

        public ManagerEntry(String type, String action, String moduleId, long timestampMs, List<String> details) {
            this.type = type;
            this.action = action;
            this.moduleId = moduleId;
            this.timestampMs = timestampMs;
            this.details = details != null ? details : Collections.emptyList();
            this.id = nextId++;
        }

        public int getId() { return id; }

        public String getTimeString() {
            return TIME_FMT.format(LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(timestampMs), ZoneId.systemDefault()));
        }

        public String getSummary() {
            return type.charAt(0) + " " + action + " [" + moduleId + "]";
        }
    }
}
