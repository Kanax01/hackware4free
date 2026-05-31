package me.hackware.api.event.impl.tick;

import me.hackware.api.event.Event;

/**
 * Fired at the <b>start</b> of every client tick ({@code @At("HEAD")} of
 * {@link net.minecraft.client.Minecraft#tick()}).  This fires <em>before</em>
 * {@code handleKeybinds()}, {@code sendPosition()}, and the
 * {@code ServerboundClientTickEndPacket} delimiter — so packets sent
 * in a {@code PreTickEvent} handler arrive within the same tick boundary
 * that anti-cheats like Grim expect.
 * <p>
 * Use this instead of {@link TickEvent} when you need to send game-play
 * packets (mining, placing, actions) that must be ordered before the
 * movement packet and tick-end marker.
 *
 * <pre>{@code
 * @SubscribeEvent
 * private void onPreTick(PreTickEvent event) { ... }
 * }</pre>
 *
 * @see TickEvent TickEvent — fires at the <em>end</em> of the tick
 */
public class PreTickEvent extends Event {
}
