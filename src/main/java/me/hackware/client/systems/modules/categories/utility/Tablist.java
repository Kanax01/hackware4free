package me.hackware.client.systems.modules.categories.utility;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * Tablist — customises the player tab list overlay.
 * <ul>
 *   <li><b>Filtering</b> — only show self plus checked categories (friends, enemies, visual range).</li>
 *   <li><b>Colors</b> — custom name colors for friends, enemies, and yourself.</li>
 *   <li><b>IRC</b> — show IRC presence info (health, totems, logo) next to connected players.</li>
 * </ul>
 */
public class Tablist extends Module {

    /* ─── singleton accessor (used by mixin) ─── */

    private static Tablist INSTANCE;

    public static Tablist get() {
        return INSTANCE;
    }
    public enum PingMode { BARS, NUMERIC, NONE }

    public final SettingGroup filtering = addSettings(new SettingGroup("Filtering", "Apply filters to the tab list.").toggleable());
    public final BooleanSetting filterFriends = filtering.addSettings(new BooleanSetting("Friends", "Include friends in the tab list."));
    public final BooleanSetting filterEnemies = filtering.addSettings(new BooleanSetting("Enemies", "Include enemies in the tab list."));
    public final BooleanSetting filterIrc = filtering.addSettings(new BooleanSetting("IRC Players", "Include all online IRC players regardless of relation."));
    public final BooleanSetting visualRange = filtering.addSettings(new BooleanSetting("Visual Range", "Include players within visual range."));

    public final SettingGroup irc = addSettings(new SettingGroup("IRC Presence", "Show IRC presence info on the tab list.").toggleable().defaultValue(true));
    public final BooleanSetting ircShowHealth = irc.addSettings(new BooleanSetting("Health", "Display health values from IRC.", true));
    public final BooleanSetting ircShowTotems = irc.addSettings(new BooleanSetting("Totems", "Display totem counts from IRC.", true));

    public final NumberSetting<Integer> size = addSettings(new NumberSetting<Integer>("Max Size", "Maximum number of players shown in the tab list.", 80).range(1, 1000).step(1));
    public final EnumSetting<PingMode> pingMode = addSettings(new EnumSetting<PingMode>("Ping Mode").defaultValue(PingMode.BARS).description("How to display ping in the tab list."));
    public final BooleanSetting showPops = addSettings(new BooleanSetting("Show Pops", "Show totem pop count on the right side for non-IRC players.", true));
    public final BooleanSetting showLayers = addSettings(new BooleanSetting("Show Layers", "Force the hat layer to render on all player heads."));

    private static final int IRC_GAP = 4;

    /** Cached max extra width needed for IRC segments across current player list. */
    private int ircExtraWidth = 0;
    /** Cached extra width needed when numeric ping text is wider than vanilla's 11px bars. */
    private int numericPingExtraWidth = 0;

    /* ─── constructor ─── */

    public Tablist() {
        super("Tablist", "Customise the player tab list", Category.UTILITY);
        INSTANCE = this;
    }

    /* ─── IRC rendering ─── */

    /**
     * Render IRC presence info for a single tab list entry.
     * Drawn right-to-left from just before the ping area: LOGO, TOTEM, HP.
     * Visual order left-to-right: HP  TOTEM  LOGO  (PING)
     *
     * @param graphics    the gui graphics context
     * @param entry       the player info entry
     * @param columnWidth column width per entry (vanilla param {@code i})
     * @param entryX      entry X screen position (vanilla param {@code j})
     * @param entryY      entry Y screen position (vanilla param {@code k})
     * @param pingWidth   width in pixels reserved for the ping indicator at the right edge
     */
    public void renderIrcInfo(GuiGraphics graphics, PlayerInfo entry,
                              int columnWidth, int entryX, int entryY,
                              int pingWidth) {
        if (!irc.get()) return;

        IRC.PresenceSnapshot presence = IRC.getPresenceSnapshot(entry.getProfile().name());
        if (presence == null) return;

        float health = presence.health();
        float absorption = presence.absorption();
        int totems = presence.totems();

        Font font = Minecraft.getInstance().font;

        // Draw right-to-left, starting just before the ping area
        int curX = entryX + columnWidth;
        if (pingWidth > 0) curX -= pingWidth + IRC_GAP;

        // Logo (rightmost IRC element, just left of ping)
        Identifier brandIcon = irc.get() ? IRC.getBrandIcon(entry.getProfile().name()) : null;
        if (brandIcon != null) {
            curX -= IRC.IRC_ICON_SIZE;
            graphics.blit(RenderPipelines.GUI_TEXTURED, brandIcon,
                    curX, entryY, 0f, 0f,
                    IRC.IRC_ICON_SIZE, IRC.IRC_ICON_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE,
                    IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE, -1);
            curX -= IRC_GAP;
        }

        // Totems
        if (ircShowTotems.get() && totems > 0) {
            String text = String.valueOf(totems);
            int tw = font.width(text);
            curX -= tw;
            graphics.drawString(font, text, curX, entryY, 0xFFFFFF55);
            curX -= IRC_GAP;
        }

        // Health (leftmost)
        if (ircShowHealth.get() && health >= 0) {
            float total = health + absorption;
            String text = String.format(Locale.ROOT, "%.0f", total);
            int tw = font.width(text);
            curX -= tw;
            graphics.drawString(font, text, curX, entryY, healthColor(total));
        }
    }

