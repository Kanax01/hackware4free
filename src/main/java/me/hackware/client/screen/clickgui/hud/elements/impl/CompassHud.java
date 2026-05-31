package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.EnumNames;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

/**
 * Fortnite-style horizontal compass. Centered marker shows current heading;
 * cardinal labels (N/NE/E/SE/S/SW/W/NW) and degree numbers slide across as the
 * player rotates.
 */
public class CompassHud extends HudElement {

    private static final String[] CARDINALS = { "N", "NE", "E", "SE", "S", "SW", "W", "NW" };

    // ─── Settings ───
    private int barWidth = 320;
    private float fov = 135f;            // degrees of bearing shown across the bar
    private boolean showCardinals = true;
    private boolean showNumbers = true;
    private boolean showHeading = true;
    private boolean showBackground = false;
    private float cardinalScale = 1.5f;
    private int textColor = 0xFFFFFFFF;
    private int cardinalColor = 0xFFFFFFFF;
    private int numberColor = 0xFFBBBBBB;
    private int tickColor = 0xFFFFFFFF;
    private int markerColor = 0xFFFFFFFF;
    private int headingColor = 0xFFFFFFFF;
    private int backgroundColor = 0x00000000;

    public CompassHud() {
        super("compass", 0, 4, Anchor.TOP_CENTER);
        loadSettings();
    }

