package me.hackware.api.util.tooltip;

import me.hackware.client.systems.modules.categories.render.Thumbnails;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

/**
 * A tooltip component that renders a grid of items with a tinted background,
 * used for shulker box and ender chest preview tooltips.
 * <p>
 * Implements both the data marker ({@link TooltipComponent}) and the rendering
 * interface ({@link ClientTooltipComponent}) so it can be returned from
 * {@link net.minecraft.world.item.Item#getTooltipImage} and rendered directly.
 */
public class ContainerTooltipComponent implements TooltipComponent, ClientTooltipComponent {

    /** Controls where the container preview renders relative to the main tooltip. */
    public enum Position { INSIDE, ABOVE, BELOW }

    private static final Identifier TEXTURE_CONTAINER_BACKGROUND =
        Identifier.fromNamespaceAndPath("hackware", "textures/gui/container/9x3.png");
    private static final Identifier TEXTURE_BUNDLE_BACKGROUND =
        Identifier.fromNamespaceAndPath("hackware", "textures/gui/container/1x1.png");

    // Layout metrics (vary per instance: bundles use tighter 16px grid, containers 18px)
    private final int slotSize;
    private final int slotOffsetX;
    private final int slotOffsetY;
    private final int horizontalMargin;
    private final int verticalMargin;

    private final ItemStack[] items;
    private final int color; // ARGB packed (0xAARRGGBB)
    private final int columns;
    private final int rows;
    private final Position position;
    private final boolean usesBundleTexture;

    // ─── Lock-hover tracking (static, shared across instances) ──────
    private static int sLastRenderX, sLastRenderY;
    private static int sHighlightedSlot = -1;
    private static ContainerTooltipComponent sLastRendered;
    /** Whether the most recently rendered ContainerTooltipComponent belongs to the topmost tooltip layer. */
    private static boolean sRenderingTopmost = true;
    private static boolean sLastRenderedIsTopmost = true;

    // Saved topmost grid state (preserved across hover preview renders)
    private static ContainerTooltipComponent sTopmostGrid;
    private static int sTopmostRenderX, sTopmostRenderY;

    public ContainerTooltipComponent(ItemStack[] items, int color) {
        this(items, color, 9, 3, Position.INSIDE, false);
    }

    public ContainerTooltipComponent(ItemStack[] items, int color, Position position) {
        this(items, color, 9, 3, position, false);
    }

    public ContainerTooltipComponent(ItemStack[] items, int color, int columns, int rows) {
        this(items, color, columns, rows, Position.INSIDE, false);
    }

    public ContainerTooltipComponent(ItemStack[] items, int color, int columns, int rows, Position position) {
        this(items, color, columns, rows, position, false);
    }

