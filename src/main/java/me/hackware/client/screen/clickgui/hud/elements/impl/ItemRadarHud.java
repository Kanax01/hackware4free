package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * HUD element that displays nearby dropped items with count and distance.
 */
public class ItemRadarHud extends ListHud {

    // ─── Enums ───

    public enum SortMode {
        DISTANCE("DISTANCE"), NAME("NAME"), COUNT("COUNT");
        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private boolean showCount = true;
    private boolean showDistance = true;
    private int countColor = 0xFFFFFF55;
    private int distanceColor = 0xFFAAAAAA;
    private int textColor = 0xFFFFFFFF;
    private boolean groupStacks = true;
    private int maxEntries = 50;
    private SortMode sortMode = SortMode.DISTANCE;

    // ─── State ───

    private final List<ItemLine> entries = new ArrayList<>();

    public ItemRadarHud() {
        super("item-radar", 4, 160);
        loadSettings();
    }

    public ItemRadarHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        showIcons = loadBool(cfg, "showIcons", true);
        iconPosition = loadEnum(cfg, "iconPosition", IconPosition.class, IconPosition.BEFORE);
        iconSize = loadInt(cfg, "iconSize", 16);
        iconSpacing = loadInt(cfg, "iconSpacing", 2);
        showCount = loadBool(cfg, "showCount", true);
        showDistance = loadBool(cfg, "showDistance", true);
        countColor = loadHexColor(cfg, "countColor", 0xFFFFFF55);
        distanceColor = loadHexColor(cfg, "distanceColor", 0xFFAAAAAA);
        textColor = loadHexColor(cfg, "textColor", 0xFFFFFFFF);
        showTitle = loadBool(cfg, "showTitle", false);
        groupStacks = loadBool(cfg, "groupStacks", true);
        titleTemplate = loadString(cfg, "titleTemplate", "Items ({this.length})");
        lineGap = loadInt(cfg, "lineGap", 1);
        maxEntries = loadInt(cfg, "maxEntries", 50);
        alignment = loadEnum(cfg, "alignment", Alignment.class, Alignment.AUTO);
        itemIndent = loadInt(cfg, "itemIndent", 0);
        sortMode = loadEnum(cfg, "sortMode", SortMode.class, SortMode.DISTANCE);
    }

    // ─── Public getters/setters for properties panel ───

    public boolean isShowCount() { return showCount; }
    public void setShowCount(boolean v) { showCount = v; save("showCount", v); }

    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { showDistance = v; save("showDistance", v); }