    public CompassHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY, Anchor.TOP_CENTER);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        Object bw = cfg.getHudSetting(key("barWidth"), null);
        if (bw instanceof Number n) barWidth = Math.max(60, Math.min(600, n.intValue()));
        Object f = cfg.getHudSetting(key("fov"), null);
        if (f instanceof Number n) fov = Math.max(30f, Math.min(360f, n.floatValue()));
        Object sc = cfg.getHudSetting(key("showCardinals"), null);
        if (sc instanceof Boolean b) showCardinals = b;
        Object sn = cfg.getHudSetting(key("showNumbers"), null);
        if (sn instanceof Boolean b) showNumbers = b;
        Object sh = cfg.getHudSetting(key("showHeading"), null);
        if (sh instanceof Boolean b) showHeading = b;
        Object sb = cfg.getHudSetting(key("showBackground"), null);
        if (sb instanceof Boolean b) showBackground = b;
        Object cs = cfg.getHudSetting(key("cardinalScale"), null);
        if (cs instanceof Number n) cardinalScale = Math.max(0.5f, Math.min(3f, n.floatValue()));
        textColor      = loadHex(cfg, "textColor",       textColor);
        cardinalColor  = loadHex(cfg, "cardinalColor",   cardinalColor);
        numberColor    = loadHex(cfg, "numberColor",     numberColor);
        tickColor      = loadHex(cfg, "tickColor",       tickColor);
        markerColor    = loadHex(cfg, "markerColor",     markerColor);
        headingColor   = loadHex(cfg, "headingColor",    headingColor);
        backgroundColor = loadHexA(cfg, "backgroundColor", backgroundColor);
    }

    private int loadHex(ConfigManager cfg, String name, int fallback) {
        Object v = cfg.getHudSetting(key(name), null);
        if (v instanceof String s && !s.isEmpty()) {
            try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private int loadHexA(ConfigManager cfg, String name, int fallback) {
        Object v = cfg.getHudSetting(key(name), null);
        if (v instanceof String s && !s.isEmpty()) {
            try {
                long raw = Long.parseLong(s, 16);
                if (s.length() <= 6) return 0xFF000000 | (int) raw;
                return (int) raw;
            } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Public getters/setters for properties panel ───

    public int getBarWidth() { return barWidth; }
    public void setBarWidth(int v) {
        barWidth = Math.max(60, Math.min(600, v));
        save("barWidth", barWidth);
    }

    public float getFov() { return fov; }
    public void setFov(float v) {
        fov = Math.max(30f, Math.min(360f, v));
        save("fov", fov);
    }

    public boolean isShowCardinals() { return showCardinals; }
    public void setShowCardinals(boolean v) { showCardinals = v; save("showCardinals", v); }

    public boolean isShowNumbers() { return showNumbers; }
    public void setShowNumbers(boolean v) { showNumbers = v; save("showNumbers", v); }

    public boolean isShowHeading() { return showHeading; }
    public void setShowHeading(boolean v) { showHeading = v; save("showHeading", v); }

    public boolean isShowBackground() { return showBackground; }
    public void setShowBackground(boolean v) { showBackground = v; save("showBackground", v); }

    public float getCardinalScale() { return cardinalScale; }
    public void setCardinalScale(float v) {
        cardinalScale = Math.max(0.5f, Math.min(3f, v));
        save("cardinalScale", cardinalScale);
    }

    public int getTextColor() { return textColor; }
    public void setTextColor(int v) { textColor = v; save("textColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getCardinalColor() { return cardinalColor; }
    public void setCardinalColor(int v) { cardinalColor = v; save("cardinalColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getNumberColor() { return numberColor; }
    public void setNumberColor(int v) { numberColor = v; save("numberColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getTickColor() { return tickColor; }
    public void setTickColor(int v) { tickColor = v; save("tickColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getMarkerColor() { return markerColor; }
    public void setMarkerColor(int v) { markerColor = v; save("markerColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getHeadingColor() { return headingColor; }
    public void setHeadingColor(int v) { headingColor = v; save("headingColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getBackgroundColor() { return backgroundColor; }
    public void setBackgroundColor(int v) { backgroundColor = v; save("backgroundColor", String.format("%08X", v)); }

    // ─── Sizing ───

    @Override
    protected void updateSize(Font font) {
        width = barWidth;
        int headingH = showHeading ? font.lineHeight : 0;
        int markerH = 3;
        int tickH = 3;
        int labelH = (showCardinals || showNumbers) ? Math.round(font.lineHeight * Math.max(1f, cardinalScale)) : 0;
        height = headingH + markerH + tickH + 1 + labelH;
    }

    // ─── Heading ───

    /** Convert Minecraft yaw to compass bearing (0 = N, 90 = E, 180 = S, 270 = W). */
    private static float currentBearing() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0f;
        float yaw = mc.player.getYRot();
        float b = (yaw + 180f) % 360f;
        if (b < 0f) b += 360f;
        return b;
    }

    /** Shortest signed difference (target - current) in (-180, 180]. */
    private static float signedDelta(float current, float target) {
        return Mth.wrapDegrees(target - current);
    }

    // ─── Render ───

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        float bearing = currentBearing();
        int barLeft = x;
        int barRight = x + width;
        int center = x + width / 2;

        int headingH = showHeading ? font.lineHeight : 0;
        int markerH = 3;
        int tickH = 3;
        int cardLineH = Math.round(font.lineHeight * Math.max(1f, cardinalScale));

        int headingY = y;
        int markerY = headingY + headingH;
        int tickTop = markerY + markerH;
        int tickBottom = tickTop + tickH;
        int labelY = tickBottom + 1;

        // Background strip
        if (showBackground && (backgroundColor & 0xFF000000) != 0) {
            graphics.fill(barLeft, y, barRight, y + height, backgroundColor);
        }

        // Heading number above marker
        if (showHeading) {
            String h = Integer.toString(Math.round(bearing) % 360);
            int hw = font.width(h);
            graphics.drawString(font, h, center - hw / 2, headingY, headingColor, true);
        }

        // Center down-triangle marker
        for (int i = 0; i < markerH; i++) {
            int w = (markerH - 1) - i;
            graphics.fill(center - w, markerY + i, center + w + 1, markerY + i + 1, markerColor);
        }

        // Pixels per degree across the bar
        float pxPerDeg = width / Math.max(fov, 1f);
        float halfFov = fov * 0.5f;

        // Ticks + labels every 15°
        for (int deg = 0; deg < 360; deg += 15) {
            float delta = signedDelta(bearing, deg);
            if (delta < -halfFov || delta > halfFov) continue;
            int px = Math.round(center + delta * pxPerDeg);
            if (px < barLeft || px >= barRight) continue;

            boolean isCardinal = (deg % 45) == 0;
            int tickLen = isCardinal ? tickH : Math.max(1, tickH - 1);
            graphics.fill(px, tickBottom - tickLen, px + 1, tickBottom, tickColor);

            if (isCardinal && showCardinals) {
                String label = CARDINALS[deg / 45];
                float scale = Math.max(1f, cardinalScale);
                int tw = Math.round(font.width(label) * scale);
                int tx = px - tw / 2;
                int ty = labelY + (cardLineH - Math.round(font.lineHeight * scale)) / 2;
                var pose = graphics.pose();
                pose.pushMatrix();
                pose.translate(tx, ty);
                pose.scale(scale, scale);
                pose.translate(-tx, -ty);
                graphics.drawString(font, label, tx, ty, cardinalColor, true);
                pose.popMatrix();
            } else if (!isCardinal && showNumbers) {
                String label = Integer.toString(deg);
                int tw = font.width(label);
                int ty = labelY + (cardLineH - font.lineHeight) / 2;
                graphics.drawString(font, label, px - tw / 2, ty, numberColor, true);
            }
        }
    }
}
