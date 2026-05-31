package me.hackware.api.event.impl.tick;

import me.hackware.api.event.Event;

/**
 * Fired at the end of every client tick (when a player exists in the world).
 * Use {@code @SubscribeEvent} on a module method to receive ticks.
 *
 * <pre>{@code
 * @SubscribeEvent
 * private void onTick(TickEvent event) { ... }
 * }</pre>
 */
public class TickEvent extends Event {
}