    public int getCountColor() { return countColor; }
    public void setCountColor(int v) { countColor = v; save("countColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getDistanceColor() { return distanceColor; }
    public void setDistanceColor(int v) { distanceColor = v; save("distanceColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getTextColor() { return textColor; }
    public void setTextColor(int v) { textColor = v; save("textColor", String.format("%06X", v & 0x00FFFFFF)); }

    public boolean isGroupStacks() { return groupStacks; }
    public void setGroupStacks(boolean v) { groupStacks = v; save("groupStacks", v); }

    public int getMaxEntries() { return maxEntries; }
    public void setMaxEntries(int v) { maxEntries = Math.max(1, Math.min(v, 200)); save("maxEntries", maxEntries); }

    public SortMode getSortMode() { return sortMode; }
    public void setSortMode(SortMode v) { sortMode = v; save("sortMode", v); }

    // ─── Rendering ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        entries.clear();

        if (mc.player == null || mc.level == null) {
            if (inEditor) {
                width = font.width("(no items)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity itemEntity)) continue;
            if (entity.isRemoved()) continue;

            ItemStack stack = itemEntity.getItem();
            String name = stack.getHoverName().getString();
            int count = stack.getCount();
            float dist = entity.distanceTo(mc.player);
            Integer rarityRgb = stack.getRarity().color().getColor();
            int itemColor = rarityRgb != null ? (0xFF000000 | rarityRgb) : textColor;

            if (groupStacks) {
                // Try to merge with existing entry for same item name
                boolean merged = false;
                for (int i = 0; i < entries.size(); i++) {
                    ItemLine existing = entries.get(i);
                    if (existing.name.equals(name)) {
                        // Keep closest distance, sum counts, keep first stack as representative
                        entries.set(i, new ItemLine(name, Math.min(existing.distance, dist),
                                existing.count + count, itemColor, existing.stack));
                        merged = true;
                        break;
                    }
                }
                if (!merged) {
                    entries.add(new ItemLine(name, dist, count, itemColor, stack));
                }
            } else {
                entries.add(new ItemLine(name, dist, count, itemColor, stack));
            }
        }

        if (entries.isEmpty()) {
            if (inEditor) {
                width = font.width("(no items)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        sortEntries();
        if (entries.size() > maxEntries) {
            entries.subList(maxEntries, entries.size()).clear();
        }
        computeDimensions(font);
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        float alpha = getEditorAlpha();

        if (entries.isEmpty()) {
            if (inEditor) {
                int color = applyAlpha(0xFF888888, alpha);
                graphics.drawString(font, "(no items)", x + 1, y + 1, color, true);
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
            graphics.drawString(font, titleComp, titleX, cy, applyAlpha(textColor, alpha), true);
            cy += lineHeight() + effectiveLineGap();
        }

        for (ItemLine entry : entries) {
            // Compute content width for alignment
            int contentW = 0;
            if (showIcons && iconPosition == IconPosition.BEFORE) contentW += iconSize / 2 + iconSpacing;
            contentW += font.width(entry.name);
            if (showCount && entry.count > 1) contentW += 4 + font.width("x" + entry.count);
            if (showDistance) contentW += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));
            if (showIcons && iconPosition == IconPosition.AFTER) contentW += iconSpacing + iconSize / 2;

            int indent = effectiveItemIndent();
            int leftEdge = x + 1 + indent;
            int rightEdge = x + width - 1 - indent;
            int lineStart = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - contentW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - contentW) / 2;
            };

            int cx = lineStart;

            // Icon before text
            if (showIcons && iconPosition == IconPosition.BEFORE) {
                renderIcon(graphics, entry.stack, cx, cy);
                cx += iconSize / 2 + iconSpacing;
            }

            int textY = cy;

            // Name
            graphics.drawString(font, entry.name, cx, textY, applyAlpha(entry.nameColor, alpha), true);
            cx += font.width(entry.name);

            // Count
            if (showCount && entry.count > 1) {
                cx += 4;
                String countStr = "x" + entry.count;
                graphics.drawString(font, countStr, cx, textY, applyAlpha(countColor, alpha), true);
                cx += font.width(countStr);
            }

            // Distance
            if (showDistance) {
                cx += 4;
                String distStr = String.format(Locale.ROOT, "%.0fm", entry.distance);
                graphics.drawString(font, distStr, cx, textY, applyAlpha(distanceColor, alpha), true);
                cx += font.width(distStr);
            }

            // Icon after text
            if (showIcons && iconPosition == IconPosition.AFTER) {
                cx += iconSpacing;
                renderIcon(graphics, entry.stack, cx, cy);
            }

            cy += lineHeight() + effectiveLineGap();
        }
    }

    // ─── Helpers ───

    private void renderIcon(GuiGraphics graphics, ItemStack stack, int ix, int cy) {
        int half = iconSize / 2;
        int iconY = cy + (lineHeight() - half) / 2;
        var pose = graphics.pose();
        pose.pushMatrix();
        float scale = half / 16.0f;
        pose.translate(ix, iconY - 0.5f);
        pose.scale(scale, scale);
        RenderUtils.forceNearestItems = true;
        graphics.renderItem(stack, 0, 0);
        RenderUtils.forceNearestItems = false;
        pose.popMatrix();
    }

    private int lineHeight() {
        return Minecraft.getInstance().font.lineHeight;
    }

    private void sortEntries() {
        Comparator<ItemLine> cmp = switch (sortMode) {
            case DISTANCE -> Comparator.comparingDouble(e -> e.distance);
            case NAME -> Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
            case COUNT -> Comparator.comparingInt((ItemLine e) -> e.count).reversed();
        };
        entries.sort(cmp);
    }

    private void computeDimensions(Font font) {
        int maxW = 0;
        int iconOffset = showIcons ? iconSize / 2 + iconSpacing : 0;
        int lh = lineHeight();

        if (showTitle) {
            Component titleComp = resolveTitleComponent();
            maxW = Math.max(maxW, 1 + font.width(titleComp));
        }

        for (ItemLine entry : entries) {
            int w = 1 + itemIndent; // left padding + indent
            w += iconOffset;
            w += font.width(entry.name);
            if (showCount && entry.count > 1) {
                w += 4 + font.width("x" + entry.count);
            }
            if (showDistance) {
                w += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));
            }
            w += 1; // right padding
            if (w > maxW) maxW = w;
        }

        width = maxW;
        int totalItems = (showTitle ? 1 : 0) + entries.size();
        height = totalItems * lh + (totalItems > 1 ? effectiveLineGap() * (totalItems - 1) : 0) + PAD_V * 2;
    }

    @Override
    protected String resolveTitle() {
        int sum = 0;
        for (ItemLine e : entries) sum += e.count;
        String t = titleTemplate
                .replace("{this.length}", Integer.toString(entries.size()))
                .replace("{this.sum}", Integer.toString(sum));
        return TemplateTextHud.evaluate(t, !areConditionsMet());
    }

    private record ItemLine(String name, float distance, int count, int nameColor, ItemStack stack) {}
}
