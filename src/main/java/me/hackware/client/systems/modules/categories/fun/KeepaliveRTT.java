package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;

/**
 * 13.5 — Keepalive RTT Micro-Timing.
 * Measures server tick delivery interval and player ping to detect sustained
 * latency increases that indicate a Folia region merge (another player approaching).
 * <p>
 * Uses ClientboundSetTimePacket (sent every tick) as a timing heartbeat plus
 * the player's own latency from the tab list to build a rolling average.
 */
public class KeepaliveRTT extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> sampleWindow = addSettings(
        new NumberSetting<>("Sample Window", "Number of samples for running average.", 20)
            .min(5).max(100).step(1));

    private final NumberSetting<Double> spikeThreshold = addSettings(
        new NumberSetting<>("Spike Threshold", "RTT increase ratio to report (e.g. 1.5 = 50% increase).", 1.4)
            .min(1.1).max(3.0).step(0.1));

    // Ring buffer for timing samples (ms between consecutive time packets)
    private long[] tickIntervals = new long[100];
    private int sampleIndex = 0;
    private int sampleCount = 0;
    private double baselineAvg = -1;
    private long lastTimePacketNanos = -1;

    public KeepaliveRTT() {
        super("KeepaliveRTT", "Detects region merges via tick delivery timing spikes (Folia).", Category.FUN);
    }

    @Override
    protected void onEnable() {
        sampleIndex = 0;
        sampleCount = 0;
        baselineAvg = -1;
        lastTimePacketNanos = -1;
    }

    @Override
    public String getInfoString() {
        if (baselineAvg < 0) return null;
        return String.format("%.1fms", baselineAvg);
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundSetTimePacket)) return;

        long now = System.nanoTime();
        if (lastTimePacketNanos > 0) {
            long intervalMs = (now - lastTimePacketNanos) / 1_000_000L;
            recordSample(intervalMs);
        }
        lastTimePacketNanos = now;
    }

    private void recordSample(long intervalMs) {
        int window = sampleWindow.get();
        tickIntervals[sampleIndex % window] = intervalMs;
        sampleIndex++;
        if (sampleCount < window) sampleCount++;

        // Only report every 20 samples to avoid spam
        if (sampleIndex % 20 != 0) return;

        double avg = computeAverage(window);

        // Also grab the player's tab-list ping for additional context
        int ping = -1;
        if (mc.player != null && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
            if (info != null) ping = info.getLatency();
        }

        String pingStr = ping >= 0 ? " &7ping=&b" + ping + "ms" : "";

        if (baselineAvg < 0 && sampleCount >= window) {
            baselineAvg = avg;
            info("rtt-baseline", "&7Tick interval baseline: &b" + String.format("%.1f", baselineAvg) + "ms" + pingStr);
            return;
        }

        if (baselineAvg > 0) {
            double ratio = avg / baselineAvg;
            if (ratio >= spikeThreshold.get()) {
                info("rtt-spike", "&c\u26A0 Tick interval spike: &f" + String.format("%.1f", avg) + "ms &7(baseline &b"
                    + String.format("%.1f", baselineAvg) + "ms&7, &c+" + String.format("%.0f", (ratio - 1) * 100)
                    + "%&7) — possible region merge" + pingStr);
            } else {
                info("rtt-current", "&7Tick interval: &b" + String.format("%.1f", avg) + "ms &7(baseline &b"
                    + String.format("%.1f", baselineAvg) + "ms&7)" + pingStr);
            }

            // Slowly adapt baseline
            baselineAvg = baselineAvg * 0.95 + avg * 0.05;
        }
    }

    private double computeAverage(int window) {
        int count = Math.min(sampleCount, window);
        if (count == 0) return 0;
        long sum = 0;
        for (int i = 0; i < count; i++) {
            sum += tickIntervals[i];
        }
        return (double) sum / count;
    }
}
