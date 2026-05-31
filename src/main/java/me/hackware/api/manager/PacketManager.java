package me.hackware.api.manager;

import me.hackware.api.util.ServerTPSUtils;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

/**
 * Reusable packet rate-limiter.
 * <p>
 * Create one instance per limit category (interaction, mining, etc.) and
 * wire it to the appropriate {@link me.hackware.client.systems.modules.categories.client.PacketLimits}
 * settings. Modules consume the API to check budget and record usage.
 *
 * <h3>TPS sync</h3>
 * When a {@link SettingGroup tpsSyncGroup} is provided and toggled on,
 * the window duration is derived from server TPS instead of the fixed
 * millisecond setting:
 * <pre>windowMs = (tpsSyncDuration / currentTps) * 1000</pre>
 * This only activates when TPS drops below the configured threshold.
 */
public class PacketManager {

    private NumberSetting<Integer> durationSetting;
    private NumberSetting<Integer> limitSetting;
    private SettingGroup tpsSyncGroup;
    private NumberSetting<Integer> tpsSyncDuration;
    private NumberSetting<Double> tpsSyncThreshold;

    // ─── Window state ────────────────────────────────────────────

    private int packetsSent;
    private long windowStart = -1;

    // ─── Fluent configuration ────────────────────────────────────

    public PacketManager windowDuration(NumberSetting<Integer> durationSetting) {
        this.durationSetting = durationSetting;
        return this;
    }

    public PacketManager limit(NumberSetting<Integer> limitSetting) {
        this.limitSetting = limitSetting;
        return this;
    }

    public PacketManager tpsSyncGroup(SettingGroup tpsSyncGroup) {
        this.tpsSyncGroup = tpsSyncGroup;
        return this;
    }

    public PacketManager tpsSyncDuration(NumberSetting<Integer> tpsSyncDuration) {
        this.tpsSyncDuration = tpsSyncDuration;
        return this;
    }

    public PacketManager tpsSyncThreshold(NumberSetting<Double> tpsSyncThreshold) {
        this.tpsSyncThreshold = tpsSyncThreshold;
        return this;
    }

    // ─── Public API ──────────────────────────────────────────────

    /**
     * Check whether a packet can be sent. If {@code increment} is true and
     * the check passes, the usage counter is advanced.
     *
     * @return true if within budget
     */
    public boolean checkLimit(long timestamp, boolean increment) {
        long windowMs = getWindowDurationMs();
        int limit = limitSetting.get();

        boolean expired = windowStart == -1 || timestamp - windowStart >= windowMs;

        // Window expired — only reset state when actually consuming budget,
        // so read-only checks (canConsume) don't start a new window prematurely.
        if (expired) {
            if (!increment) return true;
            windowStart = timestamp;
            packetsSent = 0;
        }

        if (packetsSent >= limit) return false;
        if (increment) packetsSent++;
        return true;
    }

    /** Convenience — checks and increments. */
    public boolean tryConsume() {
        return checkLimit(System.currentTimeMillis(), true);
    }

    /** Convenience — checks without incrementing. */
    public boolean canConsume() {
        return checkLimit(System.currentTimeMillis(), false);
    }

    /** Returns packets remaining in the current window. */
    public int getRemaining() {
        long now = System.currentTimeMillis();
        long windowMs = getWindowDurationMs();
        if (windowStart == -1 || now - windowStart >= windowMs) {
            return limitSetting.get();
        }
        return Math.max(0, limitSetting.get() - packetsSent);
    }

    /** Returns packets sent in the current window (0 when idle/expired). */
    public int getPacketsSent() {
        long now = System.currentTimeMillis();
        long windowMs = getWindowDurationMs();
        if (windowStart == -1 || now - windowStart >= windowMs) {
            return 0;
        }
        return packetsSent;
    }

    /** Returns the max packets allowed per window. */
    public int getLimit() {
        return limitSetting.get();
    }

    /** Returns the start of the current window, or -1 if idle. */
    public long getWindowStart() {
        return windowStart;
    }

    /** Returns the remaining time in the current window in milliseconds. */
    public long getRemainingMs() {
        long windowMs = getWindowDurationMs();
        if (windowStart == -1 || getPacketsSent() == 0) return windowMs;
        long elapsed = System.currentTimeMillis() - windowStart;
        return Math.max(0, windowMs - elapsed);
    }

    /** Returns the remaining time in the current window in ticks (using server TPS). */
    public double getRemainingTicks() {
        double tps = ServerTPSUtils.get().getTps();
        if (tps <= 0) tps = 20;
        return getRemainingMs() / 1000.0 * tps;
    }

    /**
     * Returns the effective window duration in milliseconds,
     * accounting for TPS sync when active.
     */
    public long getWindowDurationMs() {
        if (isTpsSyncing()) {
            double tps = ServerTPSUtils.get().getTps();
            if (tps > 0) {
                return (long) ((tpsSyncDuration.get() / tps) * 1000.0);
            }
        }
        return durationSetting.get();
    }

    /** Returns the TPS-sync duration in ticks (only meaningful when TPS-syncing). */
    public int getTpsSyncDurationTicks() {
        return tpsSyncDuration != null ? tpsSyncDuration.get() : 0;
    }

    /**
     * Whether TPS sync is currently active: the group is toggled on
     * and server TPS is below the threshold.
     */
    public boolean isTpsSyncing() {
        if (tpsSyncGroup == null || !tpsSyncGroup.get()) return false;
        double tps = ServerTPSUtils.get().getTps();
        return tps > 0 && tps <= tpsSyncThreshold.get();
    }

    /** Whether TPS sync is configured (group is toggled on), regardless of current TPS. */
    public boolean isTpsSyncEnabled() {
        return tpsSyncGroup != null && tpsSyncGroup.get();
    }

    /** Resets the window state. */
    public void reset() {
        windowStart = -1;
        packetsSent = 0;
    }
}
