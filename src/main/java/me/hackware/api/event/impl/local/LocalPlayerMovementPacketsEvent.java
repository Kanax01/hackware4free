package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;

/**
 * Fired before (PRE) and after (POST) the local player sends movement
 * packets ({@code sendPosition}). Modules can modify rotation or
 * movement in the PRE phase.
 */
public class LocalPlayerMovementPacketsEvent extends Event {

    public enum Phase { PRE, POST }

    private final Phase phase;

    public LocalPlayerMovementPacketsEvent(Phase phase) {
        this.phase = phase;
    }

    public Phase getPhase() { return phase; }
    public boolean isPre() { return phase == Phase.PRE; }
    public boolean isPost() { return phase == Phase.POST; }
}
