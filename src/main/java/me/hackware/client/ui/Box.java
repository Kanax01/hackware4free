package me.hackware.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;

/**
 * A flexbox-like container element that lays out children in a row or column.
 * Supports flex direction, justify-content, align-items, gap, padding, margin,
 * background color, and absolute/relative positioning.
 */
public class Box extends UIElement<Box> {

    private final List<UIElement<?>> children = new ArrayList<>();
    private FlexDirection direction = FlexDirection.ROW;
    private JustifyContent justifyContent = JustifyContent.START;
    private AlignItems alignItems = AlignItems.START;
    private int gap = 0;
    private int backgroundColor = 0; // ARGB, 0 = fully transparent

    // --- Builder methods ---

    public Box direction(FlexDirection dir) { this.direction = dir; return this; }
    public Box justify(JustifyContent jc) { this.justifyContent = jc; return this; }
    public Box alignItems(AlignItems ai) { this.alignItems = ai; return this; }
    public Box gap(int g) { this.gap = g; return this; }
    public Box backgroundColor(int color) { this.backgroundColor = color; return this; }

    public Box child(UIElement<?> child) {
        children.add(child);
        return this;
    }

    public Box children(UIElement<?>... kids) {
        for (UIElement<?> kid : kids) {
            children.add(kid);
        }
        return this;
    }

    public List<UIElement<?>> getChildren() {
        return children;
    }

    // --- Layout: Measure ---

    @Override
    public void measure(Font font) {
        int mainSize = 0;
        int crossSize = 0;
        int relCount = 0;

        // Measure all relative children and accumulate sizes
        for (UIElement<?> child : children) {
            if (child.position != Position.RELATIVE) continue;

            child.measure(font);
            relCount++;

            int childMain, childCross;
            if (direction == FlexDirection.ROW) {
                childMain = child.computedWidth + child.marginLeft + child.marginRight;
                childCross = child.computedHeight + child.marginTop + child.marginBottom;
            } else {
                childMain = child.computedHeight + child.marginTop + child.marginBottom;
                childCross = child.computedWidth + child.marginLeft + child.marginRight;
            }

            mainSize += childMain;
            crossSize = Math.max(crossSize, childCross);
        }

        // Add gaps between relative children
        if (relCount > 1) {
            mainSize += gap * (relCount - 1);
        }

        // Set computed size (fixed overrides auto)
        if (direction == FlexDirection.ROW) {
            computedWidth = fixedWidth > 0 ? fixedWidth : mainSize + paddingLeft + paddingRight;
            computedHeight = fixedHeight > 0 ? fixedHeight : crossSize + paddingTop + paddingBottom;
        } else {
            computedWidth = fixedWidth > 0 ? fixedWidth : crossSize + paddingLeft + paddingRight;
            computedHeight = fixedHeight > 0 ? fixedHeight : mainSize + paddingTop + paddingBottom;
        }

        // Measure absolute children (they don't affect parent size)
        for (UIElement<?> child : children) {
            if (child.position == Position.ABSOLUTE) {
                child.measure(font);
            }
        }
    }

    // --- Layout: Position ---

    @Override
    public void layout(int x, int y) {
        super.layout(x, y);
        layoutChildren();
    }

