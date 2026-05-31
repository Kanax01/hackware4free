package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.commands.PacketLogCommand;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link PacketEvent} for outgoing (SEND) and incoming (RECEIVE) packets.
 * Both directions are cancellable.
 * <p>
 * In MC 1.20.2+ the server wraps related packets (entity spawn + metadata +
 * position) inside {@link BundlePacket}s.  We unwrap the bundle and fire a
 * separate {@link PacketEvent} for each sub-packet so that listeners
 * (e.g.&nbsp;AutoCrystal sequential break) can react to individual packets
 * like {@code ClientboundAddEntityPacket} immediately.
 */
@Mixin(Connection.class)
public class ConnectionMixin {

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"), cancellable = true)
    private void hackware$onSend(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (PacketLogCommand.logging) {
            String name = packet.getClass().getSimpleName();
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.execute(() -> ChatUtils.send("&7[PKT] &f" + name));
            }
        }

        // Rate-limit ClickSlot and Offhand packets directly here so every
        // outgoing packet is counted regardless of EventBus registration state.
        if (PacketLimits.limitOutgoing(packet)) {
            ci.cancel();
            return;
        }

        PacketEvent event = EventBus.get().post(new PacketEvent(packet, PacketEvent.Direction.SEND));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    @Inject(method = "channelRead0", at = @At("HEAD"), cancellable = true)
    private void hackware$onReceive(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
        // Unwrap bundled packets so listeners see each sub-packet individually
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> sub : bundle.subPackets()) {
                EventBus.get().post(new PacketEvent(sub, PacketEvent.Direction.RECEIVE));
            }
            // Don't cancel the entire bundle — let vanilla process it normally
            return;
        }

        PacketEvent event = EventBus.get().post(new PacketEvent(packet, PacketEvent.Direction.RECEIVE));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }
}
