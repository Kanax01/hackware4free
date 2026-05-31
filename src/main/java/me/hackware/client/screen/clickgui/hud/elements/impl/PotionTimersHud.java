package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * HUD element that displays active potion effects with timers, icons, and sorting.
 */
public class PotionTimersHud extends ListHud {

    // ─── Enums ───

    public enum ColorMode {
        DEFAULT("DEFAULT"), POTION_TYPE("POTION_TYPE");
        private final String displayName;
        ColorMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum SortMode {
        ALPHABETICAL("ALPHABETICAL"), DURATION("DURATION"), AMPLIFIER("AMPLIFIER");
        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum DurationPosition {
        BEFORE("BEFORE"), AFTER("AFTER");
        private final String displayName;
        DurationPosition(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private ColorMode colorMode = ColorMode.DEFAULT;
    private SortMode sortMode = SortMode.ALPHABETICAL;
    private boolean showAmbient = true;
    private boolean showDurations = true;
    private int durationColor = 0xFFFFFFFF;
    private DurationPosition durationPosition = DurationPosition.AFTER;
    private int durationSpacing = 4;

    // ─── State ───

    private final List<EffectLine> lines = new ArrayList<>();
    private int maxDurWidth = 0;

    public PotionTimersHud() {
        super("potion-timers", 4, 46);
        loadSettings();
    }

    public PotionTimersHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        colorMode = loadEnum(cfg, "colorMode", ColorMode.class, ColorMode.DEFAULT);
        sortMode = loadEnum(cfg, "sortMode", SortMode.class, SortMode.ALPHABETICAL);
        alignment = loadEnum(cfg, "alignment", Alignment.class, Alignment.AUTO);
        showAmbient = loadBool(cfg, "showAmbient", true);
        showTitle = loadBool(cfg, "showTitle", false);
        titleTemplate = loadString(cfg, "titleTemplate", "Effects ({this.length})");
        showDurations = loadBool(cfg, "showDurations", true);
        durationColor = loadInt(cfg, "durationColor", 0xFFFFFFFF);
        durationPosition = loadEnum(cfg, "durationPosition", DurationPosition.class, DurationPosition.AFTER);
        durationSpacing = loadInt(cfg, "durationSpacing", 4);
        showIcons = loadBool(cfg, "showIcons", false);
        iconPosition = loadEnum(cfg, "iconPosition", IconPosition.class, IconPosition.BEFORE);
        iconSize = loadInt(cfg, "iconSize", 18);
        iconSpacing = loadInt(cfg, "iconSpacing", 4);
        lineGap = loadInt(cfg, "lineGap", loadInt(cfg, "lineHeight", 0));
        itemIndent = loadInt(cfg, "itemIndent", 0);
    }

    // ─── Public getters/setters for properties panel ───

    public ColorMode getColorMode() { return colorMode; }
    public void setColorMode(ColorMode v) { colorMode = v; save("colorMode", v); }

    public SortMode getSortMode() { return sortMode; }
    public void setSortMode(SortMode v) { sortMode = v; save("sortMode", v); }

    public boolean isShowAmbient() { return showAmbient; }
    public void setShowAmbient(boolean v) { showAmbient = v; save("showAmbient", v); }

    public boolean isShowDurations() { return showDurations; }
    public void setShowDurations(boolean v) { showDurations = v; save("showDurations", v); }

    public int getDurationColor() { return durationColor; }
    public void setDurationColor(int v) { durationColor = v; save("durationColor", v); }

    public DurationPosition getDurationPosition() { return durationPosition; }
    public void setDurationPosition(DurationPosition v) { durationPosition = v; save("durationPosition", v); }

    public int getDurationSpacing() { return durationSpacing; }
    public void setDurationSpacing(int v) { durationSpacing = Math.max(0, Math.min(v, 16)); save("durationSpacing", durationSpacing); }

    // ─── Rendering ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        lines.clear();

        if (mc.player == null) {
            if (inEditor) {
                width = font.width("(no effects)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        List<MobEffectInstance> effects = gatherEffects(mc);
        if (effects.isEmpty()) {
            if (inEditor) {
                width = font.width("(no effects)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        sortEffects(effects);
        buildLines(effects, font);

        // Find max duration width for column alignment
        maxDurWidth = 0;
        if (showDurations) {
            for (EffectLine line : lines) {
                if (line.timeText != null) {
                    maxDurWidth = Math.max(maxDurWidth, font.width(line.timeText));
                }
            }
        }

        int maxW = 0;
        int totalH = 0;

        // Title line
        if (showTitle) {
            Component titleComp = resolveTitleComponent();
            maxW = Math.max(maxW, font.width(titleComp));
            totalH += font.lineHeight;
        }

        for (EffectLine line : lines) {
            int iconW = showIcons ? iconSize / 2 + iconSpacing : 0;
            int labelW = font.width(line.label);
            int durW = showDurations && line.timeText != null ? maxDurWidth + durationSpacing : 0;
            maxW = Math.max(maxW, iconW + labelW + durW + itemIndent);
            totalH += line.lineHeight;
        }
        int totalItems = (showTitle ? 1 : 0) + lines.size();
        if (totalItems > 1) totalH += effectiveLineGap() * (totalItems - 1);
        width = maxW + PAD_H * 2;
        height = totalH + PAD_V * 2;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        Minecraft mc = Minecraft.getInstance();
        float alpha = getEditorAlpha();

        if (mc.player == null || lines.isEmpty()) {
            if (inEditor) {
                int color = applyAlpha(0xFF888888, alpha);
                graphics.drawString(font, "(no effects)", x + 1, y + 1, color, true);
            }
            return;
        }

        Alignment resolved = resolveAlignment();

        int cy = y + PAD_V;

        // Title line
        if (showTitle) {
            Component titleComp = resolveTitleComponent();
            int titleW = font.width(titleComp);
            int leftEdge = x + 1;
            int rightEdge = x + width - 1;
            int titleX = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - titleW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - titleW) / 2;
            };
            int titleColor = applyAlpha(0xFFFFFFFF, alpha);
            graphics.drawString(font, titleComp, titleX, cy, titleColor, true);
            cy += font.lineHeight + effectiveLineGap();
        }

        for (EffectLine line : lines) {
            int effectColor = switch (colorMode) {
                case DEFAULT -> 0xFFFFFFFF;
                case POTION_TYPE -> {
                    int c = line.effect.getEffect().value().getColor();
                    yield 0xFF000000 | (c & 0x00FFFFFF);
                }
            };
            effectColor = applyAlpha(effectColor, alpha);
            int durColor = applyAlpha(durationColor, alpha);
            int textY = cy + (line.lineHeight - font.lineHeight) / 2;

            int iconW = showIcons ? iconSize / 2 + iconSpacing : 0;
            int labelW = font.width(line.label);
            int durW = showDurations && line.timeText != null ? maxDurWidth + durationSpacing : 0;
            int contentW = iconW + labelW + durW;

            int indent = effectiveItemIndent();
            int leftEdge = x + 1 + indent;
            int rightEdge = x + width - 1 - indent;

            // Compute line start offset based on alignment
            int lineStart = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - contentW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - contentW) / 2;
            };

            int cx = lineStart;

            // Icon before text
            if (showIcons && iconPosition == IconPosition.BEFORE) {
                cx += drawIcon(graphics, line.effect, cx, cy, line.lineHeight, alpha);
            }

            if (showDurations && line.timeText != null) {
                if (durationPosition == DurationPosition.BEFORE) {
                    int durX = cx + maxDurWidth - font.width(line.timeText);
                    graphics.drawString(font, line.timeText, durX, textY, durColor, true);
                    cx += maxDurWidth + durationSpacing;
                    graphics.drawString(font, line.label, cx, textY, effectColor, true);
                    cx += labelW;
                } else {
                    graphics.drawString(font, line.label, cx, textY, effectColor, true);
                    int durX = cx + labelW + durationSpacing + maxDurWidth - font.width(line.timeText);
                    graphics.drawString(font, line.timeText, durX, textY, durColor, true);
                    cx += labelW + durationSpacing + maxDurWidth;
                }
            } else {
                graphics.drawString(font, line.label, cx, textY, effectColor, true);
                cx += labelW;
            }

            // Icon after text
            if (showIcons && iconPosition == IconPosition.AFTER) {
                drawIcon(graphics, line.effect, cx + iconSpacing, cy, line.lineHeight, alpha);
            }

            cy += line.lineHeight + effectiveLineGap();
        }
    }

    // ─── Helpers ───

    @Override
    protected String resolveTitle() {
        String t = titleTemplate.replace("{this.length}", Integer.toString(lines.size()));
        return TemplateTextHud.evaluate(t, !areConditionsMet());
    }

    private List<MobEffectInstance> gatherEffects(Minecraft mc) {
        List<MobEffectInstance> effects = new ArrayList<>();
        for (MobEffectInstance effect : mc.player.getActiveEffects()) {
            if (!showAmbient && effect.isAmbient()) continue;
            if (!effect.showIcon()) continue;
            effects.add(effect);
        }
        return effects;
    }

    private void sortEffects(List<MobEffectInstance> effects) {
        Comparator<MobEffectInstance> cmp = switch (sortMode) {
            case ALPHABETICAL -> Comparator.comparing(this::getEffectName, String.CASE_INSENSITIVE_ORDER);
            case DURATION -> Comparator.comparingInt(e -> e.getDuration() < 0 ? Integer.MAX_VALUE : e.getDuration());
            case AMPLIFIER -> Comparator.comparingInt(MobEffectInstance::getAmplifier).reversed();
        };
        effects.sort(cmp);
    }

    private void buildLines(List<MobEffectInstance> effects, Font font) {
        lines.clear();
        for (MobEffectInstance effect : effects) {
            String label = getEffectLabel(effect);
            String timeText = showDurations ? getEffectTime(effect) : null;

            int lineH = font.lineHeight;
            lines.add(new EffectLine(effect, label, timeText, lineH));
        }
    }

    private String getEffectName(MobEffectInstance effect) {
        return Component.translatable(effect.getDescriptionId()).getString();
    }

    private String getEffectLabel(MobEffectInstance effect) {
        String name = getEffectName(effect);
        int level = effect.getAmplifier() + 1;
        return level > 1 ? name + " " + level : name;
    }

    private String getEffectTime(MobEffectInstance effect) {
        int durationTicks = effect.getDuration();
        if (durationTicks < 0) return "\u221E"; // infinity

        Minecraft mc = Minecraft.getInstance();
        float tickRate = mc.level != null ? mc.level.tickRateManager().tickrate() : 20.0f;
        if (tickRate <= 0) tickRate = 20.0f;

        int totalSeconds = (int) Math.ceil(durationTicks / tickRate);
        if (totalSeconds < 0) totalSeconds = 0;

        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;

        if (hours > 0) {
            return hours + "h " + minutes + "m " + seconds + "s";
        }
        return minutes + ":" + String.format("%02d", seconds);
    }

    private int drawIcon(GuiGraphics graphics, MobEffectInstance effect, int ix, int ly, int lineH, float alpha) {
        if (!showIcons) return 0;
        Identifier sprite = Gui.getMobEffectSprite(effect.getEffect());
        if (sprite == null) return 0;

        int half = iconSize / 2;
        int iconY = ly + (lineH - half) / 2;
        var pose = graphics.pose();
        pose.pushMatrix();
        float scale = half / 18.0f;
        pose.translate(ix, iconY - 0.5f);
        pose.scale(scale, scale);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, 0, 0, 18, 18);
        pose.popMatrix();
        return half + iconSpacing;
    }

    private record EffectLine(MobEffectInstance effect, String label, String timeText, int lineHeight) {}
}
