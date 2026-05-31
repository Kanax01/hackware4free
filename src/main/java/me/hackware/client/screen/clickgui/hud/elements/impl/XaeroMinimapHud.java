package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.compat.xaero.XaeroMinimapCompat;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Phantom HUD element that proxies Xaero's Minimap. Drag/group/list operations
 * in the editor work as usual; on every render frame the element pushes its
 * resolved screen position into Xaero's {@code BuiltInHudModules.MINIMAP}
 * transform so Xaero draws the minimap at the new spot. The element's size
 * dynamically tracks Xaero's current minimap dimensions.
 *
 * <p>Only registered when {@code xaerominimap} is present at runtime; otherwise
 * {@link #areConditionsMet()} returns {@code false} and the element collapses
 * in any containing list/group.
 */
public class XaeroMinimapHud extends HudElement {

    /** Fallback size if Xaero hasn't initialised a session yet. */
    private static final int FALLBACK_SIZE = 64;
    /** Maximum value the bounding-box padding slider can take. */
    public static final int MAX_PADDING = 32;

    private static XaeroMinimapHud instance;

    /**
     * Pixels (in hud-coord space) to trim from each side of Xaero's reported
     * minimap rectangle. Xaero reserves padding around the visible map circle
     * for compass labels — this lets the user pull the bounding box in so it
     * hugs the actual map.
     */
    private int padding;

    public XaeroMinimapHud() {
        super("xaero-minimap", 4, 4, Anchor.TOP_LEFT);
        instance = this;
        loadSettings();
    }

    public static XaeroMinimapHud getInstance() { return instance; }

    @Override
    public boolean canResetToDefault() { return true; }

    @Override
    public boolean areConditionsMet() {
        return super.areConditionsMet() && XaeroMinimapCompat.isAvailable();
    }

    // ─── Settings ────────────────────────────────────────────────

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        Object m = cfg.getHudSetting(key("padding"), null);
        if (m instanceof Number n) padding = clampPadding(n.intValue());
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value);
        cfg.saveHudSettings();
    }

    private static int clampPadding(int v) { return Math.max(0, Math.min(v, MAX_PADDING)); }

    public int getPadding() { return padding; }
    public void setPadding(int v) { padding = clampPadding(v); save("padding", padding); }

    // ─── Size / Position ─────────────────────────────────────────

    @Override
    protected void updateSize(Font font) {
        float hs = hudScale();
        double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
        int w = XaeroMinimapCompat.getMinimapWidth(guiScale);
        int h = XaeroMinimapCompat.getMinimapHeight(guiScale);
        if (w <= 0) w = FALLBACK_SIZE;
        if (h <= 0) h = FALLBACK_SIZE;
        // Trim the bounding box by 2*padding (padding per side) so it can hug
        // the visible minimap. Padding is in hud-coord pixels.
        int trim = Math.max(0, padding) * 2;
        width  = Math.max(1, Math.round(w / hs) - trim);
        height = Math.max(1, Math.round(h / hs) - trim);
    }

    @Override
    public void clamp(int screenWidth, int screenHeight) {
        if (width  > 0) x = Math.max(0, Math.min(x, screenWidth  - width));
        if (height > 0) y = Math.max(0, Math.min(y, screenHeight - height));
    }

    // ─── Rendering ───────────────────────────────────────────────

    @Override
    public void render(GuiGraphics graphics, Font font, float textScale) {
        updateSize(font);
        applyPositionToXaero();
    }

    @Override
    public void renderEditor(GuiGraphics graphics, Font font, float textScale) {
        updateSize(font);
        applyPositionToXaero();

        // Xaero pauses its HUD render pass while a screen is open, so call it
        // manually so the user sees a live minimap follow the drag.
        //
        // The editor sets `pose.scale(hudScale)` for the surrounding draw
        // loop, but Xaero renders in raw screen-pixel space. Undo the hud
        // scaling so screen-pixel coordinates land at the correct on-screen
        // location, then restore the pose for the editor's bounding-box draw.
        Minecraft mc = Minecraft.getInstance();
        float hs = hudScale();
        var pose = graphics.pose();
        pose.pushMatrix();
        if (hs != 0f) pose.scale(1f / hs, 1f / hs);

        int paddingPx = Math.round(padding * hs);
        int screenX = Math.round(x * hs) - paddingPx;
        int screenY = Math.round(y * hs) - paddingPx;
        int screenW = Math.round(width  * hs) + paddingPx * 2;
        int screenH = Math.round(height * hs) + paddingPx * 2;
        XaeroMinimapCompat.renderManually(graphics, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false),
                screenX, screenY, screenW, screenH,
                mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                mc.getWindow().getGuiScale());

        pose.popMatrix();
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        // Xaero handles the actual minimap rendering during its own HUD pass.
    }

    /**
     * Push the element's current position (in screen/gui pixels) into Xaero's
     * minimap module so Xaero will render at that location this frame. Account
     * for the user-configured padding: the bounding box is the visible map, so
     * Xaero's full rect (which includes its built-in compass padding) sits
     * `padding` pixels outside the box on every side.
     */
    private void applyPositionToXaero() {
        if (!XaeroMinimapCompat.isAvailable()) return;
        float hs = hudScale();
        int paddingPx = Math.round(padding * hs);
        int screenX = Math.round(x * hs) - paddingPx;
        int screenY = Math.round(y * hs) - paddingPx;
        XaeroMinimapCompat.setTopLeftPosition(screenX, screenY);
    }
}
