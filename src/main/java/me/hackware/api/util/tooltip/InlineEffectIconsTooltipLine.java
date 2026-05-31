package me.hackware.api.util.tooltip;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.List;

/**
 * A single tooltip line that renders all status effect icons side-by-side
 * with no text labels. Used by the Tooltips module in "Inline" icon mode.
 */
public class InlineEffectIconsTooltipLine implements ClientTooltipComponent {

    private static final int ICON_SIZE = 9;      // 18×18 sprite scaled to 9×9
    private static final int ICON_SPACING = 2;   // gap between icons

    private final List<MobEffectInstance> effects;

    public InlineEffectIconsTooltipLine(List<MobEffectInstance> effects) {
        this.effects = effects;
    }

    @Override
    public int getHeight(Font font) {
        return effects.isEmpty() ? 0 : ICON_SIZE + 1;
    }

    @Override
    public int getWidth(Font font) {
        if (effects.isEmpty()) return 0;
        return effects.size() * ICON_SIZE + (effects.size() - 1) * ICON_SPACING;
    }

    @Override
    public void renderText(GuiGraphics graphics, Font font, int x, int y) {
        // No text in inline mode
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        if (effects.isEmpty()) return;

        float scale = ICON_SIZE / 18.0f;

        for (int i = 0; i < effects.size(); i++) {
            MobEffectInstance effect = effects.get(i);
            Identifier sprite = Gui.getMobEffectSprite(effect.getEffect());
            int iconX = x + i * (ICON_SIZE + ICON_SPACING);

            graphics.pose().pushMatrix();
            graphics.pose().translate(iconX, y);
            graphics.pose().scale(scale, scale);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, 0, 0, 18, 18);
            graphics.pose().popMatrix();
        }
    }
}
