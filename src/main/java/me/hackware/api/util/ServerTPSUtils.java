package me.hackware.api.util;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.client.mixin.PlayerTabOverlayAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tracks server TPS (ticks per second) and local player ping.
 * <p>
 * Prefers values parsed from the tab-list header/footer (many servers
 * display TPS and ping there). Falls back to packet-based measurement
 * when tab-list text is absent.
 */
public class ServerTPSUtils {

    private static final ServerTPSUtils INSTANCE = new ServerTPSUtils();
    private static final Minecraft mc = Minecraft.getInstance();

    /** Number of samples for the rolling TPS average. */
    private static final int TPS_SAMPLES = 20;

    // ─── Tablist parsing patterns ────────────────────────────────

    /** Matches "19.7 TPS", "20,0 tps", etc. */
    private static final Pattern TPS_LEADING = Pattern.compile("(?i)(\\d+(?:[.,]\\d+)?)\\s*tps");
    /** Matches "TPS: 19.7", "tps 20.0", etc. */
    private static final Pattern TPS_TRAILING = Pattern.compile("(?i)tps[^\\d]*(\\d+(?:[.,]\\d+)?)");
    /** Matches "42ms", "42 ms" — avoids partial decimals like "50.12ms". */
    private static final Pattern PING_MS = Pattern.compile("(?i)(?<![.\\d])(\\d+)\\s*ms");
    /** Matches "10 ping", "10ping", etc. */
    private static final Pattern PING_LEADING = Pattern.compile("(?i)(?<![.\\d])(\\d+)\\s*ping");
    /** Matches "Ping: 42", "ping 42", etc. — rejects digits followed by letters (e.g. "17h"). */
    private static final Pattern PING_TRAILING = Pattern.compile("(?i)ping[^\\d]*(\\d+)(?![a-zA-Z])");
    /** Strips Minecraft §-formatting codes. */
    private static final Pattern MC_FORMATTING = Pattern.compile("\\u00A7[0-9A-FK-ORa-fk-or]");

    public static ServerTPSUtils get() { return INSTANCE; }

    private ServerTPSUtils() {}

    // ─── TPS state ───────────────────────────────────────────────

    private final long[] tickIntervals = new long[TPS_SAMPLES];
    private int tpsSampleIndex = 0;
    private int tpsSampleCount = 0;
    private long lastTimePacket = -1;

    // ─── Public API ──────────────────────────────────────────────

    /** Register event handlers. Call once during mod init. */
    public void init() {
        EventBus.get().register(this);
    }

    /**
     * Returns the estimated server TPS (0–20).
     * Prefers tab-list value if present, otherwise uses packet timing.
     */
    public double getTps() {
        // 1) Prefer tab-list TPS
        Double tabTps = parseTablistTps();
        if (tabTps != null) return Math.min(Math.max(tabTps, 0), 20.0);

        // 2) Fall back to packet-based measurement
        if (tpsSampleCount == 0) return 0;
        int count = Math.min(tpsSampleCount, TPS_SAMPLES);
        long sum = 0;
        for (int i = 0; i < count; i++) {
            sum += tickIntervals[i];
        }
        double avgMs = (double) sum / count;
        if (avgMs <= 0) return 20;
        double tps = 20_000.0 / avgMs;
        return Math.min(tps, 20.0);
    }

    /**
     * Returns the local player's ping in milliseconds.
     * Prefers tab-list value, then server-reported PlayerInfo latency.
     */
    public int getPing() {
        // 1) Prefer tab-list ping
        Integer tabPing = parseTablistPing();
        if (tabPing != null) return Math.max(tabPing, 0);

        // 2) Server-reported latency (from ClientboundPlayerInfoUpdatePacket)
        if (mc.player == null || mc.getConnection() == null) return -1;
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        if (info == null) return -1;
        return info.getLatency();
    }

    /** Resets all tracking (e.g. on disconnect / world change). */
    public void reset() {
        lastTimePacket = -1;
        tpsSampleIndex = 0;
        tpsSampleCount = 0;
    }

    // ─── Tab-list parsing ────────────────────────────────────────

    private Double parseTablistTps() {
        Component header = getTabHeader();
        Component footer = getTabFooter();
        Double h = extractTps(header);
        if (h != null) return h;
        return extractTps(footer);
    }

    private Integer parseTablistPing() {
        Component header = getTabHeader();
        Component footer = getTabFooter();
        Integer h = extractPing(header);
        if (h != null) return h;
        return extractPing(footer);
    }

    private Component getTabHeader() {
        if (mc.gui == null) return null;
        PlayerTabOverlay overlay = mc.gui.getTabList();
        if (overlay instanceof PlayerTabOverlayAccessor accessor) {
            return accessor.hackware$getHeader();
        }
        return null;
    }

    private Component getTabFooter() {
        if (mc.gui == null) return null;
        PlayerTabOverlay overlay = mc.gui.getTabList();
        if (overlay instanceof PlayerTabOverlayAccessor accessor) {
            return accessor.hackware$getFooter();
        }
        return null;
    }

    private Double extractTps(Component text) {
        if (text == null) return null;
        String raw = stripFormatting(text.getString());
        if (raw.isEmpty()) return null;

        Matcher m = TPS_LEADING.matcher(raw);
        if (m.find()) return safeParseDouble(m.group(1));

        m = TPS_TRAILING.matcher(raw);
        if (m.find()) return safeParseDouble(m.group(1));

        return null;
    }

    private Integer extractPing(Component text) {
        if (text == null) return null;
        String raw = stripFormatting(text.getString());
        if (raw.isEmpty()) return null;

        // "10 ping", "10ping", "118 ping"
        Matcher m = PING_LEADING.matcher(raw);
        if (m.find()) return safeParseInt(m.group(1));

        // "ping: 42", "ping 42"
        m = PING_TRAILING.matcher(raw);
        if (m.find()) return safeParseInt(m.group(1));

        // "42ms", "42 ms"
        m = PING_MS.matcher(raw);
        if (m.find()) return safeParseInt(m.group(1));

        return null;
    }

    private static Double safeParseDouble(String value) {
        try {
            return Double.parseDouble(value.replace(',', '.'));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Integer safeParseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String stripFormatting(String input) {
        return MC_FORMATTING.matcher(input).replaceAll("");
    }

    // ─── Event handlers ──────────────────────────────────────────

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (event.isReceive()) {
            if (event.getPacket() instanceof ClientboundSetTimePacket) {
                long now = System.nanoTime();
                if (lastTimePacket != -1) {
                    long deltaMs = (now - lastTimePacket) / 1_000_000;
                    tickIntervals[tpsSampleIndex] = deltaMs;
                    tpsSampleIndex = (tpsSampleIndex + 1) % TPS_SAMPLES;
                    if (tpsSampleCount < TPS_SAMPLES) tpsSampleCount++;
                }
                lastTimePacket = now;
            }
        }
    }
}
