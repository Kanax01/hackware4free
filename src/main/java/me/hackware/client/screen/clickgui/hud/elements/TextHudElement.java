package me.hackware.client.screen.clickgui.hud.elements;

import me.hackware.api.util.ChatUtils;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Base class for simple single-line text HUD elements.
 * Subclasses only need to provide {@link #buildText()} and {@link #getColor()}.
 */
public abstract class TextHudElement extends HudElement {

    protected static final int PAD_H = 1;
    protected static final int PAD_V = 1;

    protected TextHudElement(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
    }

    /** The text string to display. Called every frame. */
    protected abstract String buildText();

    /** The ARGB color for the text. Called every frame. */
    protected abstract int getColor();

    protected Component buildDisplayText() {
        return ChatUtils.parse(buildText());
    }

    @Override
    protected void updateSize(Font font) {
        width = font.width(buildDisplayText()) + PAD_H * 2;
        height = font.lineHeight + PAD_V * 2;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        int color = getColor();
        float alpha = getEditorAlpha();
        if (alpha < 1.0f) {
            int a = (int) (((color >>> 24) & 0xFF) * alpha);
            color = (a << 24) | (color & 0x00FFFFFF);
        }
        graphics.drawString(font, buildDisplayText(), x + PAD_H, y + PAD_V, color, true);
    }
}
