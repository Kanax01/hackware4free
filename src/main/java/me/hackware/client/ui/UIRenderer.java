package me.hackware.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Entry point for measuring, laying out, and rendering a UI element tree.
 * Handles resolving the root element's absolute position within the viewport.
 */
public final class UIRenderer {

    private UIRenderer() {}

    /**
     * Measure, lay out, and render a UI tree within the given viewport.
     *
     * @param root           The root element of the UI tree
     * @param graphics       Minecraft's GuiGraphics context
     * @param font           The font to use for text measurement and rendering
     * @param viewportWidth  Screen width in pixels
     * @param viewportHeight Screen height in pixels
     */
    public static void render(UIElement<?> root, GuiGraphics graphics, Font font,
                              int viewportWidth, int viewportHeight) {
        // 1. Measure the entire tree (bottom-up intrinsic sizing)
        root.measure(font);

        // 2. Resolve root position
        int x = 0;
        int y = 0;

        if (root.position == Position.ABSOLUTE) {
            if (root.posLeft != Integer.MIN_VALUE) {
                x = root.posLeft + root.marginLeft;
            } else if (root.posRight != Integer.MIN_VALUE) {
                x = viewportWidth - root.computedWidth - root.posRight - root.marginRight;
            }

            if (root.posTop != Integer.MIN_VALUE) {
                y = root.posTop + root.marginTop;
            } else if (root.posBottom != Integer.MIN_VALUE) {
                y = viewportHeight - root.computedHeight - root.posBottom - root.marginBottom;
            }
        }

        // 3. Layout the tree (top-down positioning)
        root.layout(x, y);

        // 4. Render
        root.render(graphics, font);
    }
}