    /**
     * Render totem pop count for a single tab list entry (non-IRC players only).
     * Draws right-to-left from just before the ping area.
     * Only renders if the player is NOT on IRC and has popped at least one totem.
     */
    public void renderPopInfo(GuiGraphics graphics, PlayerInfo entry,
                              int columnWidth, int entryX, int entryY,
                              int pingWidth) {
        if (!showPops.get()) return;

        // Skip IRC players — they have their own totem count from IRC presence
        String rawJson = IRC.getRawPresence(entry.getProfile().name());
        if (rawJson != null) return;

        UUID uuid = entry.getProfile().id();
        int pops = TotemPopTracker.get().getPops(uuid);
        if (pops <= 0) return;

        Font font = Minecraft.getInstance().font;
        String text = "-" + pops;
        int tw = font.width(text);

        // Draw right-to-left, starting just before the ping area
        int curX = entryX + columnWidth;
        if (pingWidth > 0) curX -= pingWidth + IRC_GAP;
        curX -= tw;

        graphics.drawString(font, text, curX, entryY, 0xFFFF5555);
    }

    /**
     * Recalculate the maximum extra width needed for IRC segments across
     * the given player list. Called once per frame from getPlayerInfos.
     */
    public void updateIrcExtraWidth(List<PlayerInfo> entries) {
        if (!isEnabled()) {
            ircExtraWidth = 0;
            numericPingExtraWidth = 0;
            return;
        }

        Font font = Minecraft.getInstance().font;

        // Track max numeric ping overflow across ALL players (not just IRC ones)
        int maxPingExtra = 0;
        if (pingMode.get() == PingMode.NUMERIC) {
            for (PlayerInfo entry : entries) {
                int pw = font.width(entry.getLatency() + "ms");
                int extra = pw - 11; // vanilla reserves 11px for ping bars
                if (extra > maxPingExtra) maxPingExtra = extra;
            }
        }
        numericPingExtraWidth = maxPingExtra;

        if (!irc.get()) {
            ircExtraWidth = 0;
            return;
        }

        int max = 0;

        for (PlayerInfo entry : entries) {
            IRC.PresenceSnapshot presence = IRC.getPresenceSnapshot(entry.getProfile().name());
            if (presence == null) continue;

            float health = presence.health();
            float absorption = presence.absorption();
            int totems = presence.totems();

            int w = 0;
            if (ircShowHealth.get() && health >= 0) {
                float total = health + absorption;
                w += font.width(String.format(Locale.ROOT, "%.0f", total)) + IRC_GAP + 8;
            }
            if (ircShowTotems.get() && totems > 0) {
                w += font.width(String.valueOf(totems)) + IRC_GAP;
            }
            if (irc.get() && IRC.getBrandIcon(entry.getProfile().name()) != null) {
                w += IRC.IRC_ICON_SIZE + IRC_GAP;
            }
            if (w > max) max = w;
        }

        ircExtraWidth = max;

        // Also account for pop text width for non-IRC players
        if (showPops.get()) {
            int maxPopWidth = 0;
            for (PlayerInfo entry : entries) {
                String rawJson2 = IRC.getRawPresence(entry.getProfile().name());
                if (rawJson2 != null) continue; // IRC players don't show pops
                int pops = TotemPopTracker.get().getPops(entry.getProfile().id());
                if (pops > 0) {
                    int pw = font.width("-" + pops) + IRC_GAP;
                    if (pw > maxPopWidth) maxPopWidth = pw;
                }
            }
            if (maxPopWidth > max) ircExtraWidth = maxPopWidth;
        }
    }

    /**
     * @return cached extra width needed for IRC segments (pixels).
     *         When ping is hidden, we reclaim vanilla's built-in 11px ping
     *         padding so the column doesn't have dead space.
     */
    public int getIrcExtraWidth() {
        int w = ircExtraWidth;
        PingMode mode = pingMode.get();
        if (w > 0 && mode == PingMode.NONE) {
            // Reclaim vanilla's 11px ping reservation when ping is hidden
            w = Math.max(0, w - 11);
        } else if (w > 0) {
            // Vanilla's column formula has 13px after the name (11 ping + 2 padding).
            // Our IRC-to-ping gap is IRC_GAP (4px), so we need 2px more than the
            // built-in 2px padding to prevent content from overflowing the cell.
            w += 2;
        }
        // Add extra width when numeric ping text is wider than vanilla's 11px bars
        w += numericPingExtraWidth;
        return w;
    }

    /* ─── helpers ─── */

    private static int healthColor(float health) {
        float t = Math.max(0f, Math.min(1f, health / 20f));
        int rgb = java.awt.Color.HSBtoRGB(t / 3f, 1f, 1f);
        return 0xFF000000 | (rgb & 0x00FFFFFF);
    }
}
