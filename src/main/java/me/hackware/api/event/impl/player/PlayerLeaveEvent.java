package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired when another player leaves the server (removed from the tab list).
 */
public class PlayerLeaveEvent extends Event {

    @Nullable
    private final String name;
    private final UUID uuid;

    public PlayerLeaveEvent(@Nullable String name, UUID uuid) {
        this.name = name;
        this.uuid = uuid;
    }

    /** The leaving player's name (may be null if unavailable). */
    @Nullable
    public String getName() {
        return name;
    }

    /** The leaving player's UUID. */
    public UUID getUuid() {
        return uuid;
    }
}
