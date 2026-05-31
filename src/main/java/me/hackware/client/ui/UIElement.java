package me.hackware.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Base class for all UI elements in the flexbox-like layout system.
 * Uses a self-referential generic for fluent builder chaining on subclasses.
 */
public abstract class UIElement<T extends UIElement<T>> {

    // Padding (inside the element, around content)
    protected int paddingTop, paddingRight, paddingBottom, paddingLeft;

    // Margin (outside the element, spacing from siblings)
    protected int marginTop, marginRight, marginBottom, marginLeft;

    // Positioning mode
    protected Position position = Position.RELATIVE;
    protected int posTop = Integer.MIN_VALUE;
    protected int posRight = Integer.MIN_VALUE;
    protected int posBottom = Integer.MIN_VALUE;
    protected int posLeft = Integer.MIN_VALUE;

    // Fixed dimensions (0 = auto-size to content)
    protected int fixedWidth = 0;
    protected int fixedHeight = 0;

    // Computed layout results (set during measure + layout passes)
    int computedX, computedY, computedWidth, computedHeight;

    @SuppressWarnings("unchecked")
    private T self() {
        return (T) this;
    }

    // --- Padding ---

    public T padding(int all) {
        paddingTop = paddingRight = paddingBottom = paddingLeft = all;
        return self();
    }

    public T padding(int vertical, int horizontal) {
        paddingTop = paddingBottom = vertical;
        paddingLeft = paddingRight = horizontal;
        return self();
    }

    public T padding(int top, int right, int bottom, int left) {
        paddingTop = top;
        paddingRight = right;
        paddingBottom = bottom;
        paddingLeft = left;
        return self();
    }

    public T paddingTop(int v) { paddingTop = v; return self(); }
    public T paddingRight(int v) { paddingRight = v; return self(); }
    public T paddingBottom(int v) { paddingBottom = v; return self(); }
    public T paddingLeft(int v) { paddingLeft = v; return self(); }

    // --- Margin ---

    public T margin(int all) {
        marginTop = marginRight = marginBottom = marginLeft = all;
        return self();
    }

    public T margin(int vertical, int horizontal) {
        marginTop = marginBottom = vertical;
        marginLeft = marginRight = horizontal;
        return self();
    }

    public T margin(int top, int right, int bottom, int left) {
        marginTop = top;
        marginRight = right;
        marginBottom = bottom;
        marginLeft = left;
        return self();
    }

    public T marginTop(int v) { marginTop = v; return self(); }
    public T marginRight(int v) { marginRight = v; return self(); }
    public T marginBottom(int v) { marginBottom = v; return self(); }
    public T marginLeft(int v) { marginLeft = v; return self(); }

    // --- Positioning ---

    public T position(Position pos) { position = pos; return self(); }
    public T top(int v) { posTop = v; return self(); }
    public T right(int v) { posRight = v; return self(); }
    public T bottom(int v) { posBottom = v; return self(); }
    public T left(int v) { posLeft = v; return self(); }

    // --- Fixed dimensions ---

    public T width(int w) { fixedWidth = w; return self(); }
    public T height(int h) { fixedHeight = h; return self(); }
    public T size(int w, int h) { fixedWidth = w; fixedHeight = h; return self(); }

    // --- Layout lifecycle ---

    /**
     * Measure this element's intrinsic size.
     * After calling, computedWidth and computedHeight are set.
     */
    public abstract void measure(Font font);

    /**
     * Set this element's final position and lay out children.
     * Called by the parent after computing where this element should go.
     */
    public void layout(int x, int y) {
        computedX = x;
        computedY = y;
    }

    /**
     * Render this element using its computed layout coordinates.
     */
    public abstract void render(GuiGraphics graphics, Font font);
}
