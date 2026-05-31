package me.hackware.api.event.impl.input;

import me.hackware.api.event.Event;

/**
 * Fired when the mouse cursor moves.
 */
public class MouseMoveEvent extends Event {

    private final double x;
    private final double y;
    private final double deltaX;
    private final double deltaY;

    public MouseMoveEvent(double x, double y, double deltaX, double deltaY) {
        this.x = x;
        this.y = y;
        this.deltaX = deltaX;
        this.deltaY = deltaY;
    }

    /** Absolute cursor X position. */
    public double getX() { return x; }

    /** Absolute cursor Y position. */
    public double getY() { return y; }

    /** Cursor X delta since last event. */
    public double getDeltaX() { return deltaX; }

    /** Cursor Y delta since last event. */
    public double getDeltaY() { return deltaY; }
}
