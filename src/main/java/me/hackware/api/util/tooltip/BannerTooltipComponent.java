package me.hackware.api.util.tooltip;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.object.banner.BannerFlagModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BannerPatternLayers;

/**
 * A tooltip component that renders a banner preview at a configurable scale
 * using the Picture-in-Picture (PiP) rendering system. Submits a
 * {@link HackwareBannerRenderState} so the banner model is rendered into an
 * off-screen texture and blitted onto the tooltip.
 */
public class BannerTooltipComponent implements TooltipComponent, ClientTooltipComponent {

    /** Controls where the banner preview renders relative to the main tooltip. */
    public enum Position { INSIDE, ABOVE, BELOW }

    /**
     * Vanilla LoomScreen uses x-width=20, y-height=40 as the PiP bounding box
     * with scale=16.  We use the same base dimensions and let the user scale.
     */
    private static final int BASE_WIDTH  = 20;
    private static final int BASE_HEIGHT = 40;

    /** Extra padding around the rendered banner (ABOVE/BELOW modes only). */
    private static final int PADDING = 4;

    /** Lazily initialised and cached model across all instances. */
    private static BannerFlagModel cachedFlag;

    private final ItemStack stack;
    private final double scale;
    private final Position position;
    private final int renderWidth;
    private final int renderHeight;

    public BannerTooltipComponent(ItemStack stack, double scale, Position position) {
        this.stack    = stack;
        this.scale    = scale * 2.0;
        this.position = position;
        this.renderWidth  = (int) Math.round(BASE_WIDTH  * this.scale);
        this.renderHeight = (int) Math.round(BASE_HEIGHT * this.scale);
    }

    @Override
    public int getHeight(Font font) {
        if (position == Position.INSIDE) return renderHeight;
        return renderHeight + PADDING * 2;
    }

    @Override
    public int getWidth(Font font) {
        if (position == Position.INSIDE) return renderWidth;
        return renderWidth + PADDING * 2;
    }

    public Position getPosition() {
        return position;
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        int pad = position == Position.INSIDE ? 0 : PADDING;

        // Resolve banner data from the item stack
        DyeColor baseColor = stack.getItem() instanceof BannerItem bannerItem
                ? bannerItem.getColor()
                : DyeColor.WHITE;
        BannerPatternLayers patterns = stack.getOrDefault(
                DataComponents.BANNER_PATTERNS, BannerPatternLayers.EMPTY);

        // Lazily create the flag model (same as vanilla LoomScreen.init())
        if (cachedFlag == null) {
            Minecraft mc = Minecraft.getInstance();
            cachedFlag = new BannerFlagModel(
                    mc.getEntityModels().bakeLayer(ModelLayers.STANDING_BANNER_FLAG));
        }

        // PiP scale: vanilla uses 16.0 for a 20×40 box.
        // We keep the same model scale so the banner fills the box proportionally.
        float pipScale = (float) (16.0 * scale);

        int x0 = x + pad;
        int y0 = y + pad - 2;
        int x1 = x0 + renderWidth;
        int y1 = y0 + renderHeight;

        // Submit our custom render state into the PiP system
        graphics.guiRenderState.submitPicturesInPictureState(
                new HackwareBannerRenderState(
                        cachedFlag,
                        baseColor,
                        patterns,
                        x0, y0, x1, y1,
                        pipScale,
                        graphics.scissorStack.peek()
                )
        );
    }
}
