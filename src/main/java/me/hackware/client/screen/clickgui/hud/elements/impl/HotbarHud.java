package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Phantom HUD element representing the vanilla hotbar cluster
 * (hotbar bar + XP bar + health/hunger bars + offhand slot).
 * Draggable in the editor; offsets vanilla rendering via
 * {@link #pushOffset}/{@link #popOffset}.
 * Can be added to lists/groups but cannot be deleted.
 */
public class HotbarHud extends HudElement {

    /* ── Sprite identifiers ────────────────────────────────────── */
    private static final Identifier HOTBAR_SPRITE     = Identifier.withDefaultNamespace("hud/hotbar");
    private static final Identifier SELECTION_SPRITE  = Identifier.withDefaultNamespace("hud/hotbar_selection");
    private static final Identifier OFFHAND_LEFT      = Identifier.withDefaultNamespace("hud/hotbar_offhand_left");
    private static final Identifier XP_BAR_BG_SPRITE  = Identifier.withDefaultNamespace("hud/experience_bar_background");
    private static final Identifier XP_BAR_FG_SPRITE  = Identifier.withDefaultNamespace("hud/experience_bar_progress");
    private static final Identifier HEART_CONTAINER   = Identifier.withDefaultNamespace("hud/heart/container");
    private static final Identifier HEART_FULL        = Identifier.withDefaultNamespace("hud/heart/full");
    private static final Identifier HEART_HALF        = Identifier.withDefaultNamespace("hud/heart/half");
    private static final Identifier FOOD_EMPTY        = Identifier.withDefaultNamespace("hud/food_empty");
    private static final Identifier FOOD_FULL         = Identifier.withDefaultNamespace("hud/food_full");
    private static final Identifier FOOD_HALF         = Identifier.withDefaultNamespace("hud/food_half");

    /* ── Cluster dimensions (vanilla pixels) ───────────────────── */
    /** Width of the hotbar bar (and central cluster). */
    private static final int CLUSTER_WIDTH  = 182;
    /** Full cluster height matching vanilla layout (hearts + XP + hotbar). */
    private static final int CLUSTER_HEIGHT = 39;
    /** Slim cluster height in creative mode (hotbar only, no hearts/food/XP). */
    private static final int CLUSTER_HEIGHT_SLIM = 22;
    private static final int HOTBAR_HEIGHT  = 22;

    public static int getHotbarHeight() { return HOTBAR_HEIGHT; }

    /**
     * Current vanilla cluster height in vanilla pixels, taking into account
     * the active game mode (creative omits hearts/food/XP).
     */
    private static int currentClusterHeight() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null) return CLUSTER_HEIGHT; // editor with no world: full preview
        boolean hearts = mc.gameMode.canHurtPlayer();
        boolean xp     = mc.gameMode.hasExperience();
        return (hearts || xp) ? CLUSTER_HEIGHT : CLUSTER_HEIGHT_SLIM;
    }

    private static boolean showHearts() {
        Minecraft mc = Minecraft.getInstance();
        return mc.gameMode == null || mc.gameMode.canHurtPlayer();
    }

    private static boolean showXp() {
        Minecraft mc = Minecraft.getInstance();
        return mc.gameMode == null || mc.gameMode.hasExperience();
    }

    private static HotbarHud instance;
    private static boolean offsetPushed;
    private boolean inEditor;

    public HotbarHud() {
        super("hotbar-cluster", 0, 0, Anchor.BOTTOM_CENTER);
        instance = this;
    }

    public static HotbarHud getInstance() { return instance; }

    @Override
    public boolean canResetToDefault() { return true; }

    /**
     * Collapse the hotbar slot in lists/groups when vanilla wouldn't draw it
     * (spectator mode, no local player). Editor preview stays visible so it
     * can be moved/grouped.
     */
    @Override
    public boolean areConditionsMet() {
        if (!super.areConditionsMet()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ClickGUIScreen) return true;
        Player p = mc.player;
        if (p == null) return false;
        if (p.isSpectator()) return false;
        return true;
    }

    // ─── Size / Position ─────────────────────────────────────────

    @Override
    protected void updateSize(Font font) {
        float hs = hudScale();
        width  = Math.round(CLUSTER_WIDTH       / hs);
        height = Math.round(currentClusterHeight() / hs);
    }

    /**
     * Always reserve the full hotbar width on the parent list/group, even
     * when collapsed in spectator mode, so siblings don't re-flow into the
     * hotbar's slot.
     */
    @Override
    public int getReservedWidth() { return Math.round(CLUSTER_WIDTH / hudScale()); }

    @Override
    public void clamp(int screenWidth, int screenHeight) {
        if (width  > 0) x = Math.max(0, Math.min(x, screenWidth  - width));
        if (height > 0) y = Math.max(0, Math.min(y, screenHeight - height));
    }

    // ─── Rendering ───────────────────────────────────────────────

    @Override
    public void render(GuiGraphics graphics, Font font, float textScale) {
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

        // In-world without editor: vanilla hotbar handles rendering via push/popOffset
        if (!inEditor && mc.level != null) return;

        float hs = hudScale();
        float scale = 1.0f / hs;

        var pose = graphics.pose();
        pose.pushMatrix();

        // Transform so we can use vanilla pixel coordinates within the 182×39 cluster
        pose.translate(x, y);
        pose.scale(scale, scale);

        Player player = mc.player;
        boolean hearts = showHearts();
        boolean xp = showXp();
        // In slim (creative) mode the hotbar moves up to y=0; otherwise y=17.
        int hotbarY = (hearts || xp) ? 17 : 0;

        // ── Hearts (y=0, left side) ──────────────────────────────
        if (hearts) {
            int health = player != null ? (int) Math.ceil(player.getHealth()) : 20;
            for (int i = 0; i < 10; i++) {
                int hx = i * 8;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_CONTAINER, hx, 0, 9, 9);
                int heartVal = (i + 1) * 2;
                if (health >= heartVal) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_FULL, hx, 0, 9, 9);
                } else if (health >= heartVal - 1) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_HALF, hx, 0, 9, 9);
                }
            }

            // ── Food (y=0, right side, right-to-left) ───────────────
            int foodLevel = player != null ? player.getFoodData().getFoodLevel() : 20;
            for (int i = 0; i < 10; i++) {
                int fx = 182 - 9 - i * 8;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_EMPTY, fx, 0, 9, 9);
                int foodVal = (i + 1) * 2;
                if (foodLevel >= foodVal) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_FULL, fx, 0, 9, 9);
                } else if (foodLevel >= foodVal - 1) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_HALF, fx, 0, 9, 9);
                }
            }
        }

        // ── XP bar (y=10) ───────────────────────────────────────
        if (xp) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, XP_BAR_BG_SPRITE,
                    0, 10, 182, 5);
            if (player != null) {
                int progressWidth = (int) (player.experienceProgress * 183.0f);
                if (progressWidth > 0) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, XP_BAR_FG_SPRITE,
                            182, 5, 0, 0, 0, 10, progressWidth, 5);
                }
                // XP level number (centered above the bar)
                int level = player.experienceLevel;
                if (level > 0) {
                    String lvl = String.valueOf(level);
                    int tw = font.width(lvl);
                    int tx = 91 - tw / 2;
                    int ty = 4;
                    graphics.drawString(font, lvl, tx + 1, ty, 0xFF000000, false);
                    graphics.drawString(font, lvl, tx - 1, ty, 0xFF000000, false);
                    graphics.drawString(font, lvl, tx, ty + 1, 0xFF000000, false);
                    graphics.drawString(font, lvl, tx, ty - 1, 0xFF000000, false);
                    graphics.drawString(font, lvl, tx, ty, 0xFF80FF20, false);
                }
            }
        }

        // ── Hotbar bar ──────────────────────────────────────────
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR_SPRITE,
                0, hotbarY, 182, 22);

        // ── Selection highlight + items ─────────────────────────
        if (player != null) {
            int selectedSlot = player.getInventory().getSelectedSlot();
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SELECTION_SPRITE,
                    -1 + selectedSlot * 20, hotbarY - 1, 24, 23);

            RenderUtils.forceNearestItems = true;
            for (int i = 0; i < 9; i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (!stack.isEmpty()) {
                    int ix = 3 + i * 20;
                    int iy = hotbarY + 3;
                    graphics.renderItem(stack, ix, iy);
                    graphics.renderItemDecorations(font, stack, ix, iy);
                }
            }

            // ── Offhand ─────────────────────────────────────────
            ItemStack offhand = player.getOffhandItem();
            if (!offhand.isEmpty()) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, OFFHAND_LEFT,
                        -29, hotbarY - 1, 29, 24);
                graphics.renderItem(offhand, -26, hotbarY + 3);
                graphics.renderItemDecorations(font, offhand, -26, hotbarY + 3);
            }

            RenderUtils.forceNearestItems = false;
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
        int guiH = mc.getWindow().getGuiScaledHeight();

        int defaultGuiX = guiW / 2 - 91;
        int defaultGuiY = guiH - currentClusterHeight();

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
