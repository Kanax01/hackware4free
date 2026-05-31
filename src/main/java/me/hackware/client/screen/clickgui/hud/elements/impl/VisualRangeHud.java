package me.hackware.client.screen.clickgui.hud.elements.impl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.categories.render.LogoutSpots;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

/**
 * HUD element that displays nearby players with faces, health, totems, distance and IRC presence.
 */
public class VisualRangeHud extends ListHud {

    // ─── Enums ───

    public enum SortMode {
        DISTANCE("DISTANCE"), NAME("NAME"), HEALTH("HEALTH");
        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private boolean showFaces = true;
    private boolean showHealth = true;
    private boolean showTotems = true;
    private boolean showDistance = true;
    private boolean showIrcPresence = true;
    private boolean showLogoutSpots = false;
    private int faceSize = 8;
    private int faceGap = 2;
    private int textColor = 0xFFFFFFFF;
    private SortMode sortMode = SortMode.DISTANCE;

    // ─── State ───

    private final List<PlayerLine> entries = new ArrayList<>();

    public VisualRangeHud() {
        super("visual-range", 4, 80);
        loadSettings();
    }

    public VisualRangeHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        showFaces = loadBool(cfg, "showFaces", true);
        showHealth = loadBool(cfg, "showHealth", true);
        showTotems = loadBool(cfg, "showTotems", true);
        showDistance = loadBool(cfg, "showDistance", true);
        showIrcPresence = loadBool(cfg, "showIrcPresence", true);
        showLogoutSpots = loadBool(cfg, "showLogoutSpots", false);
        showTitle = loadBool(cfg, "showTitle", false);
        titleTemplate = loadString(cfg, "titleTemplate", "Visual Range ({this.length})");
        faceSize = loadInt(cfg, "faceSize", 8);
        faceGap = loadInt(cfg, "faceGap", 2);
        textColor = loadHexColor(cfg, "textColor", 0xFFFFFFFF);
        lineGap = loadInt(cfg, "lineGap", 1);
        alignment = loadEnum(cfg, "alignment", Alignment.class, Alignment.AUTO);
        itemIndent = loadInt(cfg, "itemIndent", 0);
        sortMode = loadEnum(cfg, "sortMode", SortMode.class, SortMode.DISTANCE);
    }

    // ─── Public getters/setters for properties panel ───

    public boolean isShowFaces() { return showFaces; }
    public void setShowFaces(boolean v) { showFaces = v; save("showFaces", v); }

    public boolean isShowHealth() { return showHealth; }
    public void setShowHealth(boolean v) { showHealth = v; save("showHealth", v); }

    public boolean isShowTotems() { return showTotems; }
    public void setShowTotems(boolean v) { showTotems = v; save("showTotems", v); }

    public boolean isShowDistance() { return showDistance; }
    public void setShowDistance(boolean v) { showDistance = v; save("showDistance", v); }

    public boolean isShowIrcPresence() { return showIrcPresence; }
    public void setShowIrcPresence(boolean v) { showIrcPresence = v; save("showIrcPresence", v); }

    public boolean isShowLogoutSpots() { return showLogoutSpots; }
    public void setShowLogoutSpots(boolean v) { showLogoutSpots = v; save("showLogoutSpots", v); }

    public int getFaceSize() { return faceSize; }
    public void setFaceSize(int v) { faceSize = Math.max(4, Math.min(v, 16)); save("faceSize", faceSize); }

    public int getFaceGap() { return faceGap; }
    public void setFaceGap(int v) { faceGap = Math.max(0, Math.min(v, 16)); save("faceGap", faceGap); }

    public int getTextColor() { return textColor; }
    public void setTextColor(int v) { textColor = v; save("textColor", String.format("%06X", v & 0x00FFFFFF)); }

    public SortMode getSortMode() { return sortMode; }
    public void setSortMode(SortMode v) { sortMode = v; save("sortMode", v); }

    // ─── Rendering ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        entries.clear();

