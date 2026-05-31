package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * HUD element that displays nearby entities (players, hostiles, passives, etc.) with distance.
 */
public class EntityRadarHud extends ListHud {

    // ─── Enums ───

    public enum SortMode {
        DISTANCE("DISTANCE"), NAME("NAME"), TYPE("TYPE");
        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private boolean showPlayers = true;
    private boolean showItems = false;
    private boolean showMisc = false;
    private boolean groupEntities = true;
    private boolean showDistance = true;
    private int maxEntries = 50;
    private SortMode sortMode = SortMode.DISTANCE;
    private int countColor = 0xFFFFFF55;
    private final Set<String> excludeList = new HashSet<>();

    // ─── State ───

    private final List<EntityLine> entries = new ArrayList<>();

    public EntityRadarHud() {
        super("entity-radar", 4, 120);
        loadSettings();
    }

    public EntityRadarHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        showPlayers = loadBool(cfg, "showPlayers", true);
        showItems = loadBool(cfg, "showItems", false);
        showMisc = loadBool(cfg, "showMisc", false);
        groupEntities = loadBool(cfg, "groupEntities", true);
        showDistance = loadBool(cfg, "showDistance", true);
        showTitle = loadBool(cfg, "showTitle", false);
        titleTemplate = loadString(cfg, "titleTemplate", "Entities ({this.length})");
        lineGap = loadInt(cfg, "lineGap", 1);
        itemIndent = loadInt(cfg, "itemIndent", 0);
        maxEntries = loadInt(cfg, "maxEntries", 50);
        sortMode = loadEnum(cfg, "sortMode", SortMode.class, SortMode.DISTANCE);
        countColor = loadHexColor(cfg, "countColor", 0xFFFFFF55);
        Object exObj = cfg.getHudSetting(key("excludeList"), null);
        excludeList.clear();
        if (exObj instanceof String s && !s.isEmpty()) {
            for (String part : s.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) excludeList.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
    }

    // ─── Public getters/setters for properties panel ───

    public boolean isShowPlayers() { return showPlayers; }
    public void setShowPlayers(boolean v) { showPlayers = v; save("showPlayers", v); }

    public boolean isShowItems() { return showItems; }
    public void setShowItems(boolean v) { showItems = v; save("showItems", v); }

    public boolean isShowMisc() { return showMisc; }
    public void setShowMisc(boolean v) { showMisc = v; save("showMisc", v); }

    public boolean isGroupEntities() { return groupEntities; }
    public void setGroupEntities(boolean v) { groupEntities = v; save("groupEntities", v); }

    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { showDistance = v; save("showDistance", v); }

    public int getMaxEntries() { return maxEntries; }
    public void setMaxEntries(int v) { maxEntries = Math.max(1, Math.min(v, 200)); save("maxEntries", maxEntries); }

    public SortMode getSortMode() { return sortMode; }
    public void setSortMode(SortMode v) { sortMode = v; save("sortMode", v); }

    public int getCountColor() { return countColor; }
    public void setCountColor(int v) { countColor = v; save("countColor", String.format("%06X", v & 0x00FFFFFF)); }

