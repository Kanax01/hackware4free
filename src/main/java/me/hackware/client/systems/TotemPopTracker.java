package me.hackware.client.systems;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerDeathEvent;
import me.hackware.api.event.impl.player.PlayerTotemPopEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Centralized totem pop tracker for the entire client.
 * Tracks how many totems each player has popped in their current life.
 * Persists across server sessions within a single client launch —
 * only resets on death (per player) or when the client is restarted.
 *
 * <p>Any module (Nametags, Tablist, HUD, etc.) can query
 * {@link #getPops(UUID)} to get the current pop count.</p>
 */
public class TotemPopTracker {

    private static final TotemPopTracker INSTANCE = new TotemPopTracker();

    private final Map<UUID, Integer> popCounts = new ConcurrentHashMap<>();

    private TotemPopTracker() {}

    public static TotemPopTracker get() {
        return INSTANCE;
    }

    /** Register event listeners. Call once during client init. */
    public void init() {
        EventBus.get().register(this);
    }

    // ─── Event handlers ───

    @SubscribeEvent
    private void onTotemPop(PlayerTotemPopEvent event) {
        // The event already carries the cumulative count from the mixin,
        // but we also track it here so modules don't need to listen to the event.
        popCounts.put(event.getPlayer().getUUID(), event.getPopCount());
    }

    @SubscribeEvent
    private void onDeath(PlayerDeathEvent event) {
        popCounts.remove(event.getPlayer().getUUID());
    }

    // ─── Public API ───

    /**
     * Returns the number of totem pops for the given player UUID
     * in their current life. Returns 0 if no pops have been recorded.
     */
    public int getPops(UUID uuid) {
        if (uuid == null) return 0;
        return popCounts.getOrDefault(uuid, 0);
    }

    /**
     * Returns true if the player has popped at least one totem.
     */
    public boolean hasPopped(UUID uuid) {
        return getPops(uuid) > 0;
    }

    /**
     * Clears the pop count for a player (e.g. when an IRC death payload
     * is received for a player not in visual range).
     */
    public void clearPops(UUID uuid) {
        if (uuid != null) popCounts.remove(uuid);
    }
}
