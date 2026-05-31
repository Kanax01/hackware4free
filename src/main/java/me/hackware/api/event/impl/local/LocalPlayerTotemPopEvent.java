package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;

/**
 * Fired when the local player pops a Totem of Undying.
 */
public class LocalPlayerTotemPopEvent extends Event {

    private final int popCount;

    public LocalPlayerTotemPopEvent(int popCount) {
        this.popCount = popCount;
    }

    /** How many totems the local player has popped this life. */
    public int getPopCount() { return popCount; }
}
