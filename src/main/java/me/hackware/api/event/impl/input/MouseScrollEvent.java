package me.hackware.api.event.impl.input;

import me.hackware.api.event.Event;

/**
 * Fired when the mouse scroll wheel is moved.
 * Cancellable — cancelling prevents the scroll from propagating to vanilla.
 */
public class MouseScrollEvent extends Event {

    private final double horizontal;
    private final double vertical;

    public MouseScrollEvent(double horizontal, double vertical) {
        this.horizontal = horizontal;
        this.vertical = vertical;
    }

    /** Horizontal scroll amount (rarely non-zero). */
    public double getHorizontal() { return horizontal; }

    /** Vertical scroll amount (positive = scroll up, negative = scroll down). */
    public double getVertical() { return vertical; }
}
