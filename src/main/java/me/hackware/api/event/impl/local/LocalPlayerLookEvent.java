package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;

/**
 * Fired when the local player's look direction (yaw/pitch) changes.
 * Cancellable — cancelling prevents the look change from being applied.
 */
public class LocalPlayerLookEvent extends Event {

    private float yRot;
    private float xRot;
    private final float previousYRot;
    private final float previousXRot;

    public LocalPlayerLookEvent(float previousYRot, float previousXRot, float yRot, float xRot) {
        this.previousYRot = previousYRot;
        this.previousXRot = previousXRot;
        this.yRot = yRot;
        this.xRot = xRot;
    }

    public float getPreviousYRot() { return previousYRot; }
    public float getPreviousXRot() { return previousXRot; }

    public float getYRot() { return yRot; }
    public float getXRot() { return xRot; }

    public void setYRot(float yRot) { this.yRot = yRot; }
    public void setXRot(float xRot) { this.xRot = xRot; }
}
