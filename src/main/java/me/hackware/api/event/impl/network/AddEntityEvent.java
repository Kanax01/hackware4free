package me.hackware.api.event.impl.network;

import me.hackware.api.event.Event;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;

/**
 * Fired on the <b>main thread</b> from the TAIL of
 * {@code ClientPacketListener#handleAddEntity}, after vanilla has applied
 * the spawn. Unlike {@link PacketEvent} (which fires from the Netty thread
 * inside {@code Connection#channelRead0}), handlers of this event run on
 * the client tick thread and may safely call into the world / game-mode /
 * connection without scheduling.
 *
 * <p>Used by features that need to act the instant an entity spawns —
 * e.g. AutoCrystal's "Sequential FULL" break-on-spawn path.</p>
 */
public class AddEntityEvent extends Event {

    private final ClientboundAddEntityPacket packet;

    public AddEntityEvent(ClientboundAddEntityPacket packet) {
        this.packet = packet;
    }

    /** The raw spawn packet. */
    public ClientboundAddEntityPacket getPacket() {
        return packet;
    }
}
