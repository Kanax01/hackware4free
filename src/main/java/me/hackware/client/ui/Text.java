package me.hackware.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/**
 * A text element that renders a string with configurable color, shadow, padding,
 * and formatting (bold, italic, underline, strikethrough, obfuscated).
 * Formatting uses tri-state Boolean: null = inherit, true = on, false = off.
 */
public class Text extends UIElement<Text> {

    private String text;
    private int color = 0xFFFFFF; // RGBA — alpha omitted = full opacity
    private boolean shadow = true;

    // Tri-state formatting: null = inherit, true = enabled, false = disabled
    private Boolean bold = null;
    private Boolean italic = null;
    private Boolean underlined = null;
    private Boolean strikethrough = null;
    private Boolean obfuscated = null;

    public Text(String text) {
        this.text = text;
    }

    // --- Builder methods ---

    public Text text(String text) { this.text = text; return this; }
    public Text color(int color) { this.color = color; return this; }
    public Text shadow(boolean shadow) { this.shadow = shadow; return this; }

    public Text bold() { this.bold = true; return this; }
    public Text bold(boolean v) { this.bold = v; return this; }

    public Text italic() { this.italic = true; return this; }
    public Text italic(boolean v) { this.italic = v; return this; }

    public Text underline() { this.underlined = true; return this; }
    public Text underline(boolean v) { this.underlined = v; return this; }

    public Text strikethrough() { this.strikethrough = true; return this; }
    public Text strikethrough(boolean v) { this.strikethrough = v; return this; }

    public Text obfuscated() { this.obfuscated = true; return this; }
    public Text obfuscated(boolean v) { this.obfuscated = v; return this; }

    public String getText() { return text; }

    // --- Component building ---

    private Component buildComponent() {
        Style style = Style.EMPTY
                .withBold(bold)
                .withItalic(italic)
                .withUnderlined(underlined)
                .withStrikethrough(strikethrough)
                .withObfuscated(obfuscated);
        return Component.literal(text).withStyle(style);
    }

    // --- Layout ---

    @Override
    public void measure(Font font) {
        Component component = buildComponent();
        int textWidth = font.width(component);
        int textHeight = font.lineHeight;

        computedWidth = fixedWidth > 0 ? fixedWidth : textWidth + paddingLeft + paddingRight;
        computedHeight = fixedHeight > 0 ? fixedHeight : textHeight + paddingTop + paddingBottom;
    }

    // --- Render ---

    @Override
    public void render(GuiGraphics graphics, Font font) {
        int textX = computedX + paddingLeft;
        int textY = computedY + paddingTop;
        graphics.drawString(font, buildComponent(), textX, textY, Color.rgba(color), shadow);
    }
}
