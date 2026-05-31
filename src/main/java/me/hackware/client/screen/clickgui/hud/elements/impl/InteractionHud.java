package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.manager.PacketManager;
import me.hackware.api.util.EnumNames;
import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TextHudElement;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Displays the global block-interaction budget on the HUD.
 * <p>
 * Normal:   {@code Interaction: n / 9 @ 300ms}
 * TPS Sync: {@code Interaction: n / 9 @ 6 ticks} (italic)
 * <p>
 * Text turns red when at or exceeding the limit.
 */
public class InteractionHud extends TextHudElement {

    private ListHud.Alignment alignment = ListHud.Alignment.AUTO;
    private int textColor = 0xFFFFFFFF;

    public InteractionHud() {
        super("interaction", 4, 4);
        loadSettings();
    }

    public InteractionHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        Object alignVal = cfg.getHudSetting(key("alignment"), null);
        if (alignVal instanceof String s) {
            try { alignment = ListHud.Alignment.valueOf(s); } catch (IllegalArgumentException ignored) {}
        }
        Object colorVal = cfg.getHudSetting(key("textColor"), null);
        if (colorVal instanceof String s && !s.isEmpty()) {
            try { textColor = 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException ignored) {}
        }
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    public ListHud.Alignment getAlignment() { return alignment; }
    public void setAlignment(ListHud.Alignment v) { alignment = v; save("alignment", v); }

    public int getTextColor() { return textColor; }
    public void setTextColor(int v) { textColor = v; save("textColor", String.format("%06X", v & 0x00FFFFFF)); }

    private PacketManager limiter() {
        PacketLimits limits = PacketLimits.get();
        return limits != null ? limits.interactionLimiter : null;
    }

    private PacketLimits limits() {
        return PacketLimits.get();
    }

    private static String buildLine(String label, PacketManager lim, String fallback) {
        if (lim == null) return label + ": " + fallback;

        int used = lim.getPacketsSent();
        int max = lim.getLimit();
        if (lim.isTpsSyncing()) {
            int remainingTicks = (int) Math.ceil(lim.getRemainingTicks());
            return label + ": " + used + " / " + max + " @ " + remainingTicks + " ticks";
        }

        long resetIn = lim.getRemainingMs();
        return label + ": " + used + " / " + max + " @ " + resetIn + "ms";
    }

    private int getLimiterColor(PacketManager lim) {
        if (lim == null) return textColor;
        int max = lim.getLimit();
        if (max <= 0) return 0xFFFF5555;
        int used = lim.getPacketsSent();
        float ratio = Math.min((float) used / max, 1.0f);
        int baseR = (textColor >> 16) & 0xFF;
        int baseG = (textColor >> 8) & 0xFF;
        int baseB = textColor & 0xFF;
        int r = (int) (baseR + (0xFF - baseR) * ratio) & 0xFF;
        int g = (int) (baseG + (0x55 - baseG) * ratio) & 0xFF;
        int b = (int) (baseB + (0x55 - baseB) * ratio) & 0xFF;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static String getLimiterPrefix(PacketManager lim) {
        if (lim == null) return "";
        String prefix = "";
        if (lim.isTpsSyncing()) prefix += "\u00A7o";
        if (lim.getRemaining() <= 0) prefix += "\u00A7n";
        return prefix;
    }

    @Override
    protected String buildText() {
        return buildLine("Interaction", limiter(), "? / ? @ ?ms");
    }

    @Override
    protected int getColor() {
        return getLimiterColor(limiter());
    }

    private ListHud.Alignment resolveAlignment() {
        if (alignment != ListHud.Alignment.AUTO) return alignment;
        Minecraft mc = Minecraft.getInstance();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
        float centerX = x + width / 2.0f;
        float third = screenW / 3.0f;
        if (centerX < third) return ListHud.Alignment.LEFT;
        if (centerX > third * 2) return ListHud.Alignment.RIGHT;
        return ListHud.Alignment.CENTER;
    }

    @Override
    protected void updateSize(Font font) {
        PacketLimits limits = limits();
        String[] lines = new String[] {
            buildLine("Interaction", limits != null ? limits.interactionLimiter : null, "? / ? @ ?ms"),
            buildLine("ClickSlot", limits != null ? limits.clickSlotLimiter : null, "? / ? @ ?ms"),
            buildLine("Offhand", limits != null ? limits.offhandLimiter : null, "? / ? @ ?ms")
        };

        int maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, font.width(line));
        }

        width = maxWidth + PAD_H * 2;
        height = lines.length * font.lineHeight + PAD_V * 2;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        PacketLimits limits = limits();
        PacketManager[] limiters = new PacketManager[] {
            limits != null ? limits.interactionLimiter : null,
            limits != null ? limits.clickSlotLimiter : null,
            limits != null ? limits.offhandLimiter : null
        };
        String[] labels = new String[] { "Interaction", "ClickSlot", "Offhand" };

        ListHud.Alignment resolved = resolveAlignment();

        for (int index = 0; index < labels.length; index++) {
            PacketManager lim = limiters[index];
            String text = buildLine(labels[index], lim, "? / ? @ ?ms");
            int color = getLimiterColor(lim);
            String prefix = getLimiterPrefix(lim);
            String full = prefix + text;
            int textW = font.width(full);
            int leftEdge = x + PAD_H;
            int rightEdge = x + width - PAD_H;
            int textX = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - textW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - textW) / 2;
            };
            graphics.drawString(font, full, textX, y + PAD_V + index * font.lineHeight, color, true);
        }
    }
}