        if (mc.player == null || mc.level == null) {
            if (inEditor) {
                width = font.width("(no players)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (isNametagHiddenByTeam(mc, player)) continue;
            String name = player.getGameProfile().name();
            float dist = player.distanceTo(mc.player);
            float health = player.getHealth();
            float absorption = player.getAbsorptionAmount();

            // IRC presence (overrides local health if available)
            IRC.PresenceSnapshot presence = IRC.getPresenceSnapshot(name);
            float displayHealth;
            float displayAbsorption;
            int ircTotems = -1;
            boolean hasIrc = presence != null;
            if (hasIrc) {
                displayHealth = presence.health();
                displayAbsorption = presence.absorption();
                ircTotems = presence.totems();
            } else {
                displayHealth = health;
                displayAbsorption = absorption;
            }

            int pops = hasIrc ? 0 : TotemPopTracker.get().getPops(player.getUUID());
            int displayTotems = ircTotems >= 0 ? ircTotems : 0;

            // Relation color
            RelationsConfig.RelationEntry relation = RelationsConfig.get().get(name);
            int nameColor;
            if (relation != null) {
                nameColor = ConfigManager.get().getRelationColor(relation.getType());
            } else {
                nameColor = textColor;
            }

            // Skin for face
            PlayerSkin skin = null;
            if (showFaces) {
                if (player instanceof FakePlayerEntity fp) {
                    skin = fp.getSkin();
                } else {
                    PlayerInfo info = mc.getConnection() != null
                            ? mc.getConnection().getPlayerInfo(player.getUUID()) : null;
                    skin = info != null ? info.getSkin() : SkinCache.get().getCached(player.getUUID());
                }
            }

            boolean italic = player instanceof FakePlayerEntity;
            entries.add(new PlayerLine(name, dist, displayHealth, displayAbsorption,
                    displayTotems, pops, nameColor, hasIrc, skin, null, italic));
        }

        // Logout spots
        if (showLogoutSpots) {
            LogoutSpots logoutModule = LogoutSpots.get();
            if (logoutModule != null && logoutModule.isEnabled()) {
                Set<UUID> onlineUuids = new HashSet<>();
                for (Player p : mc.level.players()) onlineUuids.add(p.getUUID());

                for (LogoutSpots.LogoutEntry logout : logoutModule.getLogoutSpots().values()) {
                    if (onlineUuids.contains(logout.uuid)) continue;
                    if (!logout.dimension.equals(mc.level.dimension())) continue;

                    Vec3 playerPos = mc.player.position();
                    float dist = (float) playerPos.distanceTo(logout.pos);

                    // Respect the LogoutSpots module's max render distance
                    if (dist > logoutModule.range.get()) continue;

                    IRC.PresenceSnapshot presence = logout.ircPresence;
                    float displayHealth = presence != null ? presence.totalHealth() : logout.health;
                    int ircTotems = presence != null ? presence.totems() : -1;
                    int pops = presence != null ? 0 : logout.totemPops;
                    int displayTotems = ircTotems >= 0 ? ircTotems : 0;
                    boolean hasIrc = presence != null;

                    RelationsConfig.RelationEntry relation = RelationsConfig.get().get(logout.name);
                    int nameColor;
                    if (relation != null) {
                        nameColor = ConfigManager.get().getRelationColor(relation.getType());
                    } else {
                        nameColor = textColor;
                    }

                    PlayerSkin skin = null;
                    if (showFaces) {
                        PlayerInfo info = mc.getConnection() != null
                                ? mc.getConnection().getPlayerInfo(logout.uuid) : null;
                        skin = info != null ? info.getSkin() : SkinCache.get().getCached(logout.uuid);
                    }

                    entries.add(new PlayerLine(logout.name, dist, displayHealth, 0,
                            displayTotems, pops, nameColor, hasIrc, skin, logout.getOfflineDuration(), false));
                }
            }
        }

        if (entries.isEmpty()) {
            if (inEditor) {
                width = font.width("(no players)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        sortEntries();
        computeDimensions(font);
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        float alpha = getEditorAlpha();

        if (entries.isEmpty()) {
            if (inEditor) {
                int color = applyAlpha(0xFF888888, alpha);
                graphics.drawString(font, "(no players)", x + 1, y + 1, color, true);
            }
            return;
        }

        Alignment resolved = resolveAlignment();
        int lineH = Math.max(font.lineHeight, showFaces ? faceSize : font.lineHeight);
        int cy = y;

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
            int titleColor = applyAlpha(textColor, alpha);
            graphics.drawString(font, titleComp, titleX, cy, titleColor, true);
            cy += font.lineHeight + effectiveLineGap();
        }

        for (PlayerLine entry : entries) {
            int textY = cy + (lineH - font.lineHeight) / 2;

            // Compute content width for this line
            int contentW = 0;
            if (showFaces) contentW += faceSize + faceGap;
            contentW += font.width(entry.name);
            if (showHealth) {
                float total = entry.health + entry.absorption;
                contentW += 4 + font.width(String.format(Locale.ROOT, "%.0f", total));
            }
            if (showTotems && entry.totems > 0) {
                contentW += 4 + font.width(String.valueOf(entry.totems));
            }
            if (showTotems && entry.pops > 0) {
                contentW += 4 + font.width("-" + entry.pops);
            }
            if (showDistance) {
                contentW += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));
            }
            if (showIrcPresence && entry.hasIrc) {
                contentW += 4 + IRC.IRC_ICON_SIZE;
            }
            if (entry.isLogout()) {
                contentW += 4 + font.width(entry.offlineDuration);
            }

            int indent = effectiveItemIndent();
            int leftEdge = x + 1 + indent;
            int rightEdge = x + width - 1 - indent;
            int lineStart = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - contentW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - contentW) / 2;
            };

            int cx = lineStart;

            // Face
            if (showFaces && entry.skin != null) {
                int faceY = cy + (lineH - faceSize) / 2;
                PlayerFaceRenderer.draw(graphics, entry.skin, cx, faceY, faceSize);
                cx += faceSize + faceGap;
            } else if (showFaces) {
                cx += faceSize + faceGap; // reserve space even without skin
            }

            // Name
            if (entry.italic) {
                graphics.drawString(font, Component.literal(entry.name).withStyle(Style.EMPTY.withItalic(true)), cx, textY, applyAlpha(entry.nameColor, alpha), true);
            } else {
                graphics.drawString(font, entry.name, cx, textY, applyAlpha(entry.nameColor, alpha), true);
            }
            cx += font.width(entry.name);

            // Health
            if (showHealth) {
                cx += 4;
                float total = entry.health + entry.absorption;
                String healthStr = String.format(Locale.ROOT, "%.0f", total);
                int healthCol = applyAlpha(healthColor(total), alpha);
                graphics.drawString(font, healthStr, cx, textY, healthCol, true);
                cx += font.width(healthStr);
            }

            // Totems (IRC only)
            if (showTotems && entry.totems > 0) {
                cx += 4;
                String totemStr = String.valueOf(entry.totems);
                graphics.drawString(font, totemStr, cx, textY, applyAlpha(0xFFFFFF55, alpha), true);
                cx += font.width(totemStr);
            }

            // Pops (non-IRC only)
            if (showTotems && entry.pops > 0) {
                cx += 4;
                String popStr = "-" + entry.pops;
                graphics.drawString(font, popStr, cx, textY, applyAlpha(0xFFFF5555, alpha), true);
                cx += font.width(popStr);
            }

            // Distance
            if (showDistance) {
                cx += 4;
                String distStr = String.format(Locale.ROOT, "%.0fm", entry.distance);
                graphics.drawString(font, distStr, cx, textY, applyAlpha(0xFFAAAAAA, alpha), true);
                cx += font.width(distStr);
            }

            // IRC presence icon
            if (showIrcPresence && entry.hasIrc) {
                Identifier brandIcon = IRC.getBrandIcon(entry.name);
                if (brandIcon != null) {
                    cx += 4;
                    int iconY = cy + (lineH - IRC.IRC_ICON_SIZE) / 2;
                    graphics.blit(RenderPipelines.GUI_TEXTURED, brandIcon,
                            cx, iconY, 0f, 0f,
                            IRC.IRC_ICON_SIZE, IRC.IRC_ICON_SIZE,
                            IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE,
                            IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE, -1);
                    cx += IRC.IRC_ICON_SIZE;
                }
            }

            // Offline duration (logout spots only)
            if (entry.isLogout()) {
                cx += 4;
                graphics.drawString(font, entry.offlineDuration, cx, textY, applyAlpha(0xFFFF5555, alpha), true);
                cx += font.width(entry.offlineDuration);
            }

            cy += lineH + effectiveLineGap();
        }
    }

    // ─── Helpers ───

    private void sortEntries() {
        Comparator<PlayerLine> cmp = switch (sortMode) {
            case DISTANCE -> Comparator.comparingDouble(e -> e.distance);
            case NAME -> Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
            case HEALTH -> Comparator.comparingDouble((PlayerLine e) -> e.health + e.absorption).reversed();
        };
        entries.sort(cmp);
    }

    private void computeDimensions(Font font) {
        int lineH = Math.max(font.lineHeight, showFaces ? faceSize : font.lineHeight);
        int maxW = 0;

        // Title line
        if (showTitle) {
            Component titleComp = resolveTitleComponent();
            maxW = Math.max(maxW, font.width(titleComp));
        }

        for (PlayerLine entry : entries) {
            int w = 1 + itemIndent; // left padding + indent
            if (showFaces) w += faceSize + faceGap;
            w += font.width(entry.name);
            if (showHealth) {
                float total = entry.health + entry.absorption;
                w += 4 + font.width(String.format(Locale.ROOT, "%.0f", total));
            }
            if (showTotems && entry.totems > 0) {
                w += 4 + font.width(String.valueOf(entry.totems));
            }
            if (showTotems && entry.pops > 0) {
                w += 4 + font.width("-" + entry.pops);
            }
            if (showDistance) {
                w += 4 + font.width(String.format(Locale.ROOT, "%.0fm", entry.distance));
            }
            if (showIrcPresence && entry.hasIrc && IRC.getBrandIcon(entry.name) != null) {
                w += 4 + IRC.IRC_ICON_SIZE;
            }
            if (entry.isLogout()) {
                w += 4 + font.width(entry.offlineDuration);
            }
            w += 1; // right padding
            if (w > maxW) maxW = w;
        }

        width = maxW;
        int totalItems = (showTitle ? 1 : 0) + entries.size();
        height = entries.size() * lineH + (showTitle ? font.lineHeight : 0)
                + (totalItems > 1 ? effectiveLineGap() * (totalItems - 1) : 0) + PAD_V * 2;
    }

    @Override
    protected String resolveTitle() {
        String t = titleTemplate.replace("{this.length}", Integer.toString(entries.size()));
        return TemplateTextHud.evaluate(t, !areConditionsMet());
    }

    private static boolean isNametagHiddenByTeam(Minecraft mc, Player player) {
        PlayerTeam team = player.getTeam();
        if (team == null) return false;
        Team.Visibility vis = team.getNameTagVisibility();
        return switch (vis) {
            case NEVER -> true;
            case HIDE_FOR_OTHER_TEAMS -> mc.player == null || mc.player.getTeam() != team;
            case HIDE_FOR_OWN_TEAM   -> mc.player != null && mc.player.getTeam() == team;
            default -> false; // ALWAYS
        };
    }

    private static int healthColor(float health) {
        float t = Math.max(0f, Math.min(1f, health / 20f));
        int rgb = java.awt.Color.HSBtoRGB(t / 3f, 1f, 1f);
        return 0xFF000000 | (rgb & 0x00FFFFFF);
    }

    private record PlayerLine(String name, float distance, float health, float absorption,
                               int totems, int pops, int nameColor, boolean hasIrc, PlayerSkin skin,
                               String offlineDuration, boolean italic) {
        boolean isLogout() { return offlineDuration != null; }
    }
}
