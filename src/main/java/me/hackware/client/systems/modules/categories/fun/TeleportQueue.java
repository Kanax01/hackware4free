package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;

/**
 * Folia Teleport-Ack Window Exploit.
 * <p>
 * When Folia transfers a player between regions (rubber-band, ender pearl,
 * or chorus fruit), the server sets {@code awaitingPositionFromClient = true}
 * and drops all interaction packets until the client sends back
 * {@code ServerboundAcceptTeleportationPacket}. This module exploits this by:
 * <p>
 * 1. Detecting incoming teleport packets (region transfers)
 * 2. Queuing interactions to send BEFORE we ack the teleport
 * 3. Or delaying the ack to extend the "ghost" window where we exist in limbo
 * <p>
 * Packets sent before the ack may be processed by the OLD region thread
 * (which still owns us until ack). This means you can interact with blocks
 * in the old region while the server thinks you're moving to the new one.
 * <p>
 * Use cases:
 * - Break/place blocks at your old position after a rubber-band
 * - Send movement packets to the old region to extend entity visibility
 * - Queue actions that would normally be rejected post-teleport
 */
public class TeleportQueue extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> ackDelayTicks = addSettings(
        new NumberSetting<>("Ack Delay", "Ticks to delay teleport acknowledgement. Extends the ghost window.", 2)
            .min(0).max(20).step(1));

    private final BooleanSetting queueInteractions = addSettings(
        new BooleanSetting("Queue Interactions", "Send queued block interactions before acking teleport.", true));

    private final BooleanSetting sendPositionBeforeAck = addSettings(
        new BooleanSetting("Position Before Ack", "Send a movement packet to old position before acking.", true));

    private final NumberSetting<Integer> maxQueueSize = addSettings(
        new NumberSetting<>("Max Queue", "Maximum queued interactions.", 3)
            .min(1).max(10).step(1));

    private final BooleanSetting logActivity = addSettings(
        new BooleanSetting("Log", "Log teleport queue activity to chat.", true));

    // Pending teleport state
    private final Deque<PendingTeleport> pendingTeleports = new ArrayDeque<>();
    private final Deque<PendingTeleport> pendingAdd = new ArrayDeque<>();
    private Vec3 lastPosition = null;
    private int ticksSinceTP = 0;
    private int exploitedCount = 0;

    public TeleportQueue() {
        super("TeleportQueue", "Exploits Folia's teleport-ack window to interact with old region after region transfer.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        pendingTeleports.clear();
        pendingAdd.clear();
        lastPosition = null;
        ticksSinceTP = 0;
        exploitedCount = 0;
    }

    @Override
    public String getInfoString() {
        return exploitedCount > 0 ? String.valueOf(exploitedCount) : null;
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive()) return;
        if (mc.player == null || mc.getConnection() == null) return;

        if (event.getPacket() instanceof ClientboundPlayerPositionPacket tp) {
            // Server is teleporting us — likely a region transfer on Folia
            Vec3 oldPos = mc.player.position();
            lastPosition = oldPos;

            if (ackDelayTicks.get() > 0) {
                // Intercept and delay the ack
                event.cancel();

                net.minecraft.world.entity.PositionMoveRotation change = tp.change();
                Vec3 newPos = change.position();
                Set<net.minecraft.world.entity.Relative> rel = tp.relatives();

                double nx = rel.contains(net.minecraft.world.entity.Relative.X)
                    ? mc.player.getX() + newPos.x : newPos.x;
                double ny = rel.contains(net.minecraft.world.entity.Relative.Y)
                    ? mc.player.getY() + newPos.y : newPos.y;
                double nz = rel.contains(net.minecraft.world.entity.Relative.Z)
                    ? mc.player.getZ() + newPos.z : newPos.z;
                float nyaw = rel.contains(net.minecraft.world.entity.Relative.Y_ROT)
                    ? mc.player.getYRot() + change.yRot() : change.yRot();
                float npitch = rel.contains(net.minecraft.world.entity.Relative.X_ROT)
                    ? mc.player.getXRot() + change.xRot() : change.xRot();

                // Queue for tick handler — do NOT call setPos() here as it
                // triggers entity section reassignment during render iteration (CME)
                pendingAdd.add(new PendingTeleport(
                    tp.id(), nx, ny, nz, nyaw, npitch,
                    oldPos, ackDelayTicks.get()
                ));

                if (logActivity.get()) {
                    info("tp-intercept", "&7Intercepted teleport &b#" + tp.id()
                        + " &7(delaying " + ackDelayTicks.get() + "t)");
                }
            }
        }
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend()) return;

        // If we're delaying acks, suppress the vanilla auto-ack
        if (event.getPacket() instanceof ServerboundAcceptTeleportationPacket ack) {
            if (!pendingTeleports.isEmpty() || !pendingAdd.isEmpty()) {
                int targetId = ack.getId();
                for (PendingTeleport pending : pendingAdd) {
                    if (pending.id == targetId) {
                        event.cancel();
                        return;
                    }
                }
                for (PendingTeleport pending : pendingTeleports) {
                    if (pending.id == targetId) {
                        event.cancel();
                        return;
                    }
                }
            }
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        // Drain newly intercepted teleports — apply position here (safe, pre-render)
        while (!pendingAdd.isEmpty()) {
            PendingTeleport tp = pendingAdd.poll();
            mc.player.setPos(tp.x, tp.y, tp.z);
            mc.player.setYRot(tp.yaw);
            mc.player.setXRot(tp.pitch);
            pendingTeleports.add(tp);
        }

        if (pendingTeleports.isEmpty()) return;

        var it = pendingTeleports.iterator();
        while (it.hasNext()) {
            PendingTeleport tp = it.next();
            tp.ticksLeft--;

            if (tp.ticksLeft <= 0) {
                // Time to ack — but first, exploit the window
                if (sendPositionBeforeAck.get() && tp.oldPos != null) {
                    // Send position to old location — processed by old region thread
                    mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                        tp.oldPos.x, tp.oldPos.y, tp.oldPos.z,
                        mc.player.getYRot(), mc.player.getXRot(), true, false));
                }

                if (queueInteractions.get() && tp.oldPos != null) {
                    // Send block interaction at old position — old region processes it
                    BlockPos below = BlockPos.containing(tp.oldPos).below();
                    mc.getConnection().send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                        below, Direction.UP));
                }

                // Now send the ack
                mc.getConnection().send(new ServerboundAcceptTeleportationPacket(tp.id));
                // Send confirmation position at new location
                mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                    tp.x, tp.y, tp.z, tp.yaw, tp.pitch, true, false));

                exploitedCount++;
                it.remove();

                if (logActivity.get()) {
                    info("tp-ack", "&7Acked teleport &b#" + tp.id
                        + " &7after delay (exploited: &a" + exploitedCount + "&7)");
                }
            }
        }
    }

    private static class PendingTeleport {
        final int id;
        final double x, y, z;
        final float yaw, pitch;
        final Vec3 oldPos;
        int ticksLeft;

        PendingTeleport(int id, double x, double y, double z, float yaw, float pitch, Vec3 oldPos, int ticksLeft) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            this.oldPos = oldPos;
            this.ticksLeft = ticksLeft;
        }
    }
}
