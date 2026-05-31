package me.hackware.api.util.tooltip;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * A tooltip line that renders hunger shank icons to show how much
 * food/nutrition an item restores when eaten.
 */
public class FoodNutritionTooltipLine implements ClientTooltipComponent {

    private static final Identifier FOOD_FULL_SPRITE = Identifier.withDefaultNamespace("hud/food_full");
    private static final Identifier FOOD_HALF_SPRITE = Identifier.withDefaultNamespace("hud/food_half");
    private static final Identifier FOOD_EMPTY_SPRITE = Identifier.withDefaultNamespace("hud/food_empty");

    private static final int ICON_SIZE = 9;    // each icon is 9×9
    private static final int ICON_SPACING = 1; // gap between icons

    private final int nutrition; // in half-shanks (e.g. 8 = 4 full shanks)

    public FoodNutritionTooltipLine(int nutrition) {
        this.nutrition = nutrition;
    }

    @Override
    public int getHeight(Font font) {
        return Math.max(ICON_SIZE, font.lineHeight) + 1;
    }

    @Override
    public int getWidth(Font font) {
        int fullShanks = nutrition / 2;
        int halfShank = nutrition % 2;
        int totalIcons = fullShanks + halfShank;
        if (totalIcons <= 0) return 0;
        return totalIcons * ICON_SIZE + (totalIcons - 1) * ICON_SPACING;
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        if (nutrition <= 0) return;

        int iconY = y;
        if (ICON_SIZE < font.lineHeight) {
            iconY = y + (font.lineHeight - ICON_SIZE) / 2;
        }

        int drawX = x;
        int fullShanks = nutrition / 2;
        int halfShank = nutrition % 2;

        for (int i = 0; i < fullShanks; i++) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_EMPTY_SPRITE, drawX, iconY, ICON_SIZE, ICON_SIZE);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_FULL_SPRITE, drawX, iconY, ICON_SIZE, ICON_SIZE);
            drawX += ICON_SIZE + ICON_SPACING;
        }

        if (halfShank > 0) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_EMPTY_SPRITE, drawX, iconY, ICON_SIZE, ICON_SIZE);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_HALF_SPRITE, drawX, iconY, ICON_SIZE, ICON_SIZE);
        }
    }
}