    private void layoutChildren() {
        int contentX = computedX + paddingLeft;
        int contentY = computedY + paddingTop;
        int contentW = computedWidth - paddingLeft - paddingRight;
        int contentH = computedHeight - paddingTop - paddingBottom;

        // Collect relative children and compute total main-axis size
        List<UIElement<?>> relChildren = new ArrayList<>();
        int totalMain = 0;

        for (UIElement<?> child : children) {
            if (child.position != Position.RELATIVE) continue;
            relChildren.add(child);

            if (direction == FlexDirection.ROW) {
                totalMain += child.computedWidth + child.marginLeft + child.marginRight;
            } else {
                totalMain += child.computedHeight + child.marginTop + child.marginBottom;
            }
        }

        if (relChildren.size() > 1) {
            totalMain += gap * (relChildren.size() - 1);
        }

        int availableMain = direction == FlexDirection.ROW ? contentW : contentH;
        int freeSpace = Math.max(0, availableMain - totalMain);

        // Determine starting offset and effective gap from justify-content
        int mainOffset = 0;
        int effectiveGap = gap;

        switch (justifyContent) {
            case START -> mainOffset = 0;
            case END -> mainOffset = freeSpace;
            case CENTER -> mainOffset = freeSpace / 2;
            case SPACE_BETWEEN -> {
                if (relChildren.size() > 1) {
                    effectiveGap = gap + freeSpace / (relChildren.size() - 1);
                }
            }
            case SPACE_AROUND -> {
                if (!relChildren.isEmpty()) {
                    int spacing = freeSpace / relChildren.size();
                    mainOffset = spacing / 2;
                    effectiveGap = gap + spacing;
                }
            }
        }

        // Position each relative child
        int cursor = mainOffset;
        for (int i = 0; i < relChildren.size(); i++) {
            UIElement<?> child = relChildren.get(i);

            int childMainSize, childCrossSize;
            int mBefore, mAfter;     // main-axis margins
            int cBefore, cAfter;     // cross-axis margins
            int availCross;

            if (direction == FlexDirection.ROW) {
                childMainSize = child.computedWidth;
                childCrossSize = child.computedHeight;
                mBefore = child.marginLeft;
                mAfter = child.marginRight;
                cBefore = child.marginTop;
                cAfter = child.marginBottom;
                availCross = contentH;
            } else {
                childMainSize = child.computedHeight;
                childCrossSize = child.computedWidth;
                mBefore = child.marginTop;
                mAfter = child.marginBottom;
                cBefore = child.marginLeft;
                cAfter = child.marginRight;
                availCross = contentW;
            }

            cursor += mBefore;

            // Cross-axis alignment
            int crossOffset;
            switch (alignItems) {
                case CENTER -> crossOffset = (availCross - childCrossSize - cBefore - cAfter) / 2 + cBefore;
                case END -> crossOffset = availCross - childCrossSize - cAfter;
                default -> crossOffset = cBefore; // START
            }

            int childX, childY;
            if (direction == FlexDirection.ROW) {
                childX = contentX + cursor;
                childY = contentY + crossOffset;
            } else {
                childX = contentX + crossOffset;
                childY = contentY + cursor;
            }

            child.layout(childX, childY);

            cursor += childMainSize + mAfter;
            if (i < relChildren.size() - 1) {
                cursor += effectiveGap;
            }
        }

        // Position absolute children relative to this box
        for (UIElement<?> child : children) {
            if (child.position != Position.ABSOLUTE) continue;

            int childX = computedX;
            int childY = computedY;

            if (child.posLeft != Integer.MIN_VALUE) {
                childX = computedX + child.posLeft + child.marginLeft;
            } else if (child.posRight != Integer.MIN_VALUE) {
                childX = computedX + computedWidth - child.computedWidth - child.posRight - child.marginRight;
            }

            if (child.posTop != Integer.MIN_VALUE) {
                childY = computedY + child.posTop + child.marginTop;
            } else if (child.posBottom != Integer.MIN_VALUE) {
                childY = computedY + computedHeight - child.computedHeight - child.posBottom - child.marginBottom;
            }

            child.layout(childX, childY);
        }
    }

    // --- Render ---

    @Override
    public void render(GuiGraphics graphics, Font font) {
        // Draw background if it has any alpha
        int bg = Color.rgba(backgroundColor);
        if ((bg >>> 24) > 0) {
            graphics.fill(computedX, computedY,
                    computedX + computedWidth, computedY + computedHeight,
                    bg);
        }

        // Render all children
        for (UIElement<?> child : children) {
            child.render(graphics, font);
        }
    }
}
