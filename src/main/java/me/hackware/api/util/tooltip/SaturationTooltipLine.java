package me.hackware.api.util.tooltip;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * A tooltip line that renders saturation icons using custom hackware textures.
 * Displayed on its own line below hunger shanks.
 */
public class SaturationTooltipLine implements ClientTooltipComponent {

    private static final Identifier SAT_FULL_TEXTURE = Identifier.fromNamespaceAndPath("hackware", "textures/gui/sprites/saturation_full.png");
    private static final Identifier SAT_HALF_TEXTURE = Identifier.fromNamespaceAndPath("hackware", "textures/gui/sprites/saturation_half.png");
    private static final Identifier SAT_EMPTY_TEXTURE = Identifier.fromNamespaceAndPath("hackware", "textures/gui/sprites/saturation_empty.png");

    private static final int ICON_SIZE = 9;
    private static final int ICON_SPACING = 1;

    private final int saturationHalfIcons;

    /**
     * @param nutrition          raw nutrition value (half-shanks)
     * @param saturationModifier the saturation modifier from FoodProperties
     */
    public SaturationTooltipLine(int nutrition, float saturationModifier) {
        // Actual saturation restored = nutrition * saturationModifier * 2
        float rawSaturation = nutrition * saturationModifier * 2.0f;
        // Divide by 10 to get a displayable count, round to nearest 0.5
        float scaled = rawSaturation / 30.0f;
        float rounded = Math.round(scaled * 2.0f) / 2.0f;
        this.saturationHalfIcons = Math.round(rounded * 2.0f);
    }

    @Override
    public int getHeight(Font font) {
        if (saturationHalfIcons <= 0) return 0;
        return Math.max(ICON_SIZE, font.lineHeight) + 1;
    }

    @Override
    public int getWidth(Font font) {
        int fullIcons = saturationHalfIcons / 2;
        int halfIcon = saturationHalfIcons % 2;
        int totalIcons = fullIcons + halfIcon;
        if (totalIcons <= 0) return 0;
        return totalIcons * ICON_SIZE + (totalIcons - 1) * ICON_SPACING;
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        if (saturationHalfIcons <= 0) return;

        int iconY = y;
        if (ICON_SIZE < font.lineHeight) {
            iconY = y + (font.lineHeight - ICON_SIZE) / 2;
        }

        int drawX = x;
        int fullIcons = saturationHalfIcons / 2;
        int halfIcon = saturationHalfIcons % 2;

        for (int i = 0; i < fullIcons; i++) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, SAT_EMPTY_TEXTURE,
                drawX, iconY, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
            graphics.blit(RenderPipelines.GUI_TEXTURED, SAT_FULL_TEXTURE,
                drawX, iconY, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
            drawX += ICON_SIZE + ICON_SPACING;
        }

        if (halfIcon > 0) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, SAT_EMPTY_TEXTURE,
                drawX, iconY, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
            graphics.blit(RenderPipelines.GUI_TEXTURED, SAT_HALF_TEXTURE,
                drawX, iconY, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
        }
    }
}
