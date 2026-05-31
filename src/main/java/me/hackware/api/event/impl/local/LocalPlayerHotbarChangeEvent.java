package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;

/**
 * Fired when the local player's selected hotbar slot changes.
 */
public class LocalPlayerHotbarChangeEvent extends Event {

    private final int previousSlot;
    private final int currentSlot;

    public LocalPlayerHotbarChangeEvent(int previousSlot, int currentSlot) {
        this.previousSlot = previousSlot;
        this.currentSlot = currentSlot;
    }

    /** The slot index before the change (0–8). */
    public int getPreviousSlot() { return previousSlot; }

    /** The new slot index (0–8). */
    public int getCurrentSlot() { return currentSlot; }
}
