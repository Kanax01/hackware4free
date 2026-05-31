package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired when another player joins the server (appears in the tab list).
 */
public class PlayerJoinEvent extends Event {

    @Nullable
    private final String name;
    private final UUID uuid;

    public PlayerJoinEvent(@Nullable String name, UUID uuid) {
        this.name = name;
        this.uuid = uuid;
    }

    /** The joining player's name (may be null if unavailable). */
    @Nullable
    public String getName() {
        return name;
    }

    /** The joining player's UUID. */
    public UUID getUuid() {
        return uuid;
    }
}
