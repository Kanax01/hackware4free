package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.UUID;

/**
 * Phantom HUD element representing the vanilla boss-bar cluster (top-center).
 * Draggable in the editor; offsets vanilla rendering via
 * {@link #pushOffset}/{@link #popOffset}. In the editor a placeholder bar is
 * drawn at half opacity when no boss bar is currently active.
 */
public class BossBarHud extends HudElement {

    /* ── Sprite identifiers (pink bar used as placeholder) ─────── */
    private static final Identifier PLACEHOLDER_BG = Identifier.withDefaultNamespace("boss_bar/pink_background");
    private static final Identifier PLACEHOLDER_FG = Identifier.withDefaultNamespace("boss_bar/pink_progress");

    /* ── Cluster dimensions (vanilla pixels) ───────────────────── */
    /** Width of a single boss bar (vanilla). */
    private static final int CLUSTER_WIDTH  = 182;
    /** Height of the cluster: 9px text above + 5px bar = 14. */
    private static final int CLUSTER_HEIGHT = 14;
    /** Default Y of the text-top above the first vanilla bar (bar y=12 - 9 = 3). */
    private static final int DEFAULT_TOP_Y  = 3;

    private static BossBarHud instance;
    private static boolean offsetPushed;
    private boolean inEditor;

    public BossBarHud() {
        super("boss-bar", 0, DEFAULT_TOP_Y, Anchor.TOP_CENTER);
        instance = this;
    }

    public static BossBarHud getInstance() { return instance; }

    @Override
    public boolean canResetToDefault() { return true; }

    /**
     * Hide (and therefore collapse) the element when no boss bar is active so
     * that surrounding list/group siblings re-flow. The editor preview always
     * stays visible so it can be dragged.
     */
    @Override
    public boolean areConditionsMet() {
        if (!super.areConditionsMet()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ClickGUIScreen) return true;
        var overlay = mc.gui != null ? mc.gui.getBossOverlay() : null;
        if (overlay == null) return false;
        var events = ((me.hackware.client.mixin.BossHealthOverlayAccessor) overlay).hackware$getEvents();
        return events != null && !events.isEmpty();
    }

    // ─── Size / Position ─────────────────────────────────────────

    @Override
    protected void updateSize(Font font) {
        float hs = hudScale();
        width  = Math.round(CLUSTER_WIDTH  / hs);
        height = Math.round(CLUSTER_HEIGHT / hs);
    }

    @Override
    public void clamp(int screenWidth, int screenHeight) {
        if (width  > 0) x = Math.max(0, Math.min(x, screenWidth  - width));
        if (height > 0) y = Math.max(0, Math.min(y, screenHeight - height));
    }

    // ─── Rendering ───────────────────────────────────────────────

    @Override
    public void render(GuiGraphics graphics, Font font, float textScale) {
        // In-world: vanilla draws via push/popOffset matrix, so this is a no-op
        // beyond keeping size up to date.
        updateSize(font);
    }

    @Override
    public void renderEditor(GuiGraphics graphics, Font font, float textScale) {
        inEditor = true;
        super.renderEditor(graphics, font, textScale);
        inEditor = false;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        Minecraft mc = Minecraft.getInstance();

        if (!inEditor && mc.level != null) return;

        float hs = hudScale();
        float scale = 1.0f / hs;

        var pose = graphics.pose();
        pose.pushMatrix();
        // Work in vanilla pixel coordinates within the 182×14 cluster.
        pose.translate(x, y);
        pose.scale(scale, scale);

        boolean haveLiveBar = false;
        Component label = Component.literal("Boss Bar");
        float progress = 1.0f;

        BossHealthOverlay overlay = mc.gui != null ? mc.gui.getBossOverlay() : null;
        Map<UUID, LerpingBossEvent> events = overlay != null
                ? ((me.hackware.client.mixin.BossHealthOverlayAccessor) overlay).hackware$getEvents()
                : null;
        if (events != null && !events.isEmpty()) {
            LerpingBossEvent first = events.values().iterator().next();
            label = first.getName();
            progress = first.getProgress();
            haveLiveBar = true;
        }

        int alpha = haveLiveBar ? 0xFF : 0x80;
        int color = (alpha << 24) | 0xFFFFFF;
        int textColor = (alpha << 24) | 0xFFFFFF;

        // Name (centered, sitting above the bar)
        int tw = font.width(label);
        int tx = (CLUSTER_WIDTH - tw) / 2;
        graphics.drawString(font, label, tx, 0, textColor, false);

        // Bar background (full width)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PLACEHOLDER_BG,
                182, 5, 0, 0, 0, 9, 182, 5, color);
        // Bar progress
        int progressWidth = (int) (progress * 182.0f);
        if (progressWidth > 0) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PLACEHOLDER_FG,
                    182, 5, 0, 0, 0, 9, progressWidth, 5, color);
        }

        pose.popMatrix();
    }

    // ─── Vanilla offset helpers (called from GuiMixin) ───────────

    public static void pushOffset(GuiGraphics graphics) {
        offsetPushed = false;
        if (instance == null) return;
        Minecraft mc = Minecraft.getInstance();

        float hs = hudScale();
        int sw = (int) (mc.getWindow().getGuiScaledWidth()  / hs);
        int sh = (int) (mc.getWindow().getGuiScaledHeight() / hs);

        // Skip resolve() when the editor is open — the editor sets x,y
        // directly during drag, and resolve() would overwrite them.
        if (!(mc.screen instanceof ClickGUIScreen)) {
            instance.resolve(sw, sh);
        }

        int guiW = mc.getWindow().getGuiScaledWidth();

        int defaultGuiX = guiW / 2 - 91;
        int defaultGuiY = DEFAULT_TOP_Y;

        float currentGuiX = instance.getX() * hs;
        float currentGuiY = instance.getY() * hs;

        float dx = currentGuiX - defaultGuiX;
        float dy = currentGuiY - defaultGuiY;
        if (dx == 0f && dy == 0f) return;

        graphics.pose().pushMatrix();
        graphics.pose().translate(dx, dy);
        offsetPushed = true;
    }

    public static void popOffset(GuiGraphics graphics) {
        if (offsetPushed) {
            graphics.pose().popMatrix();
            offsetPushed = false;
        }
    }
}
