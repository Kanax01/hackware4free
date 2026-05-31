package me.hackware.api.event.impl.network;

import me.hackware.api.event.Event;
import net.minecraft.network.protocol.Packet;

/**
 * Fired when a packet is sent (SEND) or received (RECEIVE).
 * Cancellable — cancelling a SEND prevents this packet from being sent,
 * and cancelling a RECEIVE prevents it from being processed.
 */
public class PacketEvent extends Event {

    public enum Direction { SEND, RECEIVE }

    private final Packet<?> packet;
    private final Direction direction;

    public PacketEvent(Packet<?> packet, Direction direction) {
        this.packet = packet;
        this.direction = direction;
    }

    /** The packet being sent or received. */
    public Packet<?> getPacket() { return packet; }

    public Direction getDirection() { return direction; }

    public boolean isSend() { return direction == Direction.SEND; }
    public boolean isReceive() { return direction == Direction.RECEIVE; }

    /**
     * Check whether the packet is an instance of a specific type.
     * <pre>{@code
     * if (event.is(ServerboundSwingPacket.class)) { ... }
     * }</pre>
     */
    public boolean is(Class<? extends Packet<?>> type) {
        return type.isInstance(packet);
    }

    /**
     * Cast the packet to a specific type (unchecked — call {@link #is} first).
     */
    @SuppressWarnings("unchecked")
    public <T extends Packet<?>> T as(Class<T> type) {
        return (T) packet;
    }
}
