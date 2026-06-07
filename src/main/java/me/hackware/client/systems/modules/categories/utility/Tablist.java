package me.hackware.client.systems.modules.categories.utility;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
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
 *   <li><b>Extras</b> — show custom presence info like health, totems, and status data next to connected players.</li>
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
    public final BooleanSetting visualRange = filtering.addSettings(new BooleanSetting("Visual Range", "Include players within visual range."));

    public final NumberSetting<Integer> size = addSettings(new NumberSetting<Integer>("Max Size", "Maximum number of players shown in the tab list.", 80).range(1, 1000).step(1));
    public final EnumSetting<PingMode> pingMode = addSettings(new EnumSetting<PingMode>("Ping Mode").defaultValue(PingMode.BARS).description("How to display ping in the tab list."));
    public final BooleanSetting showPops = addSettings(new BooleanSetting("Show Pops", "Show totem pop count on the right side of the tab list.", true));
    public final BooleanSetting showLayers = addSettings(new BooleanSetting("Show Layers", "Force the hat layer to render on all player heads."));

    private static final int EXTRA_GAP = 4;

    /** Cached max extra width needed for custom tab list rendering. */
    private int extraWidth = 0;
    /** Cached extra width needed when numeric ping text is wider than vanilla's 11px bars. */
    private int numericPingExtraWidth = 0;

    /* ─── constructor ─── */

    public Tablist() {
        super("Tablist", "Customise the player tab list", Category.UTILITY);
        INSTANCE = this;
    }

    /* ─── extra rendering ─── */

    /**
     * Render additional per-player info for a single tab list entry.
     * Drawn right-to-left from just before the ping area: TOtem, HP.
     * Visual order left-to-right: HP  TOTEM  (PING)
     *
     * @param graphics    the gui graphics context
     * @param entry       the player info entry
     * @param columnWidth column width per entry (vanilla param {@code i})
     * @param entryX      entry X screen position (vanilla param {@code j})
     * @param entryY      entry Y screen position (vanilla param {@code k})
     * @param pingWidth   width in pixels reserved for the ping indicator at the right edge
     */
    public void renderExtraInfo(GuiGraphics graphics, PlayerInfo entry,
                                int columnWidth, int entryX, int entryY,
                                int pingWidth) {
        // No extra info by default.
    }

    /**
     * Render totem pop count for a single tab list entry.
     * Draws right-to-left from just before the ping area.
     * Only renders if the player has popped at least one totem.
     */
    public void renderPopInfo(GuiGraphics graphics, PlayerInfo entry,
                              int columnWidth, int entryX, int entryY,
                              int pingWidth) {
        if (!showPops.get()) return;

        UUID uuid = entry.getProfile().id();
        int pops = TotemPopTracker.get().getPops(uuid);
        if (pops <= 0) return;

        Font font = Minecraft.getInstance().font;
        String text = "-" + pops;
        int tw = font.width(text);

        // Draw right-to-left, starting just before the ping area
        int curX = entryX + columnWidth;
        if (pingWidth > 0) curX -= pingWidth + EXTRA_GAP;
        curX -= tw;

        graphics.drawString(font, text, curX, entryY, 0xFFFF5555);
    }

    /**
     * Recalculate the maximum extra width needed for additional segments across
     * the given player list. Called once per frame from getPlayerInfos.
     */
    public void updateExtraWidth(List<PlayerInfo> entries) {
        if (!isEnabled()) {
            extraWidth = 0;
            numericPingExtraWidth = 0;
            return;
        }

        Font font = Minecraft.getInstance().font;

        // Track max numeric ping overflow across ALL players
        int maxPingExtra = 0;
        if (pingMode.get() == PingMode.NUMERIC) {
            for (PlayerInfo entry : entries) {
                int pw = font.width(entry.getLatency() + "ms");
                int extra = pw - 11; // vanilla reserves 11px for ping bars
                if (extra > maxPingExtra) maxPingExtra = extra;
            }
        }
        numericPingExtraWidth = maxPingExtra;

        int maxPopWidth = 0;
        if (showPops.get()) {
            for (PlayerInfo entry : entries) {
                int pops = TotemPopTracker.get().getPops(entry.getProfile().id());
                if (pops > 0) {
                    int pw = font.width("-" + pops) + EXTRA_GAP;
                    if (pw > maxPopWidth) maxPopWidth = pw;
                }
            }
        }
        extraWidth = Math.max(0, maxPopWidth);
    }

    /**
     * @return cached extra width needed for additional segments (pixels).
     *         When ping is hidden, we reclaim vanilla's built-in 11px ping
     *         padding so the column doesn't have dead space.
     */
    public int getExtraWidth() {
        int w = extraWidth;
        PingMode mode = pingMode.get();
        if (w > 0 && mode == PingMode.NONE) {
            // Reclaim vanilla's 11px ping reservation when ping is hidden
            w = Math.max(0, w - 11);
        } else if (w > 0) {
            // Vanilla's column formula has 13px after the name (11 ping + 2 padding).
            // Our extra info gap is EXTRA_GAP (4px), so we need 2px more than the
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
