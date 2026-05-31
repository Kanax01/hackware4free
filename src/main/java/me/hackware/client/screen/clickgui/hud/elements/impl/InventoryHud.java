package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.EnumNames;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * HUD element that displays the player's 9×3 inventory grid.
 * Supports Texture, Transparent, and Flat background modes with configurable ARGB color.
 */
public class InventoryHud extends HudElement {

    private static final Identifier TEXTURE =
        Identifier.fromNamespaceAndPath("hackware", "textures/gui/container/9x3.png");

    // Texture dimensions (176×67 standard container sprite)
    private static final int TEX_W = 176;
    private static final int TEX_H = 67;
    private static final int BORDER_LEFT   = 8;
    private static final int BORDER_RIGHT  = 6;
    private static final int BORDER_TOP    = 7;
    private static final int BORDER_BOTTOM = 6;

    // Slot layout within the texture
    private static final int SLOT_OFFSET_X = 8;
    private static final int SLOT_OFFSET_Y = 7;
    private static final int SLOT_SIZE     = 18;

    public enum Background {
        NONE("NONE", 9 * SLOT_SIZE, 3 * SLOT_SIZE),
        TEXTURE("TEXTURE", TEX_W, TEX_H);

        private final String displayName;
        public final int width, height;
        Background(String displayName, int width, int height) {
            this.displayName = displayName;
            this.width = width;
            this.height = height;
        }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private Background background = Background.TEXTURE;
    private int backgroundColor = 0xC8FFFFFF; // ARGB: slight transparency, white tint

    public InventoryHud() {
        super("inventory", 4, 80);
        loadSettings();
        calculateSize();
    }

    public InventoryHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
        calculateSize();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + getId() + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        Object bg = cfg.getHudSetting(key("background"), null);
        if (bg instanceof String s) {
            try { background = Background.valueOf(s); } catch (IllegalArgumentException ignored) {}
        }
        Object col = cfg.getHudSetting(key("backgroundColor"), null);
        if (col instanceof Number n) backgroundColor = n.intValue();
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Public getters/setters ───

    public Background getBackground() { return background; }
    public void setBackground(Background v) {
        background = v;
        calculateSize();
        save("background", v);
    }

    public int getBackgroundColor() { return backgroundColor; }
    public void setBackgroundColor(int v) { backgroundColor = v; save("backgroundColor", v); }

    // ─── Size ───

    private void calculateSize() {
        width = background.width;
        height = background.height;
    }

    @Override
    protected void updateSize(Font font) {
        calculateSize();
    }

    // ─── Rendering ───

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        Minecraft mc = Minecraft.getInstance();
        float alpha = getEditorAlpha();
        int drawColor = applyAlpha(backgroundColor, alpha);

        // Draw background
        if (background != Background.NONE) {
            drawBackground(graphics, x, y, drawColor);
        }

        if (mc.player == null) return;

        // Compute item offsets depending on background mode
        int slotBaseX = background == Background.TEXTURE ? x + SLOT_OFFSET_X : x;
        int slotBaseY = background == Background.TEXTURE ? y + SLOT_OFFSET_Y : y;

        // Render inventory items
        RenderUtils.forceNearestItems = true;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                ItemStack stack = mc.player.getInventory().getItem(row * 9 + col + 9);
                if (stack == null || stack.isEmpty()) continue;

                int itemX = slotBaseX + col * SLOT_SIZE;
                int itemY = slotBaseY + row * SLOT_SIZE;

                graphics.renderItem(stack, itemX, itemY);
                graphics.renderItemDecorations(font, stack, itemX, itemY);
            }
        }
        RenderUtils.forceNearestItems = false;
    }

    private void drawBackground(GuiGraphics graphics, int bx, int by, int color) {
        if (background == Background.TEXTURE) {
            blitNineSlice(graphics, TEXTURE, bx, by, width, height, color,
                    TEX_W, TEX_H, BORDER_LEFT, BORDER_RIGHT, BORDER_TOP, BORDER_BOTTOM);
        }
    }

    private static int applyAlpha(int argb, float alpha) {
        int a = (argb >>> 24) & 0xFF;
        a = (int) (a * alpha);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private static void blitNineSlice(GuiGraphics graphics, Identifier texture,
                                      int bx, int by, int w, int h, int color,
                                      int texW, int texH, int bL, int bR, int bT, int bB) {
        int midW = w - bL - bR;
        int midH = h - bT - bB;
        int srcMidW = texW - bL - bR;
        int srcMidH = texH - bT - bB;
        int srcR = texW - bR;
        int srcB = texH - bB;

        // Corners
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx, by, 0f, 0f, bL, bT, bL, bT, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + w - bR, by, (float) srcR, 0f, bR, bT, bR, bT, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx, by + h - bB, 0f, (float) srcB, bL, bB, bL, bB, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + w - bR, by + h - bB, (float) srcR, (float) srcB, bR, bB, bR, bB, texW, texH, color);

        // Edges
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + bL, by, (float) bL, 0f, midW, bT, srcMidW, bT, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + bL, by + h - bB, (float) bL, (float) srcB, midW, bB, srcMidW, bB, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx, by + bT, 0f, (float) bT, bL, midH, bL, srcMidH, texW, texH, color);
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + w - bR, by + bT, (float) srcR, (float) bT, bR, midH, bR, srcMidH, texW, texH, color);

        // Center
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            bx + bL, by + bT, (float) bL, (float) bT, midW, midH, srcMidW, srcMidH, texW, texH, color);
    }
}