    public ContainerTooltipComponent(ItemStack[] items, int color, int columns, int rows, Position position, boolean usesBundleTexture) {
        this.items = items;
        this.color = color;
        this.columns = Math.max(1, Math.min(9, columns));
        this.rows = Math.max(1, Math.min(8, rows));
        this.position = position;
        this.usesBundleTexture = usesBundleTexture;

        if (usesBundleTexture) {
            this.slotSize = 16;
            this.slotOffsetX = 8;
            this.slotOffsetY = 7;
            this.horizontalMargin = 16;
            this.verticalMargin = 15;
        } else {
            this.slotSize = 18;
            this.slotOffsetX = 8;
            this.slotOffsetY = 7;
            this.horizontalMargin = 14;
            this.verticalMargin = 13;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  ClientTooltipComponent implementation
    // ═══════════════════════════════════════════════════════════════

    @Override
    public int getHeight(Font font) {
        return rows * slotSize + verticalMargin;
    }

    @Override
    public int getWidth(Font font) {
        return columns * slotSize + horizontalMargin;
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        int width = getWidth(font);
        int height = getHeight(font);

        // Track render position for lock-hover interaction
        sLastRendered = this;
        sLastRenderX = x;
        sLastRenderY = y;
        sLastRenderedIsTopmost = sRenderingTopmost;

        // Draw tinted background (9-slice: corners at original pixel
        // size, edges stretch in one direction, center stretches in both)
        Identifier texture = usesBundleTexture ? TEXTURE_BUNDLE_BACKGROUND : TEXTURE_CONTAINER_BACKGROUND;
        if (usesBundleTexture) {
            blitNineSlice(graphics, texture, x, y, width, height, color,
                BUNDLE_TEX_W, BUNDLE_TEX_H, BUNDLE_BORDER, BUNDLE_BORDER, BUNDLE_BORDER, BUNDLE_BORDER);
        } else {
            blitNineSlice(graphics, texture, x, y, width, height, color,
                CONTAINER_TEX_W, CONTAINER_TEX_H,
                CONTAINER_BORDER_LEFT, CONTAINER_BORDER_RIGHT, CONTAINER_BORDER_TOP, CONTAINER_BORDER_BOTTOM);
        }

        // Draw items in the grid
        Thumbnails.runWithOverlaySuppressed(() -> {
            int slotIndex = 0;
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < columns; col++) {
                    ItemStack stack = slotIndex < items.length ? items[slotIndex] : ItemStack.EMPTY;
                    int slotX = x + slotOffsetX + col * slotSize;
                    int slotY = y + slotOffsetY + row * slotSize;

                    graphics.renderItem(stack, slotX, slotY);
                    graphics.renderItemDecorations(font, stack, slotX, slotY);

                    slotIndex++;
                }
            }
        });

        // Render Thumbnails overlays for nested shulkers / maps inside the preview
        Thumbnails thumbnails = Thumbnails.get();
        if (thumbnails != null && thumbnails.isEnabled()) {
            Thumbnails.runWithTooltipBypass(() -> {
                int slotIndex = 0;
                for (int row = 0; row < rows; row++) {
                    for (int col = 0; col < columns; col++) {
                        ItemStack stack = slotIndex < items.length ? items[slotIndex] : ItemStack.EMPTY;
                        if (!stack.isEmpty()) {
                            int slotX = x + slotOffsetX + col * slotSize;
                            int slotY = y + slotOffsetY + row * slotSize;

                            if (thumbnails.shouldRenderMapPreview(stack)) {
                                thumbnails.drawMapPreview(graphics, stack, slotX, slotY);
                                if (stack.getCount() > 1) {
                                    graphics.renderItemDecorations(Minecraft.getInstance().font, stack, slotX, slotY, null);
                                }
                            }

                            thumbnails.drawOverlay(graphics, stack, slotX, slotY);
                        }
                        slotIndex++;
                    }
                }
            });
        }

        // Draw slot highlight when hovering in locked mode (skip empty slots in bundles)
        if (sHighlightedSlot >= 0 && sHighlightedSlot < items.length
                && !items[sHighlightedSlot].isEmpty()) {
            int hCol = sHighlightedSlot % columns;
            int hRow = sHighlightedSlot / columns;
            int hx = x + slotOffsetX + hCol * slotSize;
            int hy = y + slotOffsetY + hRow * slotSize;
            graphics.fill(hx, hy, hx + 16, hy + 16, 0x30FFFFFF);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Background rendering (9-slice)
    // ═══════════════════════════════════════════════════════════════

    // Container texture (container.png is 176×67 — standard 9×3 shulker)
    private static final int CONTAINER_TEX_W = 176;
    private static final int CONTAINER_TEX_H = 67;
    private static final int CONTAINER_BORDER_LEFT   = 8;
    private static final int CONTAINER_BORDER_RIGHT  = 6;
    private static final int CONTAINER_BORDER_TOP    = 7;
    private static final int CONTAINER_BORDER_BOTTOM = 6;

    // Bundle texture (bundle.png is 32×32, uniform 8px borders)
    private static final int BUNDLE_TEX_W = 32;
    private static final int BUNDLE_TEX_H = 32;
    private static final int BUNDLE_BORDER = 8;

    /**
     * Draws the container background using 9-slice rendering: the four corners
     * are drawn at their original pixel size, the four edges stretch in one
     * direction only, and the center stretches in both directions.
     */
    private static void blitNineSlice(GuiGraphics graphics, Identifier texture, int x, int y, int w, int h, int color,
                                      int texW, int texH, int bL, int bR, int bT, int bB) {
        int midW = w - bL - bR;          // dest middle width
        int midH = h - bT - bB;          // dest middle height
        int srcMidW = texW - bL - bR;    // source middle width
        int srcMidH = texH - bT - bB;    // source middle height
        int srcR = texW - bR;            // source x of right column
        int srcB = texH - bB;            // source y of bottom row

        // ── Corners (pixel-perfect, no stretching) ──
        // Top-left
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x, y, 0f, 0f,
            bL, bT, bL, bT, texW, texH, color);
        // Top-right
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + w - bR, y, (float) srcR, 0f,
            bR, bT, bR, bT, texW, texH, color);
        // Bottom-left
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x, y + h - bB, 0f, (float) srcB,
            bL, bB, bL, bB, texW, texH, color);
        // Bottom-right
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + w - bR, y + h - bB, (float) srcR, (float) srcB,
            bR, bB, bR, bB, texW, texH, color);

        // ── Edges (stretch in one direction only) ──
        // Top edge
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + bL, y, (float) bL, 0f,
            midW, bT, srcMidW, bT, texW, texH, color);
        // Bottom edge
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + bL, y + h - bB, (float) bL, (float) srcB,
            midW, bB, srcMidW, bB, texW, texH, color);
        // Left edge
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x, y + bT, 0f, (float) bT,
            bL, midH, bL, srcMidH, texW, texH, color);
        // Right edge
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + w - bR, y + bT, (float) srcR, (float) bT,
            bR, midH, bR, srcMidH, texW, texH, color);

        // ── Center (stretch both directions) ──
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture,
            x + bL, y + bT, (float) bL, (float) bT,
            midW, midH, srcMidW, srcMidH, texW, texH, color);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Accessors
    // ═══════════════════════════════════════════════════════════════

    public ItemStack[] getItems() { return items; }
    public int getColor() { return color; }
    public int getColumns() { return columns; }
    public int getRows() { return rows; }
    public Position getPosition() { return position; }

    /**
     * Returns the slot index at the given mouse position relative to this
     * component's render origin, or {@code -1} if outside the grid.
     */
    public int getSlotIndexAt(int mouseX, int mouseY, int renderX, int renderY) {
        int relativeX = mouseX - (renderX + slotOffsetX);
        int relativeY = mouseY - (renderY + slotOffsetY);
        if (relativeX < 0 || relativeY < 0) return -1;

        int column = relativeX / slotSize;
        int row = relativeY / slotSize;
        if (column < 0 || column >= columns) return -1;
        if (row < 0 || row >= rows) return -1;

        int index = row * columns + column;
        if (index < 0 || index >= items.length) return -1;
        return index;
    }

    public ItemStack getSlotItem(int index) {
        if (index < 0 || index >= items.length) return ItemStack.EMPTY;
        ItemStack stack = items[index];
        return stack == null ? ItemStack.EMPTY : stack;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Static lock-hover helpers
    // ═══════════════════════════════════════════════════════════════

    public static void setHighlightedSlot(int slot) { sHighlightedSlot = slot; }

    /** Returns the slot index at the given screen position in the saved topmost grid, or -1. */
    public static int getTopmostSlotIndexAt(int mouseX, int mouseY) {
        if (sTopmostGrid == null) return -1;
        return sTopmostGrid.getSlotIndexAt(mouseX, mouseY, sTopmostRenderX, sTopmostRenderY);
    }

    /** Returns the Y coordinate of the last rendered container grid (top edge). */
    public static int getLastRenderY() { return sLastRenderY; }

    /** Saves the current sLastRendered state as the "topmost" grid, safe from hover preview overwrites. */
    public static void saveTopmostState() {
        sTopmostGrid = sLastRendered;
        sTopmostRenderX = sLastRenderX;
        sTopmostRenderY = sLastRenderY;
    }

    /** Clears topmost grid state so no grid is interactable. */
    public static void clearTopmostState() {
        sTopmostGrid = null;
    }

    /** Returns the bottom Y coordinate of the saved topmost grid (top + height). */
    public static int getTopmostRenderBottom() {
        if (sTopmostGrid == null) return 0;
        return sTopmostRenderY + sTopmostGrid.rows * sTopmostGrid.slotSize + sTopmostGrid.verticalMargin;
    }

    /** Returns the item at the given mouse position in the saved topmost grid. */
    public static ItemStack getTopmostHoveredSlotItem(int mouseX, int mouseY) {
        if (sTopmostGrid == null) return ItemStack.EMPTY;
        int idx = sTopmostGrid.getSlotIndexAt(mouseX, mouseY, sTopmostRenderX, sTopmostRenderY);
        return idx >= 0 ? sTopmostGrid.getSlotItem(idx) : ItemStack.EMPTY;
    }

    /**
     * Draws the hover highlight on the saved topmost grid for the slot
     * under the given mouse position.
     */
    public static void renderHighlightForHoveredSlot(GuiGraphics graphics, int mouseX, int mouseY) {
        if (sTopmostGrid == null) return;
        int idx = sTopmostGrid.getSlotIndexAt(mouseX, mouseY, sTopmostRenderX, sTopmostRenderY);
        if (idx < 0 || idx >= sTopmostGrid.items.length) return;
        if (sTopmostGrid.items[idx].isEmpty()) return;
        int col = idx % sTopmostGrid.columns;
        int row = idx / sTopmostGrid.columns;
        int hx = sTopmostRenderX + sTopmostGrid.slotOffsetX + col * sTopmostGrid.slotSize;
        int hy = sTopmostRenderY + sTopmostGrid.slotOffsetY + row * sTopmostGrid.slotSize;
        graphics.fill(hx, hy, hx + 16, hy + 16, 0x30FFFFFF);
    }

    /** Sets whether the next renderImage call belongs to the topmost tooltip layer. */
    public static void setRenderingTopmost(boolean topmost) { sRenderingTopmost = topmost; }

    /** Returns true if the most recently rendered container grid belongs to the topmost tooltip layer. */
    public static boolean isLastRenderedFromTopmost() { return sLastRenderedIsTopmost; }

    public static void clearLockState() {
        sHighlightedSlot = -1;
        sLastRendered = null;
        sRenderingTopmost = true;
        sLastRenderedIsTopmost = true;
        sTopmostGrid = null;
    }

    /** Returns the slot index at the given screen-space mouse position using the last render coordinates. */
    public static int getHoveredSlotIndex(int mouseX, int mouseY) {
        if (sLastRendered == null) return -1;
        return sLastRendered.getSlotIndexAt(mouseX, mouseY, sLastRenderX, sLastRenderY);
    }

    /** Returns the item at the given screen-space mouse position using the last render coordinates. */
    public static ItemStack getHoveredSlotItem(int mouseX, int mouseY) {
        if (sLastRendered == null) return ItemStack.EMPTY;
        int idx = getHoveredSlotIndex(mouseX, mouseY);
        return idx >= 0 ? sLastRendered.getSlotItem(idx) : ItemStack.EMPTY;
    }
}
