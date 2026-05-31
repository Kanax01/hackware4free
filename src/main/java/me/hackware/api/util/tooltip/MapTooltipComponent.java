package me.hackware.api.util.tooltip;

import me.hackware.client.systems.modules.categories.render.Thumbnails;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * A tooltip component that renders a filled map preview with the vanilla map parchment background.
 * Supports rendering inside, above, or below the main tooltip text.
 */
public class MapTooltipComponent implements TooltipComponent, ClientTooltipComponent {

    /** Controls where the map preview renders relative to the main tooltip. */
    public enum Position { INSIDE, ABOVE, BELOW }

    /** Vanilla map parchment texture (shown when map data exists). */
    private static final Identifier TEXTURE_BACKGROUND =
        Identifier.withDefaultNamespace("textures/map/map_background_checkerboard.png");

    private static final int MAP_NATIVE_SIZE = 128; // map renders at 128×128
    private static final int MAP_BORDER = 7;        // vanilla map parchment border (7px at native scale)
    private static final int INSIDE_TOP_MARGIN = 4;  // spacing above map in INSIDE mode

    private final ItemStack stack;
    private final int mapSize;      // rendered map pixel size (128 * scale)
    private final int border;       // scaled border size
    private final double scale;
    private final Position position;

    public MapTooltipComponent(ItemStack stack, double scale, Position position) {
        this.stack = stack;
        this.scale = scale;
        this.mapSize = (int) Math.round(MAP_NATIVE_SIZE * scale);
        this.border = Math.max(1, (int) Math.round(MAP_BORDER * scale));
        this.position = position;
    }

    @Override
    public int getHeight(Font font) {
        int base = mapSize + border * 2;
        return position == Position.INSIDE ? base + INSIDE_TOP_MARGIN : base;
    }

    @Override
    public int getWidth(Font font) {
        return mapSize + border * 2;
    }

    public Position getPosition() {
        return position;
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        // Offset down by top margin in INSIDE mode so there's spacing from text above,
        // then nudge up 2px so the map sits slightly tighter
        int topOffset = position == Position.INSIDE ? INSIDE_TOP_MARGIN - 3 : 0;
        int drawY = y + topOffset;
        int texW = mapSize + border * 2;
        int texH = mapSize + border * 2;

        // Draw vanilla map parchment background (full texture stretched to fit)
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE_BACKGROUND,
            x, drawY, 0f, 0f, texW, texH, texW, texH, texW, texH, -1);

        // Get map data
        MapId mapId = stack.get(DataComponents.MAP_ID);
        if (mapId == null) return;

        Thumbnails thumbnails = Thumbnails.get();
        MapItemSavedData mapState = null;
        if (thumbnails != null) {
            mapState = thumbnails.getOrRestoreMapState(stack);
        }
        if (mapState == null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                mapState = MapItem.getSavedData(mapId, mc.level);
            }
        }
        if (mapState == null) return;

        MapRenderState renderState = new MapRenderState();
        Minecraft.getInstance().getMapRenderer().extractRenderState(mapId, mapState, renderState);

        int mapX = x + border;
        int mapY = drawY + border;

        graphics.pose().pushMatrix();
        graphics.pose().translate(mapX, mapY);
        float mapScale = (float) scale;
        graphics.pose().scale(mapScale, mapScale);
        graphics.submitMapRenderState(renderState);
        graphics.pose().popMatrix();
    }
}
