package me.hackware.api.event;

/**
 * Listener priority — handlers are sorted by descending ordinal so
 * {@link #HIGHEST} fires first and {@link #LOWEST} fires last.
 * Use sparingly; most listeners should stay at {@link #NORMAL}.
 */
public enum EventPriority {
    /** Runs last. Use for final overrides / cleanup. */
    LOWEST,

    /** Runs after normal listeners. */
    LOW,

    /** Default priority. */
    NORMAL,

    /** Runs before normal listeners. */
    HIGH,

    /** Runs first. Use for read-only monitoring / logging. */
    HIGHEST
}