    public Set<String> getExcludeList() { return excludeList; }
    public String getExcludeListString() { return String.join(", ", excludeList); }
    public void setExcludeList(String csv) {
        excludeList.clear();
        if (csv != null && !csv.isEmpty()) {
            for (String part : csv.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) excludeList.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        save("excludeList", csv != null ? csv.trim() : "");
    }

    public void toggleExclude(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (excludeList.contains(key)) {
            excludeList.remove(key);
        } else {
            excludeList.add(key);
        }
        save("excludeList", String.join(",", excludeList));
    }

    public boolean isExcluded(String name) {
        return excludeList.contains(name.toLowerCase(Locale.ROOT));
    }

    public static List<String> getAllEntityTypeNames() {
        List<String> names = new ArrayList<>();
        BuiltInRegistries.ENTITY_TYPE.forEach(type -> {
            String name = type.getDescription().getString();
            if (!name.isEmpty() && !names.contains(name)) {
                names.add(name);
            }
        });
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    // ─── Rendering ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        entries.clear();

        if (mc.player == null || mc.level == null) {
            if (inEditor) {
                width = font.width("(no entities)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        Colors colors = Colors.get();
        RelationsConfig relations = RelationsConfig.get();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity == mc.player) continue;
            if (entity.isRemoved()) continue;

            String name;
            int nameColor;

            if (entity instanceof Player player) {
                if (!showPlayers) continue;
                name = player.getGameProfile().name();
                if (relations.isFriend(player)) {
                    nameColor = colors.friendColor.toARGB();
                } else if (relations.isEnemy(player)) {
                    nameColor = colors.enemyColor.toARGB();
                } else {
                    nameColor = colors.playerColor.toARGB();
                }
            } else if (entity instanceof ItemEntity) {
                if (!showItems) continue;
                name = ((ItemEntity) entity).getItem().getHoverName().getString();
                int count = ((ItemEntity) entity).getItem().getCount();
                if (!groupEntities && count > 1) name += " x" + count;
                nameColor = colors.itemColor.toARGB();
            } else if (entity instanceof EndCrystal) {
                name = "End Crystal";
                nameColor = colors.crystalColor.toARGB();
            } else if (entity instanceof LivingEntity) {
                MobCategory category = entity.getType().getCategory();
                if (category == MobCategory.MONSTER) {
                    if (entity instanceof NeutralMob) {
                        nameColor = colors.neutralMobColor.toARGB();
                    } else {
                        nameColor = colors.hostileMobColor.toARGB();
                    }
                } else if (entity instanceof NeutralMob) {
                    nameColor = colors.neutralMobColor.toARGB();
                } else {
                    nameColor = colors.passiveMobColor.toARGB();
                }
                name = entity.getType().getDescription().getString();
            } else {
                if (!showMisc) continue;
                name = entity.getType().getDescription().getString();
                nameColor = colors.vehicleColor.toARGB();
            }

            // Per-entity-type override
            Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
            if (override != null) nameColor = 0xFF000000 | override;

            // Exclude filter
            if (!excludeList.isEmpty() && excludeList.contains(name.toLowerCase(Locale.ROOT))) continue;

            // Check if NoRender hides this entity type
            NoRender nr = NoRender.get();
            boolean noRendered = nr != null && nr.shouldHideEntity(entity.getType());

            int entryCount = (entity instanceof ItemEntity ie) ? ie.getItem().getCount() : 1;
            float dist = entity.distanceTo(mc.player);
            entries.add(new EntityLine(name, dist, entryCount, nameColor, noRendered));
        }

        if (groupEntities && !entries.isEmpty()) {
            Map<String, EntityLine> grouped = new LinkedHashMap<>();
            for (EntityLine e : entries) {
                String key = e.name + "\0" + e.nameColor;
                EntityLine existing = grouped.get(key);
                if (existing != null) {
                    grouped.put(key, new EntityLine(e.name, Math.min(existing.distance, e.distance), existing.count + e.count, e.nameColor, e.noRendered));
                } else {
                    grouped.put(key, e);
                }
            }
            entries.clear();
            entries.addAll(grouped.values());
        }

        if (entries.isEmpty()) {
            if (inEditor) {
                width = font.width("(no entities)") + 4;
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
                graphics.drawString(font, "(no entities)", x + 1, y + 1, color, true);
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
            graphics.drawString(font, titleComp, titleX, cy, applyAlpha(0xFFFFFFFF, alpha), true);
            cy += font.lineHeight + effectiveLineGap();
        }

        for (EntityLine entry : entries) {
            // NoRender'd entities: 50% opacity and italic
            float entryAlpha = entry.noRendered ? alpha * 0.5f : alpha;

            // Compute content width for alignment
            int contentW = font.width(entry.name);
            if (entry.count > 1) contentW += font.width(" x" + entry.count);
            if (showDistance) contentW += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));

            int indent = effectiveItemIndent();
            int leftEdge = x + 1 + indent;
            int rightEdge = x + width - 1 - indent;
            int lineStart = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - contentW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - contentW) / 2;
            };

            int cx = lineStart;

            // Name
            if (entry.noRendered) {
                Component nameComp = Component.literal(entry.name).withStyle(Style.EMPTY.withItalic(true));
                graphics.drawString(font, nameComp, cx, cy, applyAlpha(entry.nameColor, entryAlpha), true);
            } else {
                graphics.drawString(font, entry.name, cx, cy, applyAlpha(entry.nameColor, entryAlpha), true);
            }
            cx += font.width(entry.name);

            // Count
            if (entry.count > 1) {
                String countStr = " x" + entry.count;
                graphics.drawString(font, countStr, cx, cy, applyAlpha(countColor, entryAlpha), true);
                cx += font.width(countStr);
            }

            // Distance
            if (showDistance) {
                cx += 4;
                String distStr = String.format(Locale.ROOT, "%.0fm", entry.distance);
                graphics.drawString(font, distStr, cx, cy, applyAlpha(0xFFAAAAAA, entryAlpha), true);
            }

            cy += font.lineHeight + effectiveLineGap();
        }
    }

    // ─── Helpers ───

    private void sortEntries() {
        Comparator<EntityLine> cmp = switch (sortMode) {
            case DISTANCE -> Comparator.comparingDouble(e -> e.distance);
            case NAME -> Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
            case TYPE -> Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
        };
        entries.sort(cmp);
    }

    private void computeDimensions(Font font) {
        int maxW = 0;

        if (showTitle) {
            Component titleComp = resolveTitleComponent();
            maxW = Math.max(maxW, font.width(titleComp));
        }

        for (EntityLine entry : entries) {
            int w = 1 + itemIndent; // left padding + indent
            w += font.width(entry.name);
            if (entry.count > 1) w += font.width(" x" + entry.count);
            if (showDistance) {
                w += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));
            }
            w += 1; // right padding
            if (w > maxW) maxW = w;
        }

        width = maxW;
        int totalItems = (showTitle ? 1 : 0) + entries.size();
        height = totalItems * font.lineHeight + (totalItems > 1 ? effectiveLineGap() * (totalItems - 1) : 0) + PAD_V * 2;
    }

    @Override
    protected String resolveTitle() {
        int sum = 0;
        for (EntityLine e : entries) sum += e.count;
        String t = titleTemplate
                .replace("{this.length}", Integer.toString(entries.size()))
                .replace("{this.sum}", Integer.toString(sum));
        return TemplateTextHud.evaluate(t, !areConditionsMet());
    }

    private record EntityLine(String name, float distance, int count, int nameColor, boolean noRendered) {}
}
